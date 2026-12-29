// The HomeCrew project publishes only this allowlist. Admin jobs and migration never enter it.
const operations = new Set([
  'createSharedHousehold', 'renameSharedHousehold', 'createHouseholdInvite', 'previewHouseholdInvite',
  'requestHouseholdJoin', 'listHouseholdInvites', 'resolveHouseholdInvite', 'getHouseholdRoster',
  'updateHouseholdMemberName', 'changeHouseholdMembership', 'getAccountDeletionPreflight',
  'getAccountDeletionStatus', 'requestAccountDeletion', 'createRemoteChore', 'updateRemoteChore',
  'recordChoreCompletion', 'recordChoreSkip', 'previewRemoteFutureSchedule', 'applyRemoteFutureSchedule',
]);

export function allowedOperation(request, env) {
  if (env.GCLOUD_PROJECT !== 'homecrew-1b14b' ||
      (env.GOOGLE_CLOUD_PROJECT && env.GOOGLE_CLOUD_PROJECT !== env.GCLOUD_PROJECT) ||
      env.HOMECREW_SHARING_ENABLED !== 'true' || !env.HOMECREW_ANDROID_APP_ID ||
      request.app?.appId !== env.HOMECREW_ANDROID_APP_ID ||
      !request.auth?.uid || request.auth.token?.firebase?.sign_in_provider !== 'google.com') return null;
  const { operation, payload } = request.data ?? {};
  if (!operations.has(operation) || !payload || typeof payload !== 'object' || Array.isArray(payload)) return null;
  return operation;
}
