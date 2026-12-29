import test from 'node:test';
import assert from 'node:assert/strict';
import { allowedOperation } from '../shared-api-core.js';

const env = { GCLOUD_PROJECT: 'homecrew-1b14b', HOMECREW_ANDROID_APP_ID: 'homecrew-android', HOMECREW_SHARING_ENABLED: 'true' };
const request = {
  app: { appId: 'homecrew-android' },
  auth: { uid: 'member', token: { firebase: { sign_in_provider: 'google.com' } } },
  data: { operation: 'createSharedHousehold', payload: {} },
};

test('HomeCrew requires the intended deployment, Google identity and exact verified app', () => {
  assert.equal(allowedOperation(request, env), 'createSharedHousehold');
  for (const change of [{ app: null }, { app: { appId: 'other' } }, { auth: null },
    { auth: { uid: 'x', token: { firebase: { sign_in_provider: 'password' } } } }]) {
    assert.equal(allowedOperation({ ...request, ...change }, env), null);
  }
  for (const change of [{ GCLOUD_PROJECT: 'another-project' }, { HOMECREW_SHARING_ENABLED: 'false' },
    { HOMECREW_ANDROID_APP_ID: '' }, { GOOGLE_CLOUD_PROJECT: 'other' }]) {
    assert.equal(allowedOperation(request, { ...env, ...change }), null);
  }
});

test('no forwarding to legacy join, migration, internal or inherited handlers', () => {
  for (const operation of ['acceptHouseholdInvite', 'publishLocalMigrationStageChunk', 'importLocalHouseholdManifest',
    'finishRequestedAccountDeletion', 'refillSharedSchedules', 'sharedSpace', 'toString', 'constructor']) {
    assert.equal(allowedOperation({ ...request, data: { operation, payload: {} } }, env), null);
  }
});
