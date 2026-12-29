import { onCall, HttpsError } from 'firebase-functions/v2/https';
import { getFirestore, FieldValue } from 'firebase-admin/firestore';
import { createHash } from 'node:crypto';
import { requireActiveAccount } from './account-deletion-guard.js';
import {
  requireDocumentId, normalizeRemoteChore, nextRevision, mutationDigest,
  remoteOccurrenceId, validateScheduledEpochDay, canEditDefinition, normalizeSkipReason,
  transitionProblem, skipDigest,
} from './sync-core.js';

import {
  normalizeRemoteSchedule, isScheduledDate, scheduledAssignee, scheduleWindow,
  workloadWeekBounds, allocateBalancedOccurrences,
} from './recurrence-core.js';

import { planFutureSchedule, futureScheduleDigest } from './future-schedule-core.js';

const options = { region: 'asia-northeast3', timeoutSeconds: 30, maxInstances: 10 };

function requireSignedIn(request) {
  if (!request.auth?.uid) throw new HttpsError('unauthenticated', 'Firebase sign-in required.');
  return request.auth.uid;
}
function homeRef(householdId) {
  try { return getFirestore().doc('households/' + requireDocumentId(householdId)); }
  catch { throw new HttpsError('invalid-argument', 'Invalid household identifier.'); }
}
function requireAuthorisedHousehold(home, member, uid) {
  if (!home.exists) throw new HttpsError('not-found', 'Household not found.');
  if (home.data().ownerUid !== uid && !member.exists) {
    throw new HttpsError('permission-denied', 'Household membership required.');
  }
  if (home.data().migrationPublishLock != null) {
    throw new HttpsError('failed-precondition', 'Migration publication is in progress.');
  }
}
function validatedChore(raw) {
  try { return normalizeRemoteChore(raw); }
  catch { throw new HttpsError('invalid-argument', 'Invalid chore payload.'); }
}
function requireEditor(definition, ownerUid, uid) {
  if (!canEditDefinition(definition, ownerUid, uid)) {
    throw new HttpsError('permission-denied', 'Creator or household owner required.');
  }
}
function readSchedule(raw) {
  try { return normalizeRemoteSchedule(raw); }
  catch { throw new HttpsError('invalid-argument', 'Invalid or unsupported schedule.'); }
}
function todayInSeoul() {
  return Math.floor((Date.now() + 9 * 3600000) / 86400000);
}
async function checkAssignee(tx, home, assigneeUid, ownerUid) {
  if (assigneeUid !== ownerUid) {
    const assignee = await tx.get(home.collection('members').doc(assigneeUid));
    if (!assignee.exists) throw new HttpsError('failed-precondition', 'Assignee is not a member.');
  }
}

// Every occurrence creator touches the already-read household document. This
// serializes competing allocations across chore definitions as well as membership
// changes. Read only the relevant weeks and fail closed on oversized ledgers.
async function balancedRows(tx, home, schedule, dates, points, ownerUid, adjustments = new Map()) {
  await Promise.all(schedule.memberUids.map(uid => checkAssignee(tx, home, uid, ownerUid)));
  const first = workloadWeekBounds(Math.min(...dates)).from;
  const last = workloadWeekBounds(Math.max(...dates)).to;
  const query = home.collection('occurrences')
    .where('scheduledEpochDay', '>=', first).where('scheduledEpochDay', '<=', last).limit(2049);
  const ledger = await tx.get(query);
  if (ledger.size > 2048) {
    throw new HttpsError('resource-exhausted', 'Too many existing occurrences for balanced generation.');
  }
  const rows = ledger.docs.map(doc => ({ ...doc.data(), ...adjustments.get(doc.id) }))
    .filter(row => row.scheduleCancelledAt == null && schedule.memberUids.includes(row.assignedUid));
  const missingDefinitions = [...new Set(rows
    .filter(row => row.workloadPoints == null).map(row => row.definitionId))];
  if (missingDefinitions.length > 200) {
    throw new HttpsError('resource-exhausted', 'Legacy workload requires migration.');
  }
  const definitions = new Map();
  if (missingDefinitions.length) {
    const legacy = await tx.getAll(...missingDefinitions.map(id =>
      home.collection('chores').doc(requireDocumentId(id))));
    legacy.forEach(doc => {
      if (doc.exists) definitions.set(doc.id, doc.data().legacyWorkloadPoints ?? doc.data().points);
    });
  }
  try {
    return allocateBalancedOccurrences(schedule, dates, rows.map(row => ({
      scheduledEpochDay: row.scheduledEpochDay, assignedUid: row.assignedUid,
      workloadPoints: row.workloadPoints ?? definitions.get(row.definitionId),
    })), points);
  } catch {
    throw new HttpsError('failed-precondition', 'Invalid workload ledger.');
  }
}

function occurrencePoints(definition) {
  const points = definition.points;
  if (!Number.isInteger(points) || points < 1 || points > 5) {
    throw new HttpsError('failed-precondition', 'Invalid chore workload.');
  }
  return points;
}

// Calculate new dates before staging any writes. The household read/write
// serializes allocations, migrations, membership checks and concurrent creates.
async function fillWindow(tx, home, schedule, today, points, ownerUid, existing, adjustments) {
  const missing = scheduleWindow(schedule, today, today + 62)
    .filter(row => !existing.has(row.scheduledEpochDay));
  if (missing.length && schedule.assignmentMode === 'BALANCED') {
    return balancedRows(tx, home, schedule, missing.map(row => row.scheduledEpochDay),
      points, ownerUid, adjustments);
  }
  await Promise.all(schedule.memberUids.map(uid => checkAssignee(tx, home, uid, ownerUid)));
  return missing;
}

function insertOccurrences(tx, home, choreId, rows, workloadPoints) {
  for (const row of rows) {
    const id = remoteOccurrenceId(choreId, row.scheduledEpochDay);
    tx.create(home.collection('occurrences').doc(id), {
      definitionId: choreId, ...row, workloadPoints,
      completed: false, completedByUid: null, completedAt: null, skippedAt: null,
      revision: 1, createdAt: FieldValue.serverTimestamp(), updatedAt: FieldValue.serverTimestamp(),
    });
  }
}

export const createRemoteChore = onCall(options, async (request) => {
  const uid = requireSignedIn(request);
  const home = homeRef(request.data?.householdId);
  const chore = validatedChore(request.data?.chore);
  const schedule = request.data?.schedule === undefined ? null : readSchedule(request.data.schedule);
  if (schedule && (!chore.scheduledTime || chore.assigneeUid !== schedule.memberUids[0])) {
    throw new HttpsError('invalid-argument', 'Scheduled chores require a time and a matching assignment.');
  }
  const creationDigest = createHash('sha256').update(JSON.stringify({ chore, schedule })).digest('hex');
  const task = home.collection('chores').doc(chore.id);
  return getFirestore().runTransaction(async (tx) => {
    await requireActiveAccount(tx, getFirestore(), uid);
    const [homeSnap, actor, existing] = await Promise.all([
      tx.get(home), tx.get(home.collection('members').doc(uid)), tx.get(task),
    ]);
    requireAuthorisedHousehold(homeSnap, actor, uid);
    if (existing.exists) {
      const stored = existing.data();
      const matches = stored.creationDigest === creationDigest ||
        (!schedule && !stored.creationDigest && Object.keys(chore).every(k => stored[k] === chore[k]));
      if (stored.creatorUid === uid && matches) {
        return { choreId: chore.id, revision: stored.revision, created: stored.initialCount ?? 0, replayed: true };
      }
      throw new HttpsError('already-exists', 'Chore already exists. Resolve before importing.');
    }
    const ownerUid = homeSnap.data().ownerUid;
    const rows = schedule
      ? await fillWindow(tx, home, schedule, todayInSeoul(), chore.points, ownerUid, new Set())
      : [];
    if (!schedule) await checkAssignee(tx, home, chore.assigneeUid, ownerUid);
    // Serialize empty-target migration against normal chore creation.
    tx.update(home, { updatedAt: FieldValue.serverTimestamp() });
    tx.create(task, {
      ...chore, ...(schedule ? { schedule } : {}), creationDigest, initialCount: rows.length,
      creatorUid: uid, revision: 1, createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });
    insertOccurrences(tx, home, chore.id, rows, chore.points);
    return { choreId: chore.id, revision: 1, created: rows.length, replayed: false };
  });
});

export const updateRemoteChore = onCall(options, async (request) => {
  const uid = requireSignedIn(request);
  const home = homeRef(request.data?.householdId);
  const chore = validatedChore(request.data?.chore);
  const task = home.collection('chores').doc(chore.id);
  const expected = request.data?.expectedRevision;
  return getFirestore().runTransaction(async (tx) => {
    await requireActiveAccount(tx, getFirestore(), uid);
    const [homeSnap, actor, old] = await Promise.all([
      tx.get(home), tx.get(home.collection('members').doc(uid)), tx.get(task),
    ]);
    requireAuthorisedHousehold(homeSnap, actor, uid);
    if (!old.exists) throw new HttpsError('not-found', 'Chore not found.');
    requireEditor(old.data(), homeSnap.data().ownerUid, uid);
    if (old.data().ended) throw new HttpsError('failed-precondition', 'Schedule has ended.');
    let revision;
    try { revision = nextRevision(old.data().revision, expected); }
    catch { throw new HttpsError('aborted', 'Chore was changed on another device. Reload before editing.'); }
    if (old.data().schedule && chore.assigneeUid !== old.data().assigneeUid) {
      throw new HttpsError('failed-precondition', 'Update the shared schedule to change assignment.');
    }
    await checkAssignee(tx, home, chore.assigneeUid, homeSnap.data().ownerUid);
    tx.update(task, {
      ...chore, legacyWorkloadPoints: old.data().legacyWorkloadPoints ?? old.data().points,
      revision, updatedAt: FieldValue.serverTimestamp(),
    });
    return { choreId: chore.id, revision };
  });
});

export const ensureRemoteOccurrence = onCall(options, async (request) => {
  const uid = requireSignedIn(request);
  const home = homeRef(request.data?.householdId);
  let choreId, scheduledEpochDay;
  try {
    choreId = requireDocumentId(request.data?.choreId);
    scheduledEpochDay = request.data?.scheduledEpochDay;
    if (!Number.isSafeInteger(scheduledEpochDay)) throw new Error('invalid-occurrence-date');
  } catch {
    throw new HttpsError('invalid-argument', 'Invalid occurrence or scheduling date.');
  }
  const task = home.collection('chores').doc(choreId);
  const occurrenceId = remoteOccurrenceId(choreId, scheduledEpochDay);
  const occurrence = home.collection('occurrences').doc(occurrenceId);

  return getFirestore().runTransaction(async (tx) => {
    await requireActiveAccount(tx, getFirestore(), uid);
    const [homeSnap, actor, definition, existing] = await Promise.all([
      tx.get(home), tx.get(home.collection('members').doc(uid)),
      tx.get(task), tx.get(occurrence),
    ]);
    requireAuthorisedHousehold(homeSnap, actor, uid);
    if (!definition.exists) throw new HttpsError('not-found', 'Chore definition not found.');
    if (existing.exists) {
      if (existing.data().definitionId !== choreId ||
          existing.data().scheduledEpochDay !== scheduledEpochDay) {
        throw new HttpsError('already-exists', 'Occurrence ID collision.');
      }
      return { occurrenceId, revision: existing.data().revision, replayed: true };
    }
    // A retry of a committed occurrence must remain valid after midnight.
    // Apply the 62-day creation window only if no occurrence exists.
    try { validateScheduledEpochDay(scheduledEpochDay); }
    catch { throw new HttpsError('invalid-argument', 'Outside the creation window.'); }
    const storedDefinition = definition.data();
    if (storedDefinition.ended) throw new HttpsError('failed-precondition', 'Schedule has ended.');
    const workloadPoints = occurrencePoints(storedDefinition);
    let assigneeUid = storedDefinition.assigneeUid;
    if (storedDefinition.schedule) {
      let schedule;
      try {
        schedule = normalizeRemoteSchedule(storedDefinition.schedule);
        if (!isScheduledDate(schedule, scheduledEpochDay)) throw new Error('not-scheduled');
      } catch { throw new HttpsError('failed-precondition', 'Date is outside the configured schedule.'); }
      await Promise.all(schedule.memberUids.map(member => checkAssignee(tx, home, member, homeSnap.data().ownerUid)));
      if (schedule.assignmentMode === 'BALANCED') {
        const allocated = await balancedRows(tx, home, schedule, [scheduledEpochDay],
          workloadPoints, homeSnap.data().ownerUid);
        assigneeUid = allocated[0].assignedUid;
      } else assigneeUid = scheduledAssignee(schedule, scheduledEpochDay);
    }
    await checkAssignee(tx, home, assigneeUid, homeSnap.data().ownerUid);
    tx.update(home, { updatedAt: FieldValue.serverTimestamp() });
    tx.create(occurrence, {
      definitionId: choreId, scheduledEpochDay, assignedUid: assigneeUid, workloadPoints,
      completed: false, completedByUid: null, completedAt: null, skippedAt: null,
      revision: 1, createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });
    return { occurrenceId, revision: 1, replayed: false };
  });
});

async function recordTransition(request, type) {
  const uid = requireSignedIn(request);
  const home = homeRef(request.data?.householdId);
  let occurrenceId;
  try { occurrenceId = requireDocumentId(request.data?.occurrenceId); }
  catch { throw new HttpsError('invalid-argument', 'Invalid occurrence ID.'); }
  const skipping = type === 'skip';
  const enabled = skipping ? request.data?.skipped : request.data?.completed;
  const expected = request.data?.expectedRevision;
  if (typeof enabled !== 'boolean' || !Number.isSafeInteger(expected) || expected < 1) {
    throw new HttpsError('invalid-argument', 'Status and expected revision are required.');
  }
  const requestId = request.data?.requestId;
  let digest, reason;
  try {
    if (skipping) {
      reason = normalizeSkipReason(request.data?.reason, enabled);
      digest = skipDigest(home.id, uid, requestId, occurrenceId, enabled, reason, expected);
    } else {
      digest = mutationDigest(home.id, uid, requestId, occurrenceId, enabled, expected);
    }
  } catch { throw new HttpsError('invalid-argument', 'Invalid request ID or skip reason.'); }
  const opId = createHash('sha256').update(
    home.id + ':' + uid + ':' + request.data.requestId,
  ).digest('hex');
  const op = home.collection('operations').doc(opId);
  const occurrence = home.collection('occurrences').doc(occurrenceId);
  return getFirestore().runTransaction(async (tx) => {
    await requireActiveAccount(tx, getFirestore(), uid);
    const [homeSnap, actor, old, previous] = await Promise.all([
      tx.get(home), tx.get(home.collection('members').doc(uid)),
      tx.get(occurrence), tx.get(op),
    ]);
    requireAuthorisedHousehold(homeSnap, actor, uid);
    if (previous.exists) {
      const receipt = previous.data();
      // A retry from the previous app version omitted the revision in its digest.
      // Its durable receipt must still describe this precise transition.
      const legacy = !skipping && receipt.revision === expected + 1 &&
        receipt.digest === mutationDigest(home.id, uid, requestId, occurrenceId, enabled);
      if (receipt.type !== type || (receipt.digest !== digest && !legacy)) {
        throw new HttpsError('already-exists', 'Mutation key reused with different data.');
      }
      return { occurrenceId, revision: previous.data().revision, replayed: true };
    }
    if (!old.exists) throw new HttpsError('not-found', 'Occurrence not found.');
    let revision;
    try { revision = nextRevision(old.data().revision, expected); }
    catch { throw new HttpsError('aborted', 'Completion changed elsewhere. Reload and retry.'); }
    const problem = transitionProblem(old.data(), type, enabled, uid, homeSnap.data().ownerUid);
    if (problem) throw new HttpsError(problem, 'Occurrence cannot make this transition.');
    const patch = skipping ? {
      skippedAt: enabled ? FieldValue.serverTimestamp() : null,
      skippedByUid: enabled ? uid : null, skipReason: reason,
    } : {
      completed: enabled, completedByUid: enabled ? uid : null,
      completedAt: enabled ? FieldValue.serverTimestamp() : null,
    };
    tx.update(occurrence, {
      ...patch, revision, updatedAt: FieldValue.serverTimestamp(),
    });
    tx.create(op, {
      actorUid: uid, occurrenceId, digest, revision, type, enabled,
      createdAt: FieldValue.serverTimestamp(),
    });
    return { occurrenceId, revision, replayed: false };
  });
}

export const recordChoreCompletion = onCall(options, request => recordTransition(request, 'completion'));
export const recordChoreSkip = onCall(options, request => recordTransition(request, 'skip'));


// Schedule changes are revision-checked. Existing occurrences (including
// future ones) are never deleted, reassigned, or reset by this foundation.
export const configureRemoteSchedule = onCall(options, async (request) => {
  const uid = requireSignedIn(request);
  const home = homeRef(request.data?.householdId);
  let choreId;
  try { choreId = requireDocumentId(request.data?.choreId); }
  catch { throw new HttpsError('invalid-argument', 'Invalid chore identifier.'); }
  const end = request.data?.end === true;
  const schedule = end ? null : readSchedule(request.data?.schedule);
  const task = home.collection('chores').doc(choreId);
  return getFirestore().runTransaction(async tx => {
    await requireActiveAccount(tx, getFirestore(), uid);
    const [house, actor, definition] = await Promise.all([
      tx.get(home), tx.get(home.collection('members').doc(uid)), tx.get(task),
    ]);
    requireAuthorisedHousehold(house, actor, uid);
    if (!definition.exists) throw new HttpsError('not-found', 'Chore not found.');
    requireEditor(definition.data(), house.data().ownerUid, uid);
    if (definition.data().ended) throw new HttpsError('failed-precondition', 'Schedule has ended.');
    let revision;
    try { revision = nextRevision(definition.data().revision, request.data?.expectedRevision); }
    catch { throw new HttpsError('aborted', 'Schedule changed elsewhere. Reload before editing.'); }
    if (schedule) await Promise.all(schedule.memberUids.map(member =>
      checkAssignee(tx, home, member, house.data().ownerUid)));
    const patch = end ? { ended: true, endedAt: FieldValue.serverTimestamp() } :
      { schedule, assigneeUid: schedule.memberUids[0] };
    tx.update(task, { ...patch, revision, updatedAt: FieldValue.serverTimestamp() });
    return { choreId, revision, existingOccurrencesPreserved: true };
  });
});

export const generateRemoteSchedule = onCall(options, request => refillRemoteSchedule(
  request.data?.householdId, request.data?.choreId, request.data?.expectedRevision,
  request.data?.fromEpochDay, request.data?.toEpochDay, requireSignedIn(request),
));

// Also used by the trusted daily job, with the current owner's UID read from
// Firestore. It must pass the same account, membership and revision checks.
export async function refillRemoteSchedule(householdId, choreId, expectedRevision, from, to, uid) {
  if (!uid) throw new HttpsError('unauthenticated', 'Account required.');
  const home = homeRef(householdId);
  try { requireDocumentId(choreId); }
  catch { throw new HttpsError('invalid-argument', 'Invalid chore identifier.'); }
  if (!Number.isSafeInteger(from) || !Number.isSafeInteger(to) || to < from || to - from > 62) {
    throw new HttpsError('invalid-argument', 'Invalid schedule window.');
  }
  const task = home.collection('chores').doc(choreId);
  return getFirestore().runTransaction(async tx => {
    await requireActiveAccount(tx, getFirestore(), uid);
    const [house, actor, definition] = await Promise.all([
      tx.get(home), tx.get(home.collection('members').doc(uid)), tx.get(task),
    ]);
    requireAuthorisedHousehold(house, actor, uid);
    if (!definition.exists) throw new HttpsError('not-found', 'Chore not found.');
    if (!Number.isSafeInteger(expectedRevision) || expectedRevision !== definition.data().revision) {
      throw new HttpsError('aborted', 'Schedule changed elsewhere.');
    }
    if (definition.data().ended) throw new HttpsError('failed-precondition', 'Schedule has ended.');
    let schedule, planned;
    try {
      schedule = normalizeRemoteSchedule(definition.data().schedule);
      planned = scheduleWindow(schedule, from, to);
    } catch { throw new HttpsError('failed-precondition', 'No valid schedule for this window.'); }
    if (planned.length === 0) return { created: 0, existing: 0 };
    const refs = planned.map(row => home.collection('occurrences')
      .doc(remoteOccurrenceId(choreId, row.scheduledEpochDay)));
    const snapshots = await tx.getAll(...refs);
    const missing = [];
    for (let n = 0; n < planned.length; n++) {
      const previous = snapshots[n], row = planned[n];
      if (previous.exists) {
        if (previous.data().definitionId !== choreId ||
            previous.data().scheduledEpochDay !== row.scheduledEpochDay) {
          throw new HttpsError('already-exists', 'Occurrence identity mismatch.');
        }
      } else {
        try { validateScheduledEpochDay(row.scheduledEpochDay); }
        catch { throw new HttpsError('invalid-argument', 'Outside the creation window.'); }
        missing.push({ row });
      }
    }
    if (!missing.length) return { created: 0, existing: planned.length };
    const workloadPoints = occurrencePoints(definition.data());
    await Promise.all(schedule.memberUids.map(member => checkAssignee(tx, home, member, house.data().ownerUid)));
    if (schedule.assignmentMode === 'BALANCED') {
      const allocated = await balancedRows(tx, home, schedule,
        missing.map(entry => entry.row.scheduledEpochDay), workloadPoints, house.data().ownerUid);
      const byDate = new Map(allocated.map(row => [row.scheduledEpochDay, row.assignedUid]));
      for (const entry of missing) entry.row = {
        ...entry.row, assignedUid: byDate.get(entry.row.scheduledEpochDay),
      };
    }
    // Validate all new assignees before any write. Revoked membership must not
    // produce a new occurrence, but previously completed records are retained.
    await Promise.all([...new Set(missing.map(entry => entry.row.assignedUid))]
      .map(member => checkAssignee(tx, home, member, house.data().ownerUid)));
    tx.update(home, { updatedAt: FieldValue.serverTimestamp() });
    insertOccurrences(tx, home, choreId, missing.map(entry => entry.row), workloadPoints);
    return { created: missing.length, existing: planned.length - missing.length };
  });
}


function validatedEdit(raw, choreId) {
  if (raw === undefined) return null;
  const chore = validatedChore(raw?.chore);
  if (chore.id !== choreId || typeof raw.end !== 'boolean' || (raw.end && raw.schedule != null)) {
    throw new HttpsError('invalid-argument', 'Invalid definition edit.');
  }
  const schedule = raw.schedule == null ? null : readSchedule(raw.schedule);
  if (schedule) chore.assigneeUid = schedule.memberUids[0];
  return { chore, end: raw.end, schedule };
}

async function readWindow(tx, home, choreId, today) {
  const dates = Array.from({ length: 63 }, (_, i) => today + i);
  const refs = dates.map(date => home.collection('occurrences').doc(remoteOccurrenceId(choreId, date)));
  const snapshots = await tx.getAll(...refs);
  const rows = [];
  for (let i = 0; i < snapshots.length; i++) {
    const snapshot = snapshots[i];
    if (!snapshot.exists) continue;
    const row = snapshot.data();
    if (row.definitionId !== choreId || row.scheduledEpochDay !== dates[i] ||
        !Number.isSafeInteger(row.revision) || row.revision < 1) {
      throw new HttpsError('failed-precondition', 'Invalid existing occurrence.');
    }
    rows.push({ ...row, id: snapshot.id });
  }
  return rows;
}

function scheduleAdjustments(plan, uid) {
  // An assignment and a points change on the same day form one new revision.
  const adjustments = new Map();
  for (const change of [...plan.changes, ...plan.weights]) {
    const revision = nextRevision(change.revision, change.revision);
    const updated = adjustments.get(change.id) ?? {
      revision, scheduleAdjustmentRevision: revision,
      scheduleAdjustedAt: FieldValue.serverTimestamp(), scheduleAdjustedByUid: uid,
      updatedAt: FieldValue.serverTimestamp(),
    };
    if (change.workloadPoints != null) updated.workloadPoints = change.workloadPoints;
    else if (change.type === 'CANCEL') updated.scheduleCancelledAt = FieldValue.serverTimestamp();
    else {
      updated.assignedUid = change.assignedUid;
      if (change.type === 'RESTORE') updated.scheduleCancelledAt = null;
    }
    adjustments.set(change.id, updated);
  }
  return adjustments;
}

// The editor previews the proposed definition and exact existing rows together.
// Only the owner can opt into modifying those rows. A creator may keep them
// intact, update their own definition and fill only dates missing from the ledger.
async function futureReconciliation(request, apply) {
  const uid = requireSignedIn(request);
  const home = homeRef(request.data?.householdId);
  let choreId;
  try { choreId = requireDocumentId(request.data?.choreId); }
  catch { throw new HttpsError('invalid-argument', 'Invalid chore identifier.'); }
  const expectedRevision = request.data?.expectedRevision;
  const expectedDigest = request.data?.previewDigest;
  const edit = validatedEdit(request.data?.edit, choreId);
  const applyFuture = !edit || request.data?.applyFuture === true;
  if (!Number.isSafeInteger(expectedRevision) || expectedRevision < 1 ||
      (apply && edit && typeof request.data?.applyFuture !== 'boolean') ||
      (apply && (typeof expectedDigest !== 'string' || !/^[a-f0-9]{64}$/.test(expectedDigest)))) {
    throw new HttpsError('invalid-argument', 'Invalid preview.');
  }
  const task = home.collection('chores').doc(choreId);
  const receipt = apply ? home.collection('operations').doc('future-' + expectedDigest) : null;
  const intent = createHash('sha256').update(JSON.stringify({ edit, applyFuture })).digest('hex');
  return getFirestore().runTransaction(async tx => {
    await requireActiveAccount(tx, getFirestore(), uid);
    const [house, actor, definition] = await Promise.all([
      tx.get(home), tx.get(home.collection('members').doc(uid)), tx.get(task),
    ]);
    requireAuthorisedHousehold(house, actor, uid);
    const ownerUid = house.data().ownerUid;
    if ((!edit || (apply && applyFuture)) && ownerUid !== uid) {
      throw new HttpsError('permission-denied', 'Household owner required.');
    }
    if (!definition.exists) throw new HttpsError('not-found', 'Chore not found.');
    const old = definition.data();
    requireEditor(old, ownerUid, uid);
    if (receipt) {
      const previous = await tx.get(receipt);
      if (previous.exists) {
        const stored = previous.data();
        if (stored.type !== 'future-reconciliation' || stored.actorUid !== uid ||
            stored.choreId !== choreId || stored.expectedRevision !== expectedRevision ||
            (stored.intent !== intent && (stored.intent != null || edit))) {
          throw new HttpsError('already-exists', 'Preview identity mismatch.');
        }
        return { ...stored.result, replayed: true };
      }
    }
    if (old.revision !== expectedRevision) {
      throw new HttpsError('aborted', 'Schedule changed. Preview again.');
    }
    if (edit && old.ended) throw new HttpsError('failed-precondition', 'Schedule has ended.');
    const ending = old.ended || edit?.end;
    const schedule = ending ? null : edit ? edit.schedule : readSchedule(old.schedule);
    if (!ending && !schedule && old.schedule) {
      throw new HttpsError('invalid-argument', 'Explicitly end the schedule or provide a rule.');
    }
    if (edit && !schedule) {
      // Ending must work even after a former assignee has left the household.
      if (ending && edit.chore.assigneeUid !== old.assigneeUid) {
        throw new HttpsError('invalid-argument', 'Cannot reassign an ended definition.');
      }
      if (!ending) await checkAssignee(tx, home, edit.chore.assigneeUid, ownerUid);
    }
    if (schedule) await Promise.all(schedule.memberUids.map(member => checkAssignee(tx, home, member, ownerUid)));
    const today = todayInSeoul();
    const rows = await readWindow(tx, home, choreId, today);
    const existing = new Set(rows.map(row => row.scheduledEpochDay));
    const newDates = edit && schedule ? scheduleWindow(schedule, today, today + 62)
      .map(row => row.scheduledEpochDay).filter(day => !existing.has(day)) : [];
    const plan = planFutureSchedule(schedule, ending || schedule ? rows : [], today, edit?.chore.points);
    const previewDigest = futureScheduleDigest({
      uid, householdId: home.id, choreId, expectedRevision, today, schedule, edit, newDates,
    }, plan);
    const result = {
      previewDigest, cancelled: plan.cancelled, reassigned: plan.reassigned,
      restored: plan.restored, protectedCount: plan.protectedCount, created: newDates.length,
      balancedDeferred: plan.balancedDeferred, reweighted: plan.weights.length,
      changes: plan.changes.map(({ date, type }) => ({ date, type })),
    };
    if (!apply) return result;
    if (previewDigest !== expectedDigest) {
      throw new HttpsError('aborted', 'Future occurrences changed. Preview again.');
    }
    if (!edit && !plan.changes.length) return { ...result, replayed: false };
    const adjustments = applyFuture ? scheduleAdjustments(plan, uid) : new Map();
    const inserted = newDates.length
      ? await fillWindow(tx, home, schedule, today, edit.chore.points, ownerUid, existing, adjustments)
      : [];
    tx.update(home, { updatedAt: FieldValue.serverTimestamp() });
    if (edit) {
      result.revision = nextRevision(old.revision, expectedRevision);
      const schedulePatch = edit.end ? { ended: true, endedAt: FieldValue.serverTimestamp() } :
        (schedule ? { schedule } : {});
      tx.update(task, {
        ...edit.chore, ...schedulePatch, revision: result.revision,
        legacyWorkloadPoints: old.legacyWorkloadPoints ?? old.points, updatedAt: FieldValue.serverTimestamp(),
      });
      insertOccurrences(tx, home, choreId, inserted, edit.chore.points);
    }
    for (const [id, updated] of adjustments) {
      tx.update(home.collection('occurrences').doc(id), updated);
    }
    tx.create(receipt, {
      type: 'future-reconciliation', actorUid: uid, choreId, expectedRevision, intent,
      result, createdAt: FieldValue.serverTimestamp(),
    });
    return { ...result, replayed: false };
  });
}

export const previewRemoteFutureSchedule = onCall(options, request => futureReconciliation(request, false));
export const applyRemoteFutureSchedule = onCall(options, request => futureReconciliation(request, true));
