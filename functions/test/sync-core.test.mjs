import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  normalizeRemoteChore, nextRevision, mutationDigest, requireDocumentId,
  remoteOccurrenceId, validateScheduledEpochDay, canEditDefinition, normalizeSkipReason,
  transitionProblem, skipDigest,
} from '../sync-core.js';

const task = { id: 'chore-123', name: ' 설거지 ', category: '주방', points: 2, description: '',
  assigneeUid: 'alice-uid' };

test('chore input is trimmed and bounded before server writes', () => {
  assert.equal(normalizeRemoteChore(task).name, '설거지');
  assert.throws(() => normalizeRemoteChore({ ...task, points: -1 }));
  assert.throws(() => normalizeRemoteChore({ ...task, assigneeUid: '../other' }));
  assert.throws(() => normalizeRemoteChore({ ...task, name: 'x'.repeat(121) }));
});

test('multi-device edits use expected revision and never overwrite stale changes', () => {
  assert.equal(nextRevision(4, 4), 5);
  assert.throws(() => nextRevision(5, 4), /revision-conflict/);
  assert.throws(() => nextRevision(0, 0));
});

test('completion retries retain stable operation hashes and detect different payloads', () => {
  const args = ['house-1', 'alice', '12345678-1234-1234-1234-123456789abc', 'occ-1'];
  const a = mutationDigest(...args, true);
  assert.equal(a, mutationDigest(...args, true));
  assert.notEqual(a, mutationDigest(...args, false));
  assert.throws(() => mutationDigest('home', 'u', 'short', 'occ-1', true));
});

test('path segments cannot escape parent collection', () => {
  for (const value of ['', '.', '..', '../../x', 'a/b']) {
    assert.throws(() => requireDocumentId(value));
  }
});

test('one occurrence per task per day has a stable non-forgeable document path', () => {
  const a = remoteOccurrenceId('chore-123', 20774);
  assert.match(a, /^[a-f0-9]{64}$/);
  assert.equal(remoteOccurrenceId('chore-123', 20774), a);
  assert.notEqual(remoteOccurrenceId('chore-123', 20775), a);
  assert.notEqual(remoteOccurrenceId('chore-124', 20774), a);
  assert.throws(() => remoteOccurrenceId('../other', 20774));
});

test('server day bound rejects stale and arbitrary future occurrence generation', () => {
  // 2026-11-17 at 00:00 UTC, 2026-11-17 in Seoul.
  const now = Date.UTC(2026, 10, 17, 0);
  const today = Math.floor((now + 9 * 3600000) / 86400000);
  assert.equal(validateScheduledEpochDay(today, now), today);
  assert.equal(validateScheduledEpochDay(today + 62, now), today + 62);
  for (const day of [today - 1, today + 63, 1.5, NaN]) {
    assert.throws(() => validateScheduledEpochDay(day, now));
  }
});

test('scheduled time is optional on legacy requests and validated in Seoul wall time', () => {
  assert.equal(normalizeRemoteChore(task).scheduledTime, undefined);
  for (const time of ['00:00', '09:01', '23:59']) {
    assert.equal(normalizeRemoteChore({ ...task, scheduledTime: time }).scheduledTime, time);
  }
  for (const time of ['', '1:30', '24:00', '10:60', 900, null]) {
    assert.throws(() => normalizeRemoteChore({ ...task, scheduledTime: time }));
  }
  assert.throws(() => nextRevision(Number.MAX_SAFE_INTEGER, Number.MAX_SAFE_INTEGER));
});

test('only owner and creator edit a definition, independent of assignment', () => {
  const def = { creatorUid: 'writer', assigneeUid: 'worker' };
  assert.ok(canEditDefinition(def, 'owner', 'owner'));
  assert.ok(canEditDefinition(def, 'owner', 'writer'));
  assert.equal(canEditDefinition(def, 'owner', 'worker'), false);
  assert.equal(canEditDefinition({}, 'owner', 'other'), false);
});

test('only an open occurrence can be completed and only its actual completer or owner can undo', () => {
  const open = { assignedUid: 'writer', completed: false, completedByUid: null };
  const done = { ...open, completed: true, completedByUid: 'worker', completedAt: 123 };
  const check = (row, completed, user) => transitionProblem(row, 'completion', completed, user, 'owner');
  assert.equal(check(open, true, 'worker'), null);
  assert.equal(check(open, false, 'owner'), 'failed-precondition');
  assert.equal(check(done, true, 'owner'), 'failed-precondition');
  assert.equal(check(done, false, 'writer'), 'permission-denied');
  assert.equal(check(done, false, 'worker'), null);
  assert.equal(check(done, false, 'owner'), null);
  for (const patch of [{ scheduleCancelledAt: 1 }, { skippedAt: 1 }, { completedByUid: 'other' }]) {
    assert.equal(check({ ...open, ...patch }, true, 'owner'), 'failed-precondition');
  }
});

test('skip and undo are only for the assigned member or owner and cannot overwrite history', () => {
  const open = { assignedUid: 'worker', completed: false };
  const skipped = { ...open, skippedAt: 123 };
  const check = (row, skip, user) => transitionProblem(row, 'skip', skip, user, 'owner');
  assert.equal(check(open, true, 'worker'), null);
  assert.equal(check(open, true, 'member'), 'permission-denied');
  assert.equal(check(skipped, false, 'owner'), null);
  assert.equal(check(skipped, false, 'worker'), null);
  assert.equal(check(skipped, false, 'member'), 'permission-denied');
  assert.equal(check(skipped, true, 'worker'), 'failed-precondition');
  assert.equal(check(open, false, 'owner'), 'failed-precondition');
  for (const patch of [{ completed: true }, { completedAt: 1 }, { scheduleCancelledAt: 1 }]) {
    assert.equal(check({ ...open, ...patch }, true, 'owner'), 'failed-precondition');
  }
  assert.equal(normalizeSkipReason(' 휴일 ', true), '휴일');
  assert.equal(normalizeSkipReason(' ', true), null);
  assert.equal(normalizeSkipReason(undefined, false), null);
  assert.throws(() => normalizeSkipReason('x'.repeat(121), true));
  assert.throws(() => normalizeSkipReason('휴일', false));
  const args = ['house', 'worker', '12345678-1234-1234-1234-123456789abc', 'row'];
  const skip = skipDigest(...args, true, '휴일', 1);
  assert.notEqual(skip, mutationDigest(...args, true, 1));
  assert.notEqual(skip, skipDigest(...args, true, '행사', 1));
  assert.notEqual(skip, skipDigest(...args, true, '휴일', 2));
  assert.notEqual(mutationDigest(...args, true, 1), mutationDigest(...args, true, 2));
});
