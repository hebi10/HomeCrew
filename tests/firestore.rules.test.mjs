import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { before, beforeEach, after, test } from 'node:test';
import { initializeTestEnvironment, assertFails, assertSucceeds } from '@firebase/rules-unit-testing';
import {
  and, collection, deleteDoc, doc, getDoc, getDocs, or, query, serverTimestamp, setDoc, updateDoc, where,
} from 'firebase/firestore';

let environment;
const rules = readFileSync(new URL('../firestore.rules', import.meta.url), 'utf8');

before(async () => {
  environment = await initializeTestEnvironment({
    projectId: 'demo-homecrew-security-ci',
    firestore: { rules },
  });
});
beforeEach(async () => { await environment.clearFirestore(); });
after(async () => { if (environment) await environment.cleanup(); });

function db(uid) {
  return uid ? environment.authenticatedContext(uid).firestore()
    : environment.unauthenticatedContext().firestore();
}
function home(name = '우리 집', ownerUid = 'alice') {
  return {
    name, ownerUid, schemaVersion: 1, memberCount: 1,
    createdAt: serverTimestamp(), updatedAt: serverTimestamp(),
  };
}
async function createAliceHouse() {
  await environment.withSecurityRulesDisabled(async admin => {
    await setDoc(doc(admin.firestore(), 'households/house-one'), home());
  });
}
async function addServerMember(uid) {
  await environment.withSecurityRulesDisabled(async (admin) => {
    await setDoc(doc(admin.firestore(), `households/house-one/members/${uid}`), {
      uid, role: 'member', joinedAt: new Date(),
    });
  });
}

test('unauthenticated users cannot create or read any household', async () => {
  await assertFails(setDoc(doc(db(), 'households/visitor-house'), home('Visitor', 'visitor')));
  await createAliceHouse();
  await assertFails(getDoc(doc(db(), 'households/house-one')));
});

test('server creates homes and renames them, owner can read', async () => {
  await createAliceHouse();
  await assertSucceeds(getDoc(doc(db('alice'), 'households/house-one')));
  await assertFails(setDoc(doc(db('alice'), 'households/house-two'), home()));
  await assertFails(updateDoc(doc(db('alice'), 'households/house-one'), {
    name: '우리 가족', updatedAt: serverTimestamp(),
  }));
  const result = await getDoc(doc(db('alice'), 'households/house-one'));
  if (result.data()?.name !== '우리 집') throw new Error('client renamed a household');
});

test('locked accounts cannot read a home or change the deletion lock', async () => {
  await createAliceHouse();
  const path = 'accountDeletionRequests/alice';
  await environment.withSecurityRulesDisabled(async admin => {
    await setDoc(doc(admin.firestore(), path), { status: 'PENDING' });
  });
  await assertFails(getDoc(doc(db('alice'), 'households/house-one')));
  await assertFails(getDoc(doc(db('alice'), path)));
  await assertFails(deleteDoc(doc(db('alice'), path)));
  await assertFails(setDoc(doc(db('alice'), path), { status: 'ACTIVE' }));
});

test('client cannot forge ownership or transfer owner to another account', async () => {
  await assertFails(setDoc(doc(db('bob'), 'households/house-one'), home('fake', 'alice')));
  await createAliceHouse();
  await assertFails(updateDoc(doc(db('alice'), 'households/house-one'), {
    ownerUid: 'bob', updatedAt: serverTimestamp(),
  }));
  await assertFails(updateDoc(doc(db('alice'), 'households/house-one'), {
    schemaVersion: 2, updatedAt: serverTimestamp(),
  }));
  await assertFails(updateDoc(doc(db('alice'), 'households/house-one'), {
    memberCount: 8, updatedAt: serverTimestamp(),
  }));
  await assertFails(deleteDoc(doc(db('alice'), 'households/house-one')));
});

test('other users cannot read a household or list all households', async () => {
  await createAliceHouse();
  await assertFails(getDoc(doc(db('bob'), 'households/house-one')));
  await assertFails(getDocs(collection(db('alice'), 'households')));
  await assertFails(getDocs(collection(db('bob'), 'households')));
});

test('invited member can read but cannot change ownership or server-owned collections', async () => {
  await createAliceHouse();
  await addServerMember('bob');
  await assertSucceeds(getDoc(doc(db('bob'), 'households/house-one')));
  await assertFails(updateDoc(doc(db('bob'), 'households/house-one'), {
    name: '탈취', updatedAt: serverTimestamp(),
  }));
  await assertFails(setDoc(doc(db('bob'), 'households/house-one/chores/task-one'), { name: 'test' }));
  await assertFails(setDoc(doc(db('alice'), 'households/house-one/occurrences/occ-one'), { completed: true }));
  await assertFails(setDoc(doc(db('bob'), 'households/house-one/members/mallory'), { role: 'owner' }));
});

test('active board reads older open candidates but no older completions or distant future', async () => {
  await createAliceHouse();
  await addServerMember('bob');
  const path = 'households/house-one/occurrences';
  const today = 21000;
  const first = today - 62;
  const last = today + 62;
  const row = (scheduledEpochDay, extra = {}) => ({
    scheduledEpochDay, completed: false, definitionId: 'chore', assignedUid: 'bob', revision: 1, ...extra,
  });
  await environment.withSecurityRulesDisabled(async admin => {
    const store = admin.firestore();
    const records = {
      legacy: row(first - 365), // no skippedAt, scheduleCancelledAt, or workloadPoints
      old: row(first - 1, { skippedAt: null }),
      done: row(first - 2, { completed: true, completedByUid: 'bob' }),
      skipped: row(first - 3, { skippedAt: new Date() }),
      cancelled: row(first - 4, { scheduleCancelledAt: new Date() }),
      lower: row(first), recent: row(first + 1, { completed: true, completedByUid: 'bob' }),
      upper: row(last), future: row(last + 1),
    };
    for (const [id, data] of Object.entries(records)) await setDoc(doc(store, path, id), data);
  });
  const range = and(where('scheduledEpochDay', '>=', first), where('scheduledEpochDay', '<=', last));
  const active = or(range, and(where('scheduledEpochDay', '<', first), where('completed', '==', false)));
  const board = uid => query(collection(db(uid), path), active);
  const bob = board('bob');
  const ids = async q => (await assertSucceeds(getDocs(q))).docs.map(d => d.id).sort();
  // Optional timestamp fields are decoded on Android, not queried as null.
  assert.deepEqual(await ids(bob), ['cancelled', 'legacy', 'lower', 'old', 'recent', 'skipped', 'upper']);
  assert.deepEqual(await ids(query(collection(db('bob'), path), range)), ['lower', 'recent', 'upper']);
  await assertFails(getDocs(board('mallory')));
  await environment.withSecurityRulesDisabled(async admin => {
    await updateDoc(doc(admin.firestore(), path, 'old'), { completed: true, completedByUid: 'bob', revision: 2 });
  });
  assert.equal((await ids(bob)).includes('old'), false);
  await environment.withSecurityRulesDisabled(async admin => {
    await updateDoc(doc(admin.firestore(), path, 'old'), { completed: false, completedByUid: null, revision: 3 });
  });
  assert.equal((await ids(bob)).includes('old'), true);
  await environment.withSecurityRulesDisabled(async admin => {
    await deleteDoc(doc(admin.firestore(), 'households/house-one/members/bob'));
  });
  await assertFails(getDocs(bob));
});

test('removed membership revokes reads, and cross-household member access is denied', async () => {
  await createAliceHouse();
  await addServerMember('bob');
  await environment.withSecurityRulesDisabled(async (admin) => {
    const store = admin.firestore();
    await setDoc(doc(store, 'households/other-house'), {
      name: 'other', ownerUid: 'charlie', schemaVersion: 1, memberCount: 1,
      createdAt: new Date(), updatedAt: new Date(),
    });
    await deleteDoc(doc(store, 'households/house-one/members/bob'));
  });
  await assertFails(getDoc(doc(db('bob'), 'households/house-one')));
  await assertFails(getDoc(doc(db('bob'), 'households/other-house')));
});

test('clients cannot write member indexes, local backups, tasks or unknown paths', async () => {
  await createAliceHouse();
  await assertFails(setDoc(doc(db('alice'), 'households/house-one/members/bob'), { uid: 'bob' }));
  await assertFails(setDoc(doc(db('alice'), 'users/alice/households/house-one'), { role: 'owner' }));
  await assertFails(setDoc(doc(db('alice'), 'users/bob'), { name: 'stolen' }));
  await assertFails(setDoc(doc(db('alice'), 'backups/private'), { contents: 'local-only' }));
});
