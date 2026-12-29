import { validMemberUid } from './membership-core.js';

export function deletionEnabled(project, env) {
  return project === 'homecrew-1b14b' &&
    (env?.GCLOUD_PROJECT === undefined || env.GCLOUD_PROJECT === project) &&
    env?.HOMECREW_ACCOUNT_DELETION_ENABLED === 'true' &&
    env?.HOMECREW_SHARING_ENABLED === 'true';
}

export function freshConsent(uid, token, data, now) {
  const issued = token?.auth_time;
  return validMemberUid(uid) && token?.firebase?.sign_in_provider === 'google.com' &&
    Number.isSafeInteger(issued) && issued > 0 && issued * 1000 <= now && now - issued * 1000 <= 300000 &&
    data?.expectedUid === uid && data.confirmation === 'DELETE_MY_ACCOUNT' && Object.keys(data).length === 2;
}

function requireSafe(ok) {
  if (!ok) throw new Error('manual-review-required');
}

function next(value) {
  requireSafe(Number.isSafeInteger(value) && value > 0 && value < Number.MAX_SAFE_INTEGER);
  return value + 1;
}

// Only server-inventoried documents, never request parameters. A null patch is a
// removal, an object is a field-level update. No writes until all checks pass.
export function planAccountCleanup(uid, rows, now, makeAlias) {
  requireSafe(validMemberUid(uid) && rows.size <= 400);
  const patches = new Map();
  const aliases = new Map();
  for (const [path, row] of rows) {
    const [root, id, group, key, ...rest] = path.split('/');
    requireSafe(id && !rest.length);
    if (root === 'users') {
      requireSafe(id === uid);
      if (group) {
        requireSafe(group === 'households' && row.householdId === key && row.role === 'member');
        requireSafe(rows.has('households/' + key + '/members/' + uid));
      }
      patches.set(path, null);
      continue;
    }
    if (root === 'householdInvites') {
      requireSafe(!group && (row.createdBy === uid || row.acceptedBy === uid));
      patches.set(path, null);
      continue;
    }
    requireSafe(root === 'households');
    const homePath = 'households/' + id;
    const home = rows.get(homePath);
    requireSafe(validMemberUid(home?.ownerUid) && home.ownerUid !== uid && !('migrationPublishLock' in home));
    if (!group) continue;
    requireSafe(key);
    if (!aliases.has(id)) aliases.set(id, makeAlias());
    const alias = aliases.get(id);
    if (group === 'members') {
      const index = rows.get('users/' + uid + '/households/' + id);
      requireSafe(key === uid && row.uid === uid && row.role === 'member' && row.householdId === id &&
        index?.role === 'member' && index.householdId === id &&
        Number.isInteger(home.memberCount) && home.memberCount >= 2 && home.memberCount <= 8);
      patches.set(path, null);
      patches.set(homePath, { memberCount: home.memberCount - 1 });
    } else if (group === 'memberProfiles') {
      requireSafe(key === uid && row.uid === uid);
      patches.set(path, null);
    } else if (group === 'membershipControl') {
      requireSafe(key === 'transfer' && (row.ownerUid === uid || row.memberUid === uid) &&
        row.expiresAt?.toMillis() <= now);
      patches.set(path, null);
    } else if (group === 'chores') {
      const patch = { revision: next(row.revision) };
      if (row.creatorUid === uid) patch.creatorUid = alias;
      if (row.schedule?.memberUids?.includes(uid)) {
        const pool = row.schedule.memberUids.filter(member => member !== uid);
        patch['schedule.memberUids'] = pool.length ? pool : [home.ownerUid];
      }
      if (row.assigneeUid === uid) patch.assigneeUid = patch['schedule.memberUids']?.[0] ?? home.ownerUid;
      patches.set(path, patch);
    } else if (group === 'occurrences') {
      const patch = { revision: next(row.revision) };
      for (const field of ['assignedUid', 'completedByUid', 'scheduleAdjustedByUid', 'skippedByUid']) {
        if (row[field] === uid) patch[field] = alias;
      }
      const today = Math.floor((now + 9 * 3600000) / 86400000);
      if (row.assignedUid === uid && !row.completed && !row.skippedAt && !row.scheduleCancelledAt &&
          row.scheduledEpochDay >= today) patch.assignedUid = home.ownerUid;
      patches.set(path, patch);
    } else if (group === 'operations') {
      const patch = {};
      if (row.actorUid === uid) patch.actorUid = alias;
      if (row.defaultMemberUid === uid) patch.defaultMemberUid = alias;
      if (row.memberUids?.includes(uid)) patch.memberUids = row.memberUids.map(id => id === uid ? alias : id);
      requireSafe(Object.keys(patch).length);
      patches.set(path, patch);
    } else {
      // In-progress imports may include private JSON chunks. Never orphan them.
      throw new Error('manual-review-required');
    }
  }
  return patches;
}

export async function finishAuthentication(auth, uid, job) {
  requireSafe(validMemberUid(uid) && job?.state === 'AUTH_PENDING' &&
    typeof job.created === 'string' && job.created.length > 0);
  try {
    const account = await auth.getUser(uid);
    requireSafe(account.metadata.creationTime === job.created);
    await auth.deleteUser(uid);
  } catch (error) {
    if (error?.code !== 'auth/user-not-found') throw error;
  }
}
