import { createHash } from 'node:crypto';

export function requireDocumentId(value) {
  if (typeof value !== 'string' || !/^[a-zA-Z0-9][a-zA-Z0-9_.-]{0,127}$/.test(value) ||
    value === '.' || value === '..') throw new Error('invalid-document-id');
  return value;
}

export function normalizeRemoteChore(raw) {
  if (!raw || typeof raw !== 'object') throw new Error('invalid-chore');
  const id = requireDocumentId(raw.id);
  const name = typeof raw.name === 'string' ? raw.name.trim() : '';
  const category = typeof raw.category === 'string' ? raw.category.trim() : '';
  const description = typeof raw.description === 'string' ? raw.description.trim() : '';
  const assigneeUid = typeof raw.assigneeUid === 'string' ? raw.assigneeUid : '';
  const points = raw.points;
  if (!name || name.length > 120 || category.length > 64 || description.length > 2000 ||
    !Number.isInteger(points) || points < 1 || points > 5 || !assigneeUid ||
    assigneeUid.length > 128 || assigneeUid.includes('/')) throw new Error('invalid-chore');
  const chore = { id, name, category, description, points, assigneeUid };
  // Older clients omit the clock entirely. Never erase a previously saved time
  // when processing their requests.
  if (raw.scheduledTime !== undefined) {
    if (typeof raw.scheduledTime !== 'string' || !/^([01][0-9]|2[0-3]):[0-5][0-9]$/.test(raw.scheduledTime)) {
      throw new Error('invalid-time');
    }
    chore.scheduledTime = raw.scheduledTime;
  }
  return chore;
}

export function nextRevision(current, expected) {
  if (!Number.isSafeInteger(current) || current < 1 || current >= Number.MAX_SAFE_INTEGER ||
    !Number.isSafeInteger(expected) || expected < 1) throw new Error('invalid-revision');
  if (current !== expected) throw new Error('revision-conflict');
  return current + 1;
}

export function canEditDefinition(definition, ownerUid, uid) {
  return uid === ownerUid || uid === definition.creatorUid;
}

export function normalizeSkipReason(raw, skipped) {
  if (raw == null) return null;
  if (typeof raw !== 'string' || raw.length > 120 || (!skipped && raw.trim())) {
    throw new Error('invalid-skip-reason');
  }
  return raw.trim() || null;
}

// A successful transition may never replace another member's attribution.
// Callers check membership and the observed revision in the same transaction.
export function transitionProblem(row, type, enabled, uid, ownerUid) {
  const invalid = 'failed-precondition';
  if (row.scheduleCancelledAt != null || typeof row.completed !== 'boolean' ||
      typeof enabled !== 'boolean' ||
      (!row.completed && (row.completedAt != null || row.completedByUid != null))) return invalid;
  if (type === 'skip') {
    if (row.completed || (row.skippedAt != null) === enabled) return invalid;
    return uid === ownerUid || uid === row.assignedUid ? null : 'permission-denied';
  }
  if (type !== 'completion' || row.skippedAt != null || row.completed === enabled) return invalid;
  if (!enabled && uid !== ownerUid && uid !== row.completedByUid) return 'permission-denied';
  return null;
}

export function mutationDigest(householdId, uid, requestId, targetId, completed, expectedRevision) {
  if (typeof requestId !== 'string' || !/^[a-zA-Z0-9_-]{20,72}$/.test(requestId)) {
    throw new Error('invalid-mutation-id');
  }
  return createHash('sha256').update(JSON.stringify({
    householdId, uid, requestId, targetId, completed, expectedRevision,
  })).digest('hex');
}

export function skipDigest(householdId, uid, requestId, targetId, skipped, reason, expectedRevision) {
  return mutationDigest(householdId, uid, requestId, targetId, { type: 'skip', skipped, reason }, expectedRevision);
}

export function remoteOccurrenceId(choreId, scheduledEpochDay) {
  requireDocumentId(choreId);
  if (!Number.isSafeInteger(scheduledEpochDay)) throw new Error('invalid-occurrence-date');
  return createHash('sha256')
    .update('homecrew-occurrence-v1:' + choreId + ':' + scheduledEpochDay)
    .digest('hex');
}

export function validateScheduledEpochDay(epochDay, nowEpochMillis = Date.now()) {
  if (!Number.isSafeInteger(epochDay) || !Number.isFinite(nowEpochMillis)) {
    throw new Error('invalid-occurrence-date');
  }
  // The household's first release uses Asia/Seoul for its daily schedule.
  const today = Math.floor((nowEpochMillis + 9 * 60 * 60 * 1000) / 86400000);
  if (epochDay < today || epochDay > today + 62) {
    throw new Error('outside-planning-horizon');
  }
  return epochDay;
}
