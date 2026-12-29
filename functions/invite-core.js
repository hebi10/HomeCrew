import { createHash, randomBytes } from 'node:crypto';
import { ownershipRevision } from './membership-core.js';

export const INVITE_TTL_MS = 24 * 60 * 60 * 1000;
export const RATE_WINDOW_MS = 15 * 60 * 1000;
export const MAX_ATTEMPTS = 10;
export const MAX_HOUSEHOLD_MEMBERS = 8;

export function createInviteCode() {
  const raw = randomBytes(8).toString('hex').toUpperCase();
  return raw.match(/.{1,4}/g).join('-');
}

export function normalizeInviteCode(value) {
  if (typeof value !== 'string') throw new Error('invalid-invite-code');
  const code = value.trim().toUpperCase().replaceAll('-', '');
  if (!/^[0-9A-F]{16}$/.test(code)) throw new Error('invalid-invite-code');
  return code;
}

export function inviteDigest(normalizedCode) {
  return createHash('sha256').update('homecrew-invite-v1:' + normalizeInviteCode(normalizedCode)).digest('hex');
}

export function rateLimitNext(previous, nowEpochMillis, maxAttempts = MAX_ATTEMPTS) {
  const start = Number(previous?.windowStartMs ?? 0);
  const count = Number(previous?.attempts ?? 0);
  const current = start > 0 && nowEpochMillis - start < RATE_WINDOW_MS
    ? { windowStartMs: start, attempts: count + 1 }
    : { windowStartMs: nowEpochMillis, attempts: 1 };
  if (current.attempts > maxAttempts) throw new Error('rate-exceeded');
  return current;
}

export function requireHouseholdId(value) {
  if (typeof value !== 'string' || value.length < 1 || value.length > 128 ||
    value === '.' || value === '..' || value.includes('/')) {
    throw new Error('invalid-household');
  }
  return value;
}

export function requireAvailableMemberSlot(value) {
  if (!Number.isInteger(value) || value < 1 || value >= MAX_HOUSEHOLD_MEMBERS) {
    throw new Error('household-capacity-exceeded');
  }
  return value;
}

export function requireRemovableMemberCount(value) {
  if (!Number.isInteger(value) || value <= 1 || value > MAX_HOUSEHOLD_MEMBERS) {
    throw new Error('invalid-member-count');
  }
  return value;
}

export function inviteIsCurrent(invite, home, now) {
  return !!home && !!invite && home.ownerUid === invite.createdBy &&
    ownershipRevision(home) === invite.ownershipRevision &&
    typeof invite.expiresAt?.toMillis === 'function' && invite.expiresAt.toMillis() > now;
}

// This transition table is used only after validating the household and owner epoch.
// A request never changes applicants, even if the first one cancels.
export function inviteDecision(invite, actor, action, expectedDisplayName) {
  const owner = invite.createdBy === actor;
  if (invite.status === 'active' && owner && action === 'REVOKE' && expectedDisplayName == null) {
    return 'revoked';
  }
  if (invite.status !== 'pending') throw new Error('invalid-invite-state');
  if (action === 'CANCEL' && invite.acceptedBy === actor) return 'cancelled';
  if (!owner || !invite.displayName || invite.displayName !== expectedDisplayName) {
    throw new Error('unconfirmed-request');
  }
  if (action === 'APPROVE') return 'used';
  if (action === 'REJECT') return 'rejected';
  if (action === 'REVOKE') return 'revoked';
  throw new Error('invalid-invite-action');
}
