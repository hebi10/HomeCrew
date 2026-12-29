import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  inviteIsCurrent, inviteDecision, createInviteCode, normalizeInviteCode, inviteDigest, rateLimitNext,
  requireHouseholdId, INVITE_TTL_MS, MAX_HOUSEHOLD_MEMBERS,
  requireAvailableMemberSlot, requireRemovableMemberCount,
} from '../invite-core.js';

test('invite code is random-looking 64-bit uppercase hex with safe copy separators', () => {
  const first = createInviteCode();
  const second = createInviteCode();
  assert.match(first, /^[A-F0-9]{4}(-[A-F0-9]{4}){3}$/);
  assert.notEqual(first, second);
  assert.equal(normalizeInviteCode(first.toLowerCase()), first.replaceAll('-', ''));
  assert.equal(inviteDigest(first), inviteDigest(first.replaceAll('-', '')));
  assert.equal(inviteDigest(first).length, 64);
});
test('rejects short, injected and invalid codes', () => {
  for (const value of [null, '', '1234', '../abcdefgh', 'invalid-codes!!!']) {
    assert.throws(() => normalizeInviteCode(value));
  }
});
test('limits failed attempts to ten in fifteen minutes', () => {
  const now = 1234567890;
  let state;
  for (let i = 0; i < 10; i++) state = rateLimitNext(state, now);
  assert.equal(state.attempts, 10);
  assert.throws(() => rateLimitNext(state, now), /rate-exceeded/);
  assert.equal(rateLimitNext(state, now + 15 * 60 * 1000).attempts, 1);
});
test('cannot use path traversal or empty household ID', () => {
  for (const value of ['', null, '../p', 'a/b', '.', '..']) {
    assert.throws(() => requireHouseholdId(value));
  }
  assert.equal(requireHouseholdId('my-house'), 'my-house');
  assert.equal(INVITE_TTL_MS, 24 * 60 * 60 * 1000);
  assert.equal(MAX_HOUSEHOLD_MEMBERS, 8);
});

test('household capacity cannot become zero, negative or exceed eight', () => {
  for (let count = 1; count <= 7; count++) assert.equal(requireAvailableMemberSlot(count), count);
  for (const invalid of [0, -1, 8, 9, 1.5, null]) {
    assert.throws(() => requireAvailableMemberSlot(invalid));
  }
  for (let count = 2; count <= 8; count++) assert.equal(requireRemovableMemberCount(count), count);
  for (const invalid of [0, 1, 9, -1, null]) {
    assert.throws(() => requireRemovableMemberCount(invalid));
  }
});

test('invitations bind to an owner epoch and expire even if approval was already requested', () => {
  const home = { ownerUid: 'owner', ownershipRevision: 2 };
  const invite = { createdBy: 'owner', ownershipRevision: 2, expiresAt: { toMillis: () => 501 } };
  assert.equal(inviteIsCurrent(invite, home, 500), true);
  assert.equal(inviteIsCurrent(invite, home, 501), false);
  assert.equal(inviteIsCurrent(invite, { ...home, ownerUid: 'other' }, 500), false);
  assert.equal(inviteIsCurrent(invite, { ...home, ownershipRevision: 4 }, 500), false);
  assert.equal(inviteIsCurrent({ ...invite, expiresAt: null }, home, 500), false);
});

test('only the owner can approve the exact nickname shown and only the requester can cancel', () => {
  const invite = { status: 'pending', createdBy: 'owner', acceptedBy: 'actor', displayName: '단짝' };
  assert.equal(inviteDecision(invite, 'owner', 'APPROVE', '단짝'), 'used');
  assert.equal(inviteDecision(invite, 'owner', 'REJECT', '단짝'), 'rejected');
  assert.equal(inviteDecision(invite, 'owner', 'REVOKE', '단짝'), 'revoked');
  assert.equal(inviteDecision(invite, 'actor', 'CANCEL'), 'cancelled');
  assert.equal(inviteDecision({ ...invite, status: 'active' }, 'owner', 'REVOKE'), 'revoked');
  for (const user of ['actor', 'other']) {
    for (const action of ['APPROVE', 'REJECT', 'REVOKE']) {
      assert.throws(() => inviteDecision(invite, user, action, '단짝'));
    }
  }
  assert.throws(() => inviteDecision(invite, 'owner', 'CANCEL'));
  assert.throws(() => inviteDecision(invite, 'owner', 'APPROVE', '다른 사람'));
  for (const status of ['active', 'used', 'rejected', 'revoked', 'cancelled']) {
    assert.throws(() => inviteDecision({ ...invite, status }, 'owner', 'APPROVE', '단짝'));
  }
});
