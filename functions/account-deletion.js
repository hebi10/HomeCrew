import { createHash, randomUUID } from 'node:crypto';
import { onCall, HttpsError } from 'firebase-functions/v2/https';
import { onDocumentCreated } from 'firebase-functions/v2/firestore';
import { getApp } from 'firebase-admin/app';
import { getAuth } from 'firebase-admin/auth';
import { getFirestore, FieldValue, Timestamp } from 'firebase-admin/firestore';
import { validMemberUid } from './membership-core.js';
import { deletionEnabled, freshConsent, planAccountCleanup, finishAuthentication } from './account-deletion-core.js';

const options = { region: 'asia-northeast3', timeoutSeconds: 60, maxInstances: 3 };
function enabled() {
  const project = getApp().options.projectId || process.env.GCLOUD_PROJECT;
  return deletionEnabled(project, process.env.HOMECREW_DELETION_PREVIEW_PROJECT);
}

function account(request) {
  const uid = request.auth?.uid;
  if (!validMemberUid(uid) || request.data?.expectedUid !== uid) {
    throw new HttpsError('unauthenticated', 'Account changed.');
  }
  if (!enabled()) throw new HttpsError('failed-precondition', 'Deletion preview is not enabled.');
  return uid;
}

function jobRef(db, uid) {
  return db.collection('accountDeletionRequests').doc(uid);
}

export const getAccountDeletionStatus = onCall(options, async request => {
  const uid = account(request);
  const job = await jobRef(getFirestore(), uid).get();
  if (!job.exists) return { state: 'READY' };
  const state = job.data().state;
  if (!['AUTH_PENDING', 'COMPLETE'].includes(state)) throw new HttpsError('failed-precondition', 'Review required.');
  return { state };
});

// Every user-facing reference, including past memberships and operation receipts,
// must fit a single transaction. Missing indexes, unknown states or excess data
// fail closed. No partial membership changes or Auth fallback.
async function inventory(tx, db, uid) {
  const user = db.collection('users').doc(uid);
  const queries = [
    user.collection('households'),
    db.collection('households').where('ownerUid', '==', uid),
    db.collection('householdInvites').where('createdBy', '==', uid),
    db.collection('householdInvites').where('acceptedBy', '==', uid),
    ...[
      ['members', 'uid'], ['memberProfiles', 'uid'],
      ['membershipControl', 'ownerUid'], ['membershipControl', 'memberUid'],
      ['migrationStaging', 'ownerUid'], ['migrationStaging', 'header.memberUids', 'array-contains'],
      ['chores', 'creatorUid'], ['chores', 'assigneeUid'], ['chores', 'schedule.memberUids', 'array-contains'],
      ['occurrences', 'assignedUid'], ['occurrences', 'completedByUid'],
      ['occurrences', 'scheduleAdjustedByUid'], ['occurrences', 'skippedByUid'],
      ['operations', 'actorUid'], ['operations', 'defaultMemberUid'], ['operations', 'memberUids', 'array-contains'],
    ].map(([group, field, op]) => db.collectionGroup(group).where(field, op ?? '==', uid)),
  ];
  const [profile, ...snapshots] = await Promise.all([tx.get(user), ...queries.map(q => tx.get(q.limit(401)))]);
  const rows = new Map();
  if (profile.exists) rows.set(profile.ref.path, profile.data());
  const houses = new Set();
  for (const snapshot of snapshots) {
    for (const doc of snapshot.docs) {
      rows.set(doc.ref.path, doc.data());
      if (doc.ref.path.startsWith('households/')) houses.add(doc.ref.path.split('/')[1]);
    }
  }
  if (rows.size > 400 || houses.size > 50) {
    throw new HttpsError('resource-exhausted', 'Account needs manual review.');
  }
  if (houses.size) {
    const homes = await tx.getAll(...[...houses].map(id => db.collection('households').doc(id)));
    for (const home of homes) {
      if (!home.exists) throw new HttpsError('failed-precondition', 'Account needs manual review.');
      rows.set(home.ref.path, home.data());
    }
  }
  const joined = [...houses].filter(id => rows.has('households/' + id + '/members/' + uid));
  const rosters = await Promise.all(joined.map(id =>
    tx.get(db.collection('households').doc(id).collection('members').limit(9))));
  for (const [i, roster] of rosters.entries()) {
    const home = rows.get('households/' + joined[i]);
    if (home.memberCount !== roster.size + 1 || !roster.docs.some(doc => doc.id === uid) ||
        roster.docs.some(doc => doc.id !== doc.data().uid || doc.id === home.ownerUid ||
          doc.data().householdId !== joined[i] || doc.data().role !== 'member')) {
      throw new HttpsError('failed-precondition', 'Membership records need review.');
    }
  }
  return rows;
}

async function finish(ref, uid, id) {
  const snapshot = await ref.get();
  const job = snapshot.data();
  if (job?.id !== id || job?.state !== 'AUTH_PENDING') return;
  await finishAuthentication(getAuth(), uid, job);
  // Retain only a short-lived deny marker for outstanding ID tokens. Enable
  // Firestore TTL on purgeAfter before activating this restricted test service.
  await ref.firestore.runTransaction(async tx => {
    const current = (await tx.get(ref)).data();
    if (current?.id === id && current.state === 'AUTH_PENDING') {
      tx.set(ref, { state: 'COMPLETE', purgeAfter: Timestamp.fromMillis(Date.now() + 86400000) });
    }
  });
}

export const requestAccountDeletion = onCall(options, async request => {
  const uid = account(request);
  if (!freshConsent(uid, request.auth.token, request.data, Date.now())) {
    throw new HttpsError('permission-denied', 'Explicit confirmation and recent Google sign-in required.');
  }
  const db = getFirestore();
  const ref = jobRef(db, uid);
  const authUser = await getAuth().getUser(uid);
  if (authUser.disabled || !authUser.metadata.creationTime || !Number.isFinite(Date.parse(authUser.tokensValidAfterTime)) ||
      !authUser.providerData.some(provider => provider.providerId === 'google.com') ||
      request.auth.token.auth_time * 1000 < Date.parse(authUser.tokensValidAfterTime)) {
    throw new HttpsError('permission-denied', 'Sign in again.');
  }
  const id = await db.runTransaction(async tx => {
    const existing = await tx.get(ref);
    if (existing.exists) {
      const job = existing.data();
      if (job.state !== 'AUTH_PENDING' || job.created !== authUser.metadata.creationTime || !job.id) {
        throw new HttpsError('failed-precondition', 'Account needs manual review.');
      }
      return job.id;
    }
    const rows = await inventory(tx, db, uid);
    let patches;
    try {
      patches = planAccountCleanup(uid, rows, Date.now(), () => 'former-' + randomUUID());
    } catch {
      throw new HttpsError('failed-precondition', 'Transfer ownership or resolve pending changes before deletion.');
    }
    for (const [path, patch] of patches) {
      if (patch === null) tx.delete(db.doc(path));
      else if (path.includes('/operations/')) tx.update(db.doc(path), patch);
      else tx.update(db.doc(path), { ...patch, updatedAt: FieldValue.serverTimestamp() });
    }
    const digest = createHash('sha256').update(uid).digest('hex');
    for (const prefix of ['create', 'accept', 'house-create']) {
      tx.delete(db.collection('inviteRateLimits').doc(prefix + '-' + digest));
    }
    const id = randomUUID();
    tx.create(ref, { id, state: 'AUTH_PENDING', created: authUser.metadata.creationTime,
      requestedAt: FieldValue.serverTimestamp() });
    return id;
  });
  // This only runs once the membership and history changes have committed.
  await finish(ref, uid, id);
  const final = await ref.get();
  return { state: final.data()?.state === 'COMPLETE' ? 'COMPLETE' : 'AUTH_PENDING' };
});

// Trigger delivery is at least once. Re-read the exact committed job to resume
// after an interrupted callable. Never act on a UID supplied by another user.
export const finishRequestedAccountDeletion = onDocumentCreated(
  { ...options, document: 'accountDeletionRequests/{uid}', retry: true },
  async event => {
    if (!enabled() || !event.data) return;
    const uid = event.params.uid;
    const job = event.data.data();
    if (validMemberUid(uid) && job.state === 'AUTH_PENDING' && job.id) {
      await finish(event.data.ref, uid, job.id);
    }
  }
);
