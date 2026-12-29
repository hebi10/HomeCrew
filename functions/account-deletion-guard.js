import { HttpsError } from 'firebase-functions/v2/https';
import { getApp } from 'firebase-admin/app';
import { validMemberUid } from './membership-core.js';
import { deletionEnabled } from './account-deletion-core.js';

export function deletionRuntimeEnabled() {
  const project = getApp().options.projectId || process.env.GCLOUD_PROJECT;
  return deletionEnabled(project, process.env);
}

function lockRef(db, uid) {
  if (!validMemberUid(uid)) throw new HttpsError('unauthenticated', 'Firebase account required.');
  return db.collection('accountDeletionRequests').doc(uid);
}

function checkActive(snapshot) {
  if (snapshot.exists) throw new HttpsError('permission-denied', 'Account access suspended.');
}

// Read during the same transaction as the protected operation, before any writes.
export async function requireActiveAccount(tx, db, uid) {
  checkActive(await tx.get(lockRef(db, uid)));
}

export async function assertActiveAccount(db, uid) {
  checkActive(await lockRef(db, uid).get());
}
