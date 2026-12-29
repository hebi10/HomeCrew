import { allowedOperation } from './shared-api-core.js';
import { normalizeSharedHouseholdName } from './household-create-core.js';
import { assertActiveAccount, requireActiveAccount } from './account-deletion-guard.js';
import { onCall, HttpsError } from 'firebase-functions/v2/https';
import { initializeApp } from 'firebase-admin/app';
import { getAuth } from 'firebase-admin/auth';
import { FieldValue, Timestamp, getFirestore } from 'firebase-admin/firestore';
import {
  INVITE_TTL_MS, inviteIsCurrent, inviteDecision, createInviteCode, inviteDigest,
  normalizeInviteCode, rateLimitNext, requireHouseholdId,
  requireAvailableMemberSlot, requireRemovableMemberCount,
} from './invite-core.js';
import { createHash, randomUUID } from 'node:crypto';
import { loadRoster } from './membership.js';
import { ownershipRevision, validMemberUid, normalizeMemberDisplayName, assertDistinctMemberName } from './membership-core.js';

export { createSharedHousehold } from './household-create.js';

initializeApp();
const db = getFirestore();
const options = { region: 'asia-northeast3', maxInstances: 10, timeoutSeconds: 30 };

function uidOf(request) {
  const uid = request.auth?.uid;
  if (!validMemberUid(uid)) throw new HttpsError('unauthenticated', 'Firebase account is required.');
  return uid;
}
function houseRef(householdId) {
  try { return db.doc('households/' + requireHouseholdId(householdId)); }
  catch { throw new HttpsError('invalid-argument', 'Invalid household.'); }
}
function inviteRef(code) {
  return db.doc('householdInvites/' + inviteDigest(code));
}
function rateRef(uid, action) {
  const hash = createHash('sha256').update(uid).digest('hex');
  return db.doc('inviteRateLimits/' + action + '-' + hash);
}
function applyRateLimit(transaction, reference, current, now, max) {
  let next;
  try { next = rateLimitNext(current?.data(), now, max); }
  catch { throw new HttpsError('resource-exhausted', 'Too many requests. Please try later.'); }
  transaction.set(reference, next, { merge: true });
}

async function chargeRateLimit(uid, action, max) {
  const reference = rateRef(uid, action);
  await db.runTransaction(async (tx) => {
    await requireActiveAccount(tx, db, uid);
    const current = await tx.get(reference);
    applyRateLimit(tx, reference, current, Date.now(), max);
  });
}
function invalidInvite() {
  throw new HttpsError('not-found', 'Invite is invalid or expired.');
}

export const ensureHouseholdOwnerIndex = onCall(options, async (request) => {
  const uid = uidOf(request);
  const home = houseRef(request.data?.householdId);
  const index = db.doc(`users/${uid}/households/${home.id}`);
  await db.runTransaction(async (tx) => {
    await requireActiveAccount(tx, db, uid);
    const house = await tx.get(home);
    if (!house.exists || house.data().ownerUid !== uid) {
      throw new HttpsError('permission-denied', 'Household owner required.');
    }
    tx.set(index, { householdId: home.id, role: 'owner', updatedAt: FieldValue.serverTimestamp() });
  });
  return { householdId: home.id };
});

// The invitation itself is the one-use reservation. Single-field queue indexes are
// server-only. Neither raw codes nor a member's UID are returned in review rows.
const maxOpenInvites = 10;

function available(count) {
  try { requireAvailableMemberSlot(count); }
  catch { throw new HttpsError('failed-precondition', 'Household is full.'); }
}

function closeInvite(tx, snapshot, status) {
  const data = snapshot.data();
  const notify = data.status === 'pending' && ['rejected', 'revoked'].includes(status);
  tx.update(snapshot.ref, {
    status, openHome: FieldValue.delete(), openUser: notify ? data.acceptedBy : FieldValue.delete(),
    displayName: FieldValue.delete(), resolvedAt: FieldValue.serverTimestamp(),
    ...(status === 'used' ? { acceptedAt: FieldValue.serverTimestamp() } : {}),
  });
}

// The owner and applicant queues are each bounded at insertion. Prune stale
// references transactionally so an old ownership epoch can never be revived.
async function queue(tx, home, uid, knownHouse) {
  const rows = await tx.get(db.collection('householdInvites')
    .where(home ? 'openHome' : 'openUser', '==', home ? home.id : uid).limit(maxOpenInvites + 1));
  if (rows.size > maxOpenInvites) throw new HttpsError('failed-precondition', 'Invalid invitation queue.');
  const houses = home ? [] : await Promise.all(rows.docs.map(row => tx.get(houseRef(row.data().householdId))));
  const valid = [];
  const stale = [];
  rows.docs.forEach((row, index) => {
    const data = row.data();
    const house = home ? knownHouse : houses[index].data();
    if (!inviteIsCurrent(data, house, Date.now())) stale.push(row);
    else if (home ? data.createdBy === uid : data.acceptedBy === uid) valid.push({ row, data, house });
  });
  return { valid, stale };
}

export const createHouseholdInvite = onCall(options, async (request) => {
  const uid = uidOf(request);
  const home = houseRef(request.data?.householdId);
  const code = createInviteCode();
  const invite = inviteRef(code);
  const requestId = randomUUID();
  const rate = rateRef(uid, 'create');
  return db.runTransaction(async (tx) => {
    await requireActiveAccount(tx, db, uid);
    const [houseSnap, rateSnap, inviteSnap] = await Promise.all([
      tx.get(home), tx.get(rate), tx.get(invite),
    ]);
    const house = houseSnap.data();
    if (!house || house.ownerUid !== uid) {
      throw new HttpsError('permission-denied', 'Only the household owner can invite.');
    }
    if (inviteSnap.exists) throw new HttpsError('aborted', 'Retry invite generation.');
    available(house.memberCount);
    const { valid, stale } = await queue(tx, home, uid, house);
    if (valid.length >= maxOpenInvites) throw new HttpsError('resource-exhausted', 'Revoke unused invitations first.');
    const now = Date.now();
    const expiresAtMs = now + INVITE_TTL_MS;
    applyRateLimit(tx, rate, rateSnap, now, 10);
    stale.forEach(row => closeInvite(tx, row, 'expired'));
    tx.create(invite, {
      requestId, householdId: home.id, openHome: home.id, createdBy: uid,
      ownershipRevision: ownershipRevision(house),
      createdAt: FieldValue.serverTimestamp(), expiresAt: Timestamp.fromMillis(expiresAtMs),
      status: 'active',
    });
    return { requestId, inviteCode: code, householdId: home.id, expiresAtMs };
  });
});

// Keep this explicit when updating an existing Functions deployment: a removed
// export alone would leave a legacy deployed callable capable of direct entry.
export const acceptHouseholdInvite = onCall(options, async request => {
  uidOf(request);
  throw new HttpsError('failed-precondition', 'Update the app and request owner approval.');
});

async function lookupInvite(request, submit) {
  const uid = uidOf(request);
  let normalized, displayName;
  try {
    normalized = normalizeInviteCode(request.data?.inviteCode);
    if (submit) displayName = normalizeMemberDisplayName(request.data?.displayName);
  } catch { throw new HttpsError('invalid-argument', 'Check invite code and display name.'); }
  await chargeRateLimit(uid, 'accept', 10);
  return db.runTransaction(async tx => {
    await requireActiveAccount(tx, db, uid);
    const row = await tx.get(inviteRef(normalized));
    const data = row.data();
    // Pre-approval-version codes without a review ID must be re-issued.
    if (!data?.requestId || data.openHome !== data.householdId) invalidInvite();
    const home = houseRef(data.householdId);
    const [snapshot, existing] = await Promise.all([tx.get(home), tx.get(home.collection('members').doc(uid))]);
    const house = snapshot.data();
    if (!inviteIsCurrent(data, house, Date.now())) invalidInvite();
    if (data.status === 'pending' && data.acceptedBy === uid && submit &&
        data.displayName === displayName && data.requestedName === request.data.expectedName) {
      return { requestId: data.requestId, status: 'pending' };
    }
    if (data.status !== 'active') invalidInvite();
    if (house.ownerUid === uid || existing.exists) throw new HttpsError('already-exists', 'Already participating.');
    available(house.memberCount);
    if (!submit) return { name: house.name, expiresAtMs: data.expiresAt.toMillis() };
    if (request.data.expectedName !== house.name) throw new HttpsError('aborted', 'Confirm the household again.');
    // Serialize reservations across codes, including an initially empty queue.
    const reservationLock = rateRef(uid, 'accept');
    await tx.get(reservationLock);
    const { valid, stale } = await queue(tx, null, uid);
    const pending = valid.filter(item => item.data.status === 'pending');
    if (pending.some(item => item.data.householdId === home.id)) {
      throw new HttpsError('already-exists', 'A request is already pending.');
    }
    if (pending.length >= maxOpenInvites) throw new HttpsError('resource-exhausted', 'Too many pending requests.');
    if (!inviteIsCurrent(data, house, Date.now())) invalidInvite();
    stale.forEach(item => closeInvite(tx, item, 'expired'));
    for (const item of valid) {
      if (item.data.status !== 'pending') tx.update(item.row.ref, { openUser: FieldValue.delete() });
    }
    tx.set(reservationLock, { lastReservation: FieldValue.serverTimestamp() }, { merge: true });
    tx.update(row.ref, {
      status: 'pending', displayName, requestedName: house.name, acceptedBy: uid,
      openUser: uid, requestedAt: FieldValue.serverTimestamp(),
    });
    return { requestId: data.requestId, status: 'pending' };
  });
}

export const previewHouseholdInvite = onCall(options, request => lookupInvite(request, false));
export const requestHouseholdJoin = onCall(options, request => lookupInvite(request, true));

export const listHouseholdInvites = onCall(options, async request => {
  const uid = uidOf(request);
  const home = request.data?.householdId == null ? null : houseRef(request.data.householdId);
  return db.runTransaction(async tx => {
    await requireActiveAccount(tx, db, uid);
    const house = home ? (await tx.get(home)).data() : null;
    if (home && house?.ownerUid !== uid) throw new HttpsError('permission-denied', 'Owner required.');
    const { valid, stale } = await queue(tx, home, uid, house);
    stale.forEach(row => closeInvite(tx, row, 'expired'));
    return { invites: valid.map(({ data, house }) => ({
      requestId: data.requestId, name: data.requestedName ?? house.name, status: data.status,
      displayName: data.displayName ?? null, expiresAtMs: data.expiresAt.toMillis(),
    })) };
  });
});

export const resolveHouseholdInvite = onCall(options, async request => {
  const uid = uidOf(request);
  const { requestId, action, expectedDisplayName } = request.data ?? {};
  if (typeof requestId !== 'string' || !/^[a-f0-9-]{36}$/.test(requestId)) invalidInvite();
  return db.runTransaction(async tx => {
    await requireActiveAccount(tx, db, uid);
    const result = await tx.get(db.collection('householdInvites').where('requestId', '==', requestId).limit(2));
    if (result.size !== 1) invalidInvite();
    const row = result.docs[0];
    const data = row.data();
    if (!['active', 'pending'].includes(data.status)) invalidInvite();
    if (action === 'CANCEL' ? data.acceptedBy !== uid : data.createdBy !== uid) {
      throw new HttpsError('permission-denied', 'Not authorized to resolve this invitation.');
    }
    const home = houseRef(data.householdId);
    const house = (await tx.get(home)).data();
    if (!inviteIsCurrent(data, house, Date.now())) invalidInvite();
    let status;
    try { status = inviteDecision(data, uid, action, expectedDisplayName); }
    catch { throw new HttpsError('failed-precondition', 'Check the current request again.'); }
    if (status !== 'used') {
      closeInvite(tx, row, status);
      return { status };
    }
    const target = data.acceptedBy;
    if (!validMemberUid(target)) invalidInvite();
    await requireActiveAccount(tx, db, target);
    const roster = await loadRoster(tx, home, uid);
    if (roster.people.some(person => person.uid === target)) {
      throw new HttpsError('already-exists', 'Already participating.');
    }
    available(roster.data.memberCount);
    if (house.migrationPublishLock != null || data.requestedName !== house.name) {
      throw new HttpsError('failed-precondition', 'Household changed or migration is active.');
    }
    try { assertDistinctMemberName(roster.people, target, data.displayName); }
    catch { throw new HttpsError('already-exists', 'Display name already used.'); }
    const index = db.collection('users').doc(target).collection('households');
    if ((await tx.get(index.limit(50))).size >= 50) {
      throw new HttpsError('failed-precondition', 'Household limit reached.');
    }
    if (!inviteIsCurrent(data, house, Date.now())) invalidInvite();
    tx.delete(home.collection('membershipControl').doc('transfer'));
    tx.create(home.collection('members').doc(target), {
      uid: target, role: 'member', householdId: home.id, joinedAt: FieldValue.serverTimestamp(),
    });
    tx.create(home.collection('memberProfiles').doc(target), {
      uid: target, displayName: data.displayName, revision: 1, updatedAt: FieldValue.serverTimestamp(),
    });
    tx.set(index.doc(home.id), { householdId: home.id, role: 'member', updatedAt: FieldValue.serverTimestamp() });
    tx.update(home, { memberCount: FieldValue.increment(1), updatedAt: FieldValue.serverTimestamp() });
    closeInvite(tx, row, status);
    return { status, householdId: home.id };
  });
});

export const leaveHousehold = onCall(options, async (request) => {
  const uid = uidOf(request);
  const home = houseRef(request.data?.householdId);
  const member = home.collection('members').doc(uid);
  const index = db.doc(`users/${uid}/households/${home.id}`);
  await db.runTransaction(async (tx) => {
    await requireActiveAccount(tx, db, uid);
    const [homeSnap, memberSnap] = await Promise.all([tx.get(home), tx.get(member)]);
    if (!homeSnap.exists) throw new HttpsError('not-found', 'Household not found.');
    if (homeSnap.data().ownerUid === uid) {
      throw new HttpsError('failed-precondition', 'Owner must transfer or delete household first.');
    }
    if (!memberSnap.exists) {
      tx.delete(index);
      return;
    }
    try { requireRemovableMemberCount(homeSnap.data().memberCount); }
    catch { throw new HttpsError('failed-precondition', 'Invalid household membership state.'); }
    tx.delete(home.collection('membershipControl').doc('transfer'));
    tx.delete(member);
    tx.delete(index);
    tx.delete(home.collection('memberProfiles').doc(uid));
    tx.update(home, {
      memberCount: FieldValue.increment(-1), updatedAt: FieldValue.serverTimestamp(),
    });
  });
  return { householdId: home.id, left: true };
});

export const removeHouseholdMember = onCall(options, async (request) => {
  const uid = uidOf(request);
  const home = houseRef(request.data?.householdId);
  const target = request.data?.memberUid;
  if (!validMemberUid(target)) {
    throw new HttpsError('invalid-argument', 'Invalid member ID.');
  }
  const member = home.collection('members').doc(target);
  const index = db.doc(`users/${target}/households/${home.id}`);
  await db.runTransaction(async (tx) => {
    await requireActiveAccount(tx, db, uid);
    const [homeSnap, memberSnap] = await Promise.all([tx.get(home), tx.get(member)]);
    if (!homeSnap.exists || homeSnap.data().ownerUid !== uid) {
      throw new HttpsError('permission-denied', 'Household owner required.');
    }
    if (target === uid) throw new HttpsError('failed-precondition', 'Cannot remove household owner.');
    if (!memberSnap.exists) {
      tx.delete(index);
      return;
    }
    try { requireRemovableMemberCount(homeSnap.data().memberCount); }
    catch { throw new HttpsError('failed-precondition', 'Invalid household membership state.'); }
    tx.delete(home.collection('membershipControl').doc('transfer'));
    tx.delete(member);
    tx.delete(index);
    tx.delete(home.collection('memberProfiles').doc(target));
    tx.update(home, {
      memberCount: FieldValue.increment(-1), updatedAt: FieldValue.serverTimestamp(),
    });
  });
  return { householdId: home.id, removed: true };
});

export {
  createRemoteChore, updateRemoteChore, ensureRemoteOccurrence, recordChoreCompletion, recordChoreSkip,
  configureRemoteSchedule, generateRemoteSchedule,
  previewRemoteFutureSchedule, applyRemoteFutureSchedule,
} from "./sync.js";

export { importLocalHouseholdManifest, getLocalHouseholdMigrationReceipt } from './migration.js';

export {
  beginLocalMigrationStage, getLocalMigrationStage, appendLocalMigrationStageChunk,
  sealLocalMigrationStage, cancelLocalMigrationStage,
  publishLocalMigrationStageChunk, rollbackLocalMigrationPublication, cleanupPublishedMigrationStage,
} from './migration-staging.js';

export { getHouseholdRoster, updateHouseholdMemberName, changeHouseholdMembership } from './membership.js';

export { getAccountDeletionPreflight } from './account-deletion-preflight.js';

export { getAccountDeletionStatus, requestAccountDeletion, finishRequestedAccountDeletion } from './account-deletion.js';

export { refillSharedSchedules } from './refill.js';

export const renameSharedHousehold = onCall(options, async request => {
  const uid = uidOf(request);
  const home = houseRef(request.data?.householdId);
  let name;
  try { name = normalizeSharedHouseholdName(request.data?.name); }
  catch { throw new HttpsError('invalid-argument', 'Check the household name.'); }
  await db.runTransaction(async tx => {
    await requireActiveAccount(tx, db, uid);
    const current = (await tx.get(home)).data();
    if (current?.ownerUid !== uid) throw new HttpsError('permission-denied', 'Owner required.');
    if (current.name === name) return;
    if (current.name !== request.data.expectedName || current.migrationPublishLock) {
      throw new HttpsError('aborted', 'Reload household.');
    }
    tx.update(home, { name, updatedAt: FieldValue.serverTimestamp() });
  });
  return { householdId: home.id };
});

// A single capped public entry point. The emulator keeps the individual handlers testable.
// Only the verified SDK request supplies auth and app. Never spread user-supplied properties into it.
export const sharedSpace = onCall({
  region: 'asia-northeast3', enforceAppCheck: true, minInstances: 0,
  maxInstances: 2, concurrency: 8, timeoutSeconds: 60,
}, async request => {
  const operation = allowedOperation(request, process.env);
  if (!operation) throw new HttpsError('permission-denied', 'This client cannot use shared households.');
  const uid = uidOf(request);
  if (operation !== 'requestAccountDeletion' && operation !== 'getAccountDeletionStatus') {
    await assertActiveAccount(db, uid);
    // Do not trust a still-cached ID token from a deleted, disabled or revoked Google session.
    const current = await getAuth().getUser(uid).catch(() => null);
    const validFrom = Date.parse(current?.tokensValidAfterTime ?? '');
    if (!current || current.disabled || !current.providerData.some(item => item.providerId === 'google.com') ||
        (Number.isFinite(validFrom) && request.auth.token.auth_time * 1000 < validFrom)) {
      throw new HttpsError('unauthenticated', 'Sign in again.');
    }
  }
  const handlers = await import('./index.js');
  return handlers[operation].run({ ...request, data: request.data.payload });
});
