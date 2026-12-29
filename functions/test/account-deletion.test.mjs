import { test } from 'node:test';
import assert from 'node:assert/strict';
import { deletionEnabled, freshConsent, planAccountCleanup, finishAuthentication } from '../account-deletion-core.js';

const now = 1700000000000;
const uid = 'person';
const token = { auth_time: now / 1000, firebase: { sign_in_provider: 'google.com' } };
const data = { expectedUid: uid, confirmation: 'DELETE_MY_ACCOUNT' };
const home = ['households/h', { ownerUid: 'owner', memberCount: 2 }];
const membership = ['households/h/members/person', { uid, role: 'member', householdId: 'h' }];
const index = ['users/person/households/h', { role: 'member', householdId: 'h' }];
const run = rows => planAccountCleanup(uid, new Map(rows), now, () => 'former-random');

test('only HomeCrew with both explicit release switches can process deletion', () => {
  const project = 'homecrew-1b14b';
  const enabled = { HOMECREW_SHARING_ENABLED: 'true', HOMECREW_ACCOUNT_DELETION_ENABLED: 'true' };
  assert.equal(deletionEnabled(project, enabled), true);
  assert.equal(deletionEnabled(project, { ...enabled, GCLOUD_PROJECT: project }), true);
  for (const target of [undefined, '', 'test-group', 'homecrew-1b14b-test', ' homecrew-1b14b']) {
    assert.equal(deletionEnabled(target, enabled), false);
  }
  assert.equal(deletionEnabled(project, { ...enabled, GCLOUD_PROJECT: 'test-group' }), false);
  assert.equal(deletionEnabled(project), false);
  assert.equal(deletionEnabled(project, project), false);
  for (const key of Object.keys(enabled)) {
    for (const value of [undefined, true, 'TRUE', 'false', '1', 'true ']) {
      assert.equal(deletionEnabled(project, { ...enabled, [key]: value }), false);
    }
  }
});

test('requires recent Google consent for this UID', () => {
  assert.ok(freshConsent(uid, token, data, now));
  for (const altered of [{}, { ...token, auth_time: now / 1000 + 1 },
    { ...token, auth_time: now / 1000 - 301 }, { ...token, firebase: {} }]) {
    assert.equal(freshConsent(uid, altered, data, now), false);
  }
  for (const altered of [{}, { ...data, expectedUid: 'other' }, { ...data, confirmation: false },
    { ...data, targetUid: 'other' }]) assert.equal(freshConsent(uid, token, altered, now), false);
});

test('blocks ownership, transfers, staging, stale indexes, locks and unexpected records before writes', () => {
  for (const rows of [
    [[home[0], { ownerUid: uid, memberCount: 1 }]], // Even an empty sole-owner space needs manual review.
    [[home[0], { ownerUid: uid, memberCount: 2 }]],
    [home, membership],
    [home, index],
    [[home[0], { ...home[1], migrationPublishLock: {} }], membership, index],
    [home, ['households/h/migrationStaging/current', { ownerUid: uid }]],
    [home, ['households/h/membershipControl/transfer', { memberUid: uid, expiresAt: { toMillis: () => now + 1 } }]],
    [home, ['households/h/unknown/id', { uid }]]
  ]) assert.throws(() => run(rows));
});

test('revokes memberships and invites, preserves shared history, leaves unrelated people intact', () => {
  const result = run([home, membership, index,
    ['households/h/memberProfiles/person', { uid, displayName: 'private' }],
    ['householdInvites/key', { acceptedBy: uid, displayName: 'private' }],
    ['households/h/membershipControl/transfer', { memberUid: uid, expiresAt: { toMillis: () => now - 1 } }],
    ['households/h/chores/c', { creatorUid: uid, assigneeUid: uid, revision: 1,
      schedule: { memberUids: [uid, 'another'] } }],
    ['households/h/occurrences/day', { revision: 2, completed: true, completedByUid: uid, assignedUid: 'another' }],
    ['households/h/operations/migration', { memberUids: [uid, 'owner'], actorUid: 'owner' }]
  ]);
  assert.equal(result.get(home[0]).memberCount, 1);
  for (const path of [membership[0], index[0], 'households/h/memberProfiles/person',
    'householdInvites/key', 'households/h/membershipControl/transfer']) assert.equal(result.get(path), null);
  const task = result.get('households/h/chores/c');
  assert.equal(task.creatorUid, 'former-random');
  assert.equal(task.assigneeUid, 'another');
  assert.deepEqual(task['schedule.memberUids'], ['another']);
  assert.deepEqual(result.get('households/h/occurrences/day'), { completedByUid: 'former-random', revision: 3 });
  assert.deepEqual(result.get('households/h/operations/migration').memberUids, ['former-random', 'owner']);
});

test('Auth cleanup never runs before committed cleanup, resumes safely after interruption', async () => {
  const account = { metadata: { creationTime: 'first' } };
  const job = { state: 'AUTH_PENDING', created: 'first' };
  let attempts = 0;
  const auth = { getUser: async () => account, deleteUser: async id => {
    assert.equal(id, uid);
    if (++attempts === 1) throw new Error('network');
  } };
  await assert.rejects(finishAuthentication(auth, uid, { ...job, state: 'UNCONFIRMED' }));
  await assert.rejects(finishAuthentication(auth, uid, { ...job, created: 'reused' }));
  assert.equal(attempts, 0);
  await assert.rejects(finishAuthentication(auth, uid, job), /network/);
  await finishAuthentication(auth, uid, job);
  auth.getUser = async () => { throw Object.assign(new Error(), { code: 'auth/user-not-found' }); };
  await finishAuthentication(auth, uid, job);
  assert.equal(attempts, 2);
});

test('a sole departing assignee leaves history anonymous and future work with the owner', () => {
  const plan = run([home,
    ['households/h/chores/solo', { assigneeUid: uid, revision: 2, schedule: { memberUids: [uid] } }],
    ['households/h/occurrences/history', { revision: 2, completed: true, assignedUid: uid, completedByUid: uid }],
    ['households/h/occurrences/skipped', { revision: 4, skippedAt: now, skippedByUid: uid, scheduleAdjustedByUid: uid }],
    ['households/h/occurrences/next', { revision: 2, completed: false, assignedUid: uid, scheduledEpochDay: 30000 }]
  ]);
  assert.deepEqual(plan.get('households/h/chores/solo')['schedule.memberUids'], ['owner']);
  assert.equal(plan.get('households/h/occurrences/history').assignedUid, 'former-random');
  assert.equal(plan.get('households/h/occurrences/next').assignedUid, 'owner');
  assert.equal(plan.get('households/h/occurrences/skipped').skippedByUid, 'former-random');
  assert.equal(plan.get('households/h/occurrences/skipped').scheduleAdjustedByUid, 'former-random');
  assert.throws(() => run(Array.from({ length: 401 }, (_, i) =>
    ['households/' + i, { ownerUid: 'another', memberCount: 1 }])));
});
