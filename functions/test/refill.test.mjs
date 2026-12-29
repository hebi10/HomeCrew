import { test } from 'node:test';
import assert from 'node:assert/strict';
import { runSharedRefill } from '../refill.js';

const atMidnight = Date.UTC(2026, 11, 29, 15, 5); // Dec 30, 00:05 Seoul
const today = Date.UTC(2026, 11, 30) / 86400000;
const home = { id: 'home', ownerUid: 'owner' };
const rule = { startEpochDay: today, repeatMode: 'DAILY', assignmentMode: 'FIXED', memberUids: ['owner'] };
const chore = (id, schedule = rule) => ({ id, schedule, revision: 3 });

// A deterministic document-ID cursor and transaction double. No network,
// credentials, Firebase app initialization or production records are needed.
function fixture(chores, members = [], homes = [home]) {
  const docs = {
    households: homes, 'households/home/chores': chores, 'households/home/members': members,
  };
  const state = { calls: [], reads: [], job: null };
  const db = {
    doc: path => path,
    async runTransaction(fn) {
      return fn({
        get: async () => ({ data: () => state.job }),
        set: (_ref, value) => { state.job = value; },
      });
    },
    collection(path) {
      let rows = docs[path] ?? [], size;
      return {
        orderBy() { return this; }, select() { return this; },
        limit(n) { size = n; return this; },
        startAt(id) { rows = rows.filter(row => row.id >= id); return this; },
        startAfter(id) { rows = rows.filter(row => row.id > id); return this; },
        endAt(id) { rows = rows.filter(row => row.id <= id); return this; },
        async get() {
          assert.ok(size > 0 && size <= 16);
          state.reads.push(path);
          return { docs: rows.slice(0, size).map(row => ({ id: row.id, data: () => row })) };
        },
      };
    },
  };
  state.run = (overrides = {}) => runSharedRefill({
    db, projectIds: ['homecrew-1b14b'], now: () => atMidnight,
    env: { HOMECREW_SHARING_ENABLED: 'true' },
    scheduleTime: new Date(atMidnight).toISOString(),
    refill: async (...args) => { state.calls.push(args); return { created: 1, existing: 62 }; },
    ...overrides,
  });
  return state;
}

test('wrong, absent, conflicting project IDs and delayed jobs do not touch Firestore', async () => {
  const f = fixture([chore('a')]);
  for (const ids of [[], [undefined], ['other'], ['homecrew-1b14b', 'other']]) {
    await f.run({ projectIds: ids });
  }
  await f.run({ scheduleTime: new Date(atMidnight - 86400000).toISOString() });
  assert.equal(f.job, null);
  assert.deepEqual(f.reads, []);
});

test('explicit sharing opt-in is mandatory and emulator settings always veto the job', async () => {
  const f = fixture([chore('a')]);
  for (const value of [undefined, '', 'false', 'TRUE', '1', true]) {
    await f.run({ env: { HOMECREW_SHARING_ENABLED: value } });
  }
  for (const setting of [
    'FUNCTIONS_EMULATOR', 'FIRESTORE_EMULATOR_HOST', 'FIREBASE_AUTH_EMULATOR_HOST',
    'FIREBASE_EMULATOR_HUB', 'PUBSUB_EMULATOR_HOST', 'FIREBASE_DATABASE_EMULATOR_HOST',
  ]) {
    await f.run({ env: { HOMECREW_SHARING_ENABLED: 'true', [setting]: 'true' } });
  }
  assert.equal(f.job, null);
  assert.deepEqual(f.reads, []);
  assert.deepEqual(f.calls, []);
});

test('one 63-day Seoul window, owner identity, same-day deduplication and lease exclusion', async () => {
  const f = fixture([chore('a')]);
  assert.equal((await f.run()).created, 1);
  assert.deepEqual(f.calls, [['home', 'a', 3, today, today + 62, 'owner']]);
  const reads = f.reads.length;
  await f.run();
  assert.equal(f.reads.length, reads);
  const other = fixture([chore('a')]);
  other.job = { leaseUntil: atMidnight + 1 };
  await other.run();
  assert.deepEqual(other.calls, []);
});

test('only approved current members qualify, and the transaction checks again after a departure', async () => {
  const fixed = uid => ({ ...rule, memberUids: [uid] });
  const f = fixture([
    chore('a', fixed('removed')), chore('b', fixed('outsider')), chore('c', fixed('current')),
    chore('d', fixed('current')), { ...chore('e'), ended: true }, chore('f', null),
    chore('g', { ...rule, startEpochDay: today + 63 }),
    chore('h', { ...rule, repeatMode: 'NONE', startEpochDay: today - 2 }),
  ], [
    { id: 'current', uid: 'current', role: 'member', householdId: 'home' },
    { id: 'outsider', uid: 'outsider', role: 'member', householdId: 'other' },
  ], [home, { id: 'locked', ownerUid: 'admin', migrationPublishLock: 'locked' }]);
  const called = [];
  await f.run({ refill: async (_home, id) => {
    called.push(id);
    if (id === 'c') throw Object.assign(new Error(), { code: 'failed-precondition' });
    return { created: 0 };
  } });
  assert.deepEqual(called, ['c', 'd']);
  assert.equal(f.reads.filter(path => path.endsWith('/members')).length, 1);
  assert.ok(!f.reads.includes('households/locked/chores'));
});

test('bounded paging resumes at the next unprocessed chore and wraps without duplicates', async () => {
  const f = fixture(Array.from({ length: 70 }, (_, i) => chore('c' + String(i).padStart(2, '0'))));
  await f.run();
  assert.equal(f.calls.length, 64);
  assert.equal(f.calls.at(-1)[1], 'c63');
  assert.ok(f.reads.every(path => !path.endsWith('/members')));
  const tomorrow = atMidnight + 86400000;
  await f.run({ now: () => tomorrow, scheduleTime: new Date(tomorrow).toISOString() });
  assert.equal(f.calls[64][1], 'c64');
  assert.equal(new Set(f.calls.slice(64).map(args => args[1])).size, 64);
});

test('balanced work has a separate cost ceiling and transient errors never mark a full day complete', async () => {
  const f = fixture(Array.from({ length: 10 }, (_, i) =>
    chore('c' + i, { ...rule, assignmentMode: 'BALANCED' })));
  await f.run();
  assert.equal(f.calls.length, 5);
  const retry = fixture([chore('a')]);
  await assert.rejects(retry.run({ refill: async () => { throw new Error('temporary'); } }));
  assert.notEqual(retry.job.finishedDay, today);
  await retry.run({ now: () => atMidnight + 600000 });
  assert.equal(retry.calls.length, 1);
});

test('a large set of inactive homes cannot starve the next household forever', async () => {
  const inactive = Array.from({ length: 34 }, (_, i) =>
    ({ id: 'hh' + String(i).padStart(2, '0'), ownerUid: 'owner' }));
  const f = fixture([chore('a')], [], [...inactive, home]);
  const first = await f.run();
  assert.equal(first.homes, 32);
  assert.equal(first.capped, true);
  assert.deepEqual(f.calls, []);
  const tomorrow = atMidnight + 86400000;
  await f.run({ now: () => tomorrow, scheduleTime: new Date(tomorrow).toISOString() });
  assert.equal(f.calls.length, 1);
  assert.equal(f.calls[0][0], 'home');
});
