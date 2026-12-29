import { randomUUID } from 'node:crypto';
import { getApp } from 'firebase-admin/app';
import { FieldPath, getFirestore } from 'firebase-admin/firestore';
import { onSchedule } from 'firebase-functions/v2/scheduler';
import { validMemberUid } from './membership-core.js';
import { normalizeRemoteSchedule, scheduleWindow } from './recurrence-core.js';
import { requireDocumentId } from './sync-core.js';
import { refillRemoteSchedule } from './sync.js';

const PROJECT = 'homecrew-1b14b';
function sharingEnabled(env) {
  return env.HOMECREW_SHARING_ENABLED === 'true' &&
    !env.FUNCTIONS_EMULATOR && !env.FIRESTORE_EMULATOR_HOST && !env.FIREBASE_AUTH_EMULATOR_HOST &&
    !env.FIREBASE_EMULATOR_HUB && !env.PUBSUB_EMULATOR_HOST && !env.FIREBASE_DATABASE_EMULATOR_HOST;
}

const DAY = 86400000;
const seoulDay = ms => Math.floor((ms + 9 * 3600000) / DAY);
const MAX_HOMES = 32, MAX_DEFINITIONS = 128, BUDGET = 64;
// Balanced allocation may additionally read a weekly ledger. At most five
// such transactions, or 64 ordinary ones, can run per scheduled invocation.
const cost = schedule => schedule.assignmentMode === 'BALANCED' ? 12 : 1;
const expectedFailures = new Set([
  'not-found', 'permission-denied', 'unauthenticated', 'aborted', 'failed-precondition', 'resource-exhausted',
]);

// Single-collection document-ID cursors avoid offsets and extra indexes.
// A partial household resumes inside its chores, rather than starting over.
async function* pages(collection, fields, size, { after, at, through }) {
  let last = after;
  while (true) {
    let query = collection.orderBy(FieldPath.documentId()).select(...fields).limit(size);
    if (last) query = query.startAfter(last);
    else if (at) query = query.startAt(at);
    if (through) query = query.endAt(through);
    const { docs } = await query.get();
    for (const doc of docs) yield doc;
    if (docs.length < size) return;
    last = docs.at(-1).id;
  }
}

async function readMembers(db, homeId) {
  const members = await db.collection('households/' + homeId + '/members')
    .select('uid', 'role', 'householdId').limit(8).get();
  return new Set(members.docs.filter(doc => {
    const member = doc.data();
    return member.uid === doc.id && member.role === 'member' && member.householdId === homeId;
  }).map(doc => doc.id));
}

function activeSchedule(homeId, doc, today) {
  const chore = doc.data();
  if (chore.ended || !chore.schedule || !Number.isSafeInteger(chore.revision) || chore.revision < 1) return null;
  try {
    requireDocumentId(homeId);
    requireDocumentId(doc.id);
    const rule = normalizeRemoteSchedule(chore.schedule);
    return scheduleWindow(rule, today, today + 62).length ? rule : null;
  } catch {
    return null;
  }
}

// The private job document stores only a lease and the last visited document
// IDs. There is no per-occurrence job state. The shared transaction rechecks
// the actor, membership, migration lock and revision and never replaces rows.
export async function runSharedRefill({
  db, projectIds, scheduleTime, env = process.env, now = Date.now, refill = refillRemoteSchedule,
}) {
  if (!sharingEnabled(env)) return { skipped: true };
  const ids = projectIds.filter(Boolean);
  const start = now(), today = seoulDay(start);
  if (!ids.length || ids.some(id => id !== PROJECT) || seoulDay(Date.parse(scheduleTime)) !== today) {
    return { skipped: true };
  }
  const job = db.doc('systemJobs/sharedScheduleRefill');
  const lease = randomUUID();
  const claim = await db.runTransaction(async tx => {
    const state = (await tx.get(job)).data() ?? {};
    if (state.finishedDay >= today || state.leaseUntil > start) return null;
    tx.set(job, { ...state, lease, leaseUntil: start + 570000 });
    return { cursor: state.cursor ?? null };
  });
  if (!claim) return { skipped: true };

  const counts = { homes: 0, scanned: 0, calls: 0, created: 0, deferred: 0 };
  let cursor = claim.cursor, spent = 0, capped = false;
  // Rotate from the saved position and wrap only as far as that position.
  const passes = [{ after: cursor }];
  if (cursor) passes.push({ through: cursor });
  const expired = () => now() - start >= 180000 || seoulDay(now()) !== today;
  scan: for (const { after, through } of passes) {
    const houses = pages(db.collection('households'), ['ownerUid', 'migrationPublishLock'], 8, {
      after: after?.choreId ? null : after?.homeId,
      at: after?.choreId ? after.homeId : null, through: through?.homeId,
    });
    for await (const home of houses) {
      if (expired()) { capped = true; break scan; }
      counts.homes++;
      const { ownerUid, migrationPublishLock } = home.data();
      if (validMemberUid(ownerUid) && migrationPublishLock == null) {
        const chores = pages(db.collection('households/' + home.id + '/chores'),
          ['revision', 'schedule', 'ended'], 16, {
            after: after?.homeId === home.id ? after.choreId : null,
            through: through?.homeId === home.id ? through.choreId : null,
          });
        let members;
        for await (const doc of chores) {
          const rule = activeSchedule(home.id, doc, today);
          if (expired() || (rule && spent + cost(rule) > BUDGET)) { capped = true; break scan; }
          if (rule) {
            const others = rule.memberUids.filter(id => id !== ownerUid);
            if (others.length) members ??= await readMembers(db, home.id);
            if (!others.length || others.every(id => members.has(id))) {
              spent += cost(rule);
              counts.calls++;
              try {
                const result = await refill(home.id, doc.id, doc.data().revision, today, today + 62, ownerUid);
                counts.created += result.created;
              } catch (error) {
                if (!expectedFailures.has(error.code)) throw error;
                counts.deferred++;
              }
            } else counts.deferred++;
          }
          cursor = { homeId: home.id, choreId: doc.id };
          counts.scanned++;
          if (spent >= BUDGET || counts.scanned >= MAX_DEFINITIONS) { capped = true; break scan; }
        }
      }
      cursor = { homeId: home.id, choreId: null };
      if (counts.homes >= MAX_HOMES) { capped = true; break scan; }
    }
  }
  await db.runTransaction(async tx => {
    if ((await tx.get(job)).data()?.lease !== lease) throw new Error('Refill lease changed');
    tx.set(job, { finishedDay: today, cursor: capped ? cursor : null });
  });
  return { ...counts, capped };
}

export const refillSharedSchedules = onSchedule({
  region: 'asia-northeast3', timeZone: 'Asia/Seoul', schedule: '5 0 * * *',
  concurrency: 1, maxInstances: 1, timeoutSeconds: 540,
  retryCount: 1, minBackoffSeconds: 600, maxBackoffSeconds: 600,
}, async event => {
  if (!sharingEnabled(process.env)) return;
  try {
    const result = await runSharedRefill({
      db: getFirestore(), scheduleTime: event.scheduleTime,
      projectIds: [process.env.GCLOUD_PROJECT, process.env.GOOGLE_CLOUD_PROJECT, getApp().options.projectId],
    });
    if (result.deferred || result.capped) console.warn('Shared schedule refill pending', result);
    else console.info('Shared schedule refill', result);
  } catch {
    // No household, user or occurrence identifiers in scheduler logs.
    throw new Error('Shared schedule refill failed');
  }
});
