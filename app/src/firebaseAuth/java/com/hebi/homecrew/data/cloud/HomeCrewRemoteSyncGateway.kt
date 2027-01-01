package com.hebi.homecrew.data.cloud

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.Filter
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Source
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.tasks.await

/**
 * Explicit Cloud-only gateway. It must not overwrite Room or auto-migrate data.
 * The user must confirm a separate member mapping and migration plan first.
 */
internal class HomeCrewRemoteSyncGateway(
    private val auth: FirebaseAuth,
    private val firestore: FirebaseFirestore,
    private val functions: FirebaseFunctions,
    private val boundUid: String? = null
) : RemoteHouseholdChoreGateway {
    override fun observe(householdId: String): Flow<RemoteSnapshot> =
        observeAuthorized(householdId, null)

    override fun observeWindow(householdId: String, window: RemoteOccurrenceWindow): Flow<RemoteSnapshot> =
        observeAuthorized(householdId, window)

    private fun observeAuthorized(
        householdId: String, window: RemoteOccurrenceWindow?
    ): Flow<RemoteSnapshot> = flow {
        val expectedUid = requireUid()
        requireValidCloudId(householdId)

        // Firestore uses a shared on-device cache. A different signed-in account
        // must not receive cached entries from the previous account before the
        // server has verified its membership in this specific household.
        val authorizedHousehold = firestore.collection("households")
            .document(householdId).get(Source.SERVER).await()
        check(authorizedHousehold.exists() && auth.currentUser?.uid == expectedUid) {
            "Current Firebase account is not authorized to read this household"
        }

        val homeFlow = observeHousehold(householdId, expectedUid)
        val choreFlow = observeCollection(householdId, "chores", expectedUid)
        val occurrenceFlow = observeCollection(householdId, "occurrences", expectedUid, window)
        val memberFlow = observeCollection(householdId, "members", expectedUid)
        val profileFlow = observeCollection(householdId, "memberProfiles", expectedUid)
        emitAll(combine(homeFlow, choreFlow, occurrenceFlow, memberFlow, profileFlow) { home, chores, occurrences, members, profiles ->
            check(auth.currentUser?.uid == expectedUid) {
                "Firebase account changed while observing shared data"
            }
            val stale = home.metadata.isFromCache || home.metadata.hasPendingWrites() ||
                listOf(chores, occurrences, members, profiles).any {
                    it.metadata.isFromCache || it.metadata.hasPendingWrites()
                }
            // Never pass a shared-cache payload to UI or an empty-target check.
            if (stale) return@combine RemoteSnapshot(emptyList(), emptyList(), mayBeStale = true)
            val currentMembers = decodeMembers(home, members, profiles)
            check(currentMembers.any { it.uid == expectedUid }) { "Household membership changed" }
            val legacyPoints = chores.documents.associate { it.id to it.getLong("legacyWorkloadPoints")?.toInt() }
            RemoteSnapshot(
                chores = chores.documents.map(::decodeChore),
                occurrences = occurrences.documents.mapNotNull { doc ->
                    val row = decodeOccurrence(doc, legacyPoints)
                    row.takeIf { window == null || window.includes(it) }
                },
                mayBeStale = false,
                members = currentMembers,
                householdName = home.getString("name")
            )
        })
    }

    override suspend fun createChore(
        householdId: String,
        choreId: String,
        name: String,
        category: String,
        description: String,
        points: Int,
        assigneeUid: String
    ): Long {
        requireUid()
        requireValidCloudId(householdId)
        requireValidCloudId(choreId)
        val chore = mapOf(
            "id" to choreId, "name" to name.trim(), "category" to category.trim(),
            "description" to description.trim(), "points" to points, "assigneeUid" to assigneeUid
        )
        val response = call("createRemoteChore", mapOf(
            "householdId" to householdId, "chore" to chore
        ))
        return (response["revision"] as? Number)?.toLong() ?: error("Missing cloud revision")
    }

    override suspend fun createScheduledChore(
        householdId: String, choreId: String, name: String, category: String,
        description: String, points: Int, scheduledTime: String, schedule: RemoteSchedule
    ): Long {
        requireUid()
        requireValidCloudId(householdId)
        require(scheduledTime.isNotBlank())
        val chore = RemoteChore(
            choreId, name, category, points, schedule.memberUids.first(), 1L,
            schedule, scheduledTime, description
        )
        val result = call("createRemoteChore", mapOf(
            "householdId" to householdId, "chore" to chore.writableFields(), "schedule" to schedule.payload()
        ))
        check(result["choreId"] == choreId && (result["created"] as Number).toInt() in 0..63)
        return (result["revision"] as Number).toLong().also { check(it > 0) }
    }

    override suspend fun configureSchedule(
        householdId: String, choreId: String, expectedRevision: Long, schedule: RemoteSchedule
    ): Long = changeSchedule(householdId, choreId, expectedRevision, schedule)

    override suspend fun changeSchedule(
        householdId: String,
        choreId: String,
        expectedRevision: Long,
        schedule: RemoteSchedule?
    ): Long {
        requireUid()
        requireValidCloudId(householdId)
        requireValidCloudId(choreId)
        require(expectedRevision > 0)
        val payload = mutableMapOf<String, Any>(
            "householdId" to householdId, "choreId" to choreId, "expectedRevision" to expectedRevision
        )
        if (schedule == null) payload["end"] = true else payload["schedule"] = schedule.payload()
        val result = call("configureRemoteSchedule", payload)
        check(result["choreId"] == choreId)
        return (result["revision"] as? Number)?.toLong() ?: error("Missing schedule revision")
    }

    override suspend fun generateSchedule(
        householdId: String,
        choreId: String,
        expectedRevision: Long,
        fromEpochDay: Long,
        toEpochDay: Long
    ): RemoteGenerationResult {
        requireUid()
        requireValidCloudId(householdId)
        requireValidCloudId(choreId)
        require(expectedRevision > 0 && toEpochDay >= fromEpochDay && toEpochDay - fromEpochDay <= 62)
        val result = call("generateRemoteSchedule", mapOf(
            "householdId" to householdId, "choreId" to choreId,
            "expectedRevision" to expectedRevision, "fromEpochDay" to fromEpochDay,
            "toEpochDay" to toEpochDay
        ))
        val created = (result["created"] as? Number)?.toInt() ?: error("Missing created count")
        val existing = (result["existing"] as? Number)?.toInt() ?: error("Missing existing count")
        check(created in 0..63 && existing in 0..63 && created + existing <= 63)
        return RemoteGenerationResult(created, existing)
    }

    override suspend fun previewChoreEdit(
        householdId: String, chore: RemoteChore
    ): RemoteFutureSchedulePreview = futureScheduleResult(
        "previewRemoteFutureSchedule", householdId, chore.id, chore.revision, null, chore
    )

    override suspend fun updateChore(
        householdId: String, chore: RemoteChore, previewDigest: String, applyFuture: Boolean
    ): Long {
        requireUid()
        requireValidCloudId(householdId)
        require(chore.revision in 1 until Long.MAX_VALUE)
        require(previewDigest.matches(Regex("[a-f0-9]{64}")))
        val response = call("applyRemoteFutureSchedule", mapOf(
            "householdId" to householdId, "choreId" to chore.id, "expectedRevision" to chore.revision,
            "edit" to chore.editPayload(), "previewDigest" to previewDigest, "applyFuture" to applyFuture
        ))
        check(response["previewDigest"] == previewDigest)
        return (response["revision"] as Number).toLong().also { check(it == chore.revision + 1) }
    }

    override suspend fun previewFutureSchedule(
        householdId: String, choreId: String, expectedRevision: Long
    ): RemoteFutureSchedulePreview = futureScheduleResult(
        "previewRemoteFutureSchedule", householdId, choreId, expectedRevision, null
    )

    override suspend fun applyFutureSchedule(
        householdId: String, choreId: String, expectedRevision: Long, previewDigest: String
    ): RemoteFutureSchedulePreview = futureScheduleResult(
        "applyRemoteFutureSchedule", householdId, choreId, expectedRevision, previewDigest
    )

    private suspend fun futureScheduleResult(
        function: String, householdId: String, choreId: String, revision: Long, digest: String?,
        edit: RemoteChore? = null
    ): RemoteFutureSchedulePreview {
        requireUid()
        requireValidCloudId(householdId)
        requireValidCloudId(choreId)
        require(revision > 0)
        require(digest == null || digest.matches(Regex("[a-f0-9]{64}")))
        val payload = mutableMapOf<String, Any>(
            "householdId" to householdId, "choreId" to choreId, "expectedRevision" to revision
        )
        if (digest != null) payload["previewDigest"] = digest
        if (edit != null) payload["edit"] = edit.editPayload()
        val result = call(function, payload)
        fun count(key: String) = (result[key] as Number).toInt()
        return RemoteFutureSchedulePreview(
            result["previewDigest"] as String,
            count("cancelled"), count("reassigned"), count("restored"),
            count("protectedCount"), count("balancedDeferred"),
            (result["changes"] as List<*>).map { value ->
                val change = value as Map<*, *>
                RemoteFutureScheduleChange((change["date"] as Number).toLong(), change["type"] as String)
            },
            created = (result["created"] as? Number)?.toInt() ?: 0,
            reweighted = (result["reweighted"] as? Number)?.toInt() ?: 0
        )
    }

    suspend fun updateChore(
        householdId: String,
        choreId: String,
        name: String,
        category: String,
        description: String,
        points: Int,
        assigneeUid: String,
        expectedRevision: Long
    ): Long {
        requireUid()
        requireValidCloudId(householdId)
        requireValidCloudId(choreId)
        require(expectedRevision > 0)
        val payload = mapOf(
            "id" to choreId, "name" to name.trim(), "category" to category.trim(),
            "description" to description.trim(), "points" to points, "assigneeUid" to assigneeUid
        )
        val response = call("updateRemoteChore", mapOf(
            "householdId" to householdId, "chore" to payload,
            "expectedRevision" to expectedRevision
        ))
        return (response["revision"] as? Number)?.toLong()
            ?: error("Missing cloud revision")
    }

    suspend fun ensureOccurrence(
        householdId: String,
        choreId: String,
        scheduledEpochDay: Long
    ): Pair<String, Long> {
        requireUid()
        requireValidCloudId(householdId)
        requireValidCloudId(choreId)
        val response = call("ensureRemoteOccurrence", mapOf(
            "householdId" to householdId,
            "choreId" to choreId,
            "scheduledEpochDay" to scheduledEpochDay
        ))
        val id = response["occurrenceId"] as? String ?: error("Missing occurrence ID")
        requireValidCloudId(id)
        val revision = (response["revision"] as? Number)?.toLong()
            ?: error("Missing occurrence revision")
        return id to revision
    }

    override suspend fun importLocalManifest(manifest: LocalMigrationManifest): RemoteMigrationReceipt {
        check(requireUid() == manifest.ownerUid)
        requireValidCloudId(manifest.householdId)
        require(atomicMigrationFits(manifest))
        val result = call("importLocalHouseholdManifest", mapOf(
            "householdId" to manifest.householdId,
            "digest" to manifest.digest,
            "manifest" to manifest.payload()
        ))
        return decodeMigrationReceipt(result, manifest.digest)
    }

    override suspend fun migrationReceipt(householdId: String, digest: String): RemoteMigrationReceipt? {
        requireUid()
        requireValidCloudId(householdId)
        require(digest.matches(Regex("[a-f0-9]{64}")))
        val result = call("getLocalHouseholdMigrationReceipt", mapOf("householdId" to householdId, "digest" to digest))
        return when (result["found"]) {
            false -> null
            true -> decodeMigrationReceipt(result, digest)
            else -> error("Missing migration receipt status")
        }
    }

    override suspend fun migrationStage(householdId: String): RemoteMigrationStage? {
        requireValidCloudId(householdId)
        val result = call("getLocalMigrationStage", mapOf("householdId" to householdId))
        return if (result["found"] == false) null else decodeStage(result)
    }

    override suspend fun beginMigrationStage(upload: StagedMigrationUpload): RemoteMigrationStage {
        val manifest = upload.manifest
        check(requireUid() == manifest.ownerUid)
        requireValidCloudId(manifest.householdId)
        return decodeStage(call("beginLocalMigrationStage", mapOf(
            "householdId" to manifest.householdId, "header" to upload.header()
        )))
    }

    override suspend fun appendMigrationChunk(householdId: String, sessionId: String, chunk: MigrationUploadChunk): RemoteMigrationStage =
        decodeStage(call("appendLocalMigrationStageChunk", stageScope(householdId, sessionId) + mapOf(
            "chunk" to chunk.payload(), "chunkDigest" to chunk.digest
        )))

    override suspend fun sealMigrationStage(householdId: String, sessionId: String): RemoteMigrationStage =
        decodeStage(call("sealLocalMigrationStage", stageScope(householdId, sessionId), timeoutSeconds = 185L))

    override suspend fun publishMigrationChunk(householdId: String, stage: RemoteMigrationStage) {
        require(stage.state == "SEALED" || stage.state == "PUBLISHING")
        val result = call("publishLocalMigrationStageChunk", stageScope(householdId, stage.sessionId) +
            mapOf("index" to stage.publishIndex, "digest" to stage.digest))
        if (result["published"] == true) decodeMigrationReceipt(result, stage.digest)
        else {
            val progress = decodeStage(result)
            check(progress.sessionId == stage.sessionId && progress.digest == stage.digest &&
                progress.publishIndex > stage.publishIndex)
        }
    }

    override suspend fun rollbackMigrationPublication(householdId: String, sessionId: String) {
        decodeStage(call("rollbackLocalMigrationPublication", stageScope(householdId, sessionId)))
    }

    override suspend fun cancelMigrationStage(householdId: String, sessionId: String) {
        val result = call("cancelLocalMigrationStage", stageScope(householdId, sessionId))
        check(result["removed"] is Boolean && result["remaining"] is Boolean)
    }

    override suspend fun cleanupMigrationStage(householdId: String, sessionId: String) {
        val result = call("cleanupPublishedMigrationStage", stageScope(householdId, sessionId))
        check(result["removed"] is Boolean && result["remaining"] is Boolean)
    }

    private fun stageScope(householdId: String, sessionId: String): Map<String, Any> {
        requireUid()
        requireValidCloudId(householdId)
        require(java.util.UUID.fromString(sessionId).toString() == sessionId)
        return mapOf("householdId" to householdId, "sessionId" to sessionId)
    }

    private fun decodeStage(result: Map<*, *>): RemoteMigrationStage {
        fun count(key: String): Int {
            val n = result[key] as? Number ?: error("Missing stage count")
            return n.toInt().also { check(n.toDouble() == it.toDouble()) }
        }
        check(result["found"] == true)
        return RemoteMigrationStage(
            result["sessionId"] as String, result["digest"] as String, result["state"] as String,
            count("nextIndex"), count("chunkCount"), count("receivedDefinitions"), count("definitionCount"),
            count("receivedOccurrences"), count("occurrenceCount"), count("publishIndex"),
            count("publishedDefinitions"), count("publishedOccurrences")
        )
    }

    private fun decodeMigrationReceipt(result: Map<*, *>, digest: String): RemoteMigrationReceipt {
        check(result["digest"] == digest)
        fun count(key: String): Int {
            val value = result[key] as? Number ?: error("Missing receipt count")
            return value.toInt().also { check(value.toDouble() == it.toDouble()) }
        }
        return RemoteMigrationReceipt(digest, count("definitions"), count("occurrences"),
            count("completed"), count("skipped"))
    }

    override suspend fun recordCompletion(
        householdId: String,
        command: RemoteCompletionCommand
    ): RemoteCompletionResult = confirmTransition(command.expectedRevision) {
        completeOccurrence(
            householdId, command.occurrenceId, command.completed, command.expectedRevision, command.requestId
        )
    }

    override suspend fun recordSkip(
        householdId: String, occurrenceId: String, skipped: Boolean,
        expectedRevision: Long, requestId: String, reason: String?
    ): RemoteCompletionResult = confirmTransition(expectedRevision) {
        requireUid()
        requireValidCloudId(householdId)
        requireValidCloudId(occurrenceId)
        require(expectedRevision in 1 until Long.MAX_VALUE)
        require(requestId.matches(Regex("[a-zA-Z0-9_-]{20,72}")))
        val payload = mutableMapOf<String, Any>(
            "householdId" to householdId, "occurrenceId" to occurrenceId,
            "skipped" to skipped, "expectedRevision" to expectedRevision, "requestId" to requestId
        )
        if (!reason.isNullOrBlank()) {
            require(skipped && reason.length <= 120)
            payload["reason"] = reason.trim()
        }
        val result = call("recordChoreSkip", payload)
        check(result["occurrenceId"] == occurrenceId)
        (result["revision"] as Number).toLong()
    }

    private suspend fun confirmTransition(
        expectedRevision: Long, operation: suspend () -> Long
    ): RemoteCompletionResult {
        return try {
            val revision = operation()
            if (revision == expectedRevision + 1) {
                RemoteCompletionResult.Accepted(revision)
            } else RemoteCompletionResult.Unknown
        } catch (error: CancellationException) {
            throw error
        } catch (_: IllegalArgumentException) {
            RemoteCompletionResult.Rejected
        } catch (error: FirebaseFunctionsException) {
            when (error.code) {
                FirebaseFunctionsException.Code.ABORTED,
                FirebaseFunctionsException.Code.ALREADY_EXISTS -> RemoteCompletionResult.Conflict
                FirebaseFunctionsException.Code.UNAUTHENTICATED,
                FirebaseFunctionsException.Code.PERMISSION_DENIED,
                FirebaseFunctionsException.Code.NOT_FOUND,
                FirebaseFunctionsException.Code.FAILED_PRECONDITION,
                FirebaseFunctionsException.Code.INVALID_ARGUMENT -> RemoteCompletionResult.Rejected
                else -> RemoteCompletionResult.Unknown
            }
        } catch (_: Exception) {
            if (boundUid != null && auth.currentUser?.uid != boundUid) {
                RemoteCompletionResult.Rejected
            } else RemoteCompletionResult.Unknown
        }
    }

    suspend fun completeOccurrence(
        householdId: String,
        occurrenceId: String,
        completed: Boolean,
        expectedRevision: Long,
        stableRequestId: String
    ): Long {
        requireUid()
        requireValidCloudId(householdId)
        requireValidCloudId(occurrenceId)
        require(stableRequestId.length in 20..72)
        val response = call("recordChoreCompletion", mapOf(
            "householdId" to householdId, "occurrenceId" to occurrenceId,
            "completed" to completed, "expectedRevision" to expectedRevision,
            "requestId" to stableRequestId
        ))
        return (response["revision"] as? Number)?.toLong() ?: error("Missing cloud revision")
    }

    fun newRequestId(): String = UUID.randomUUID().toString()

    private fun observeHousehold(
        householdId: String,
        expectedUid: String
    ): Flow<DocumentSnapshot> = callbackFlow {
        val sessionListener = FirebaseAuth.AuthStateListener { current ->
            if (current.currentUser?.uid != expectedUid) {
                close(IllegalStateException("Cloud session changed"))
            }
        }
        auth.addAuthStateListener(sessionListener)
        if (auth.currentUser?.uid != expectedUid) {
            close(IllegalStateException("Cloud session changed before subscription"))
            awaitClose { auth.removeAuthStateListener(sessionListener) }
            return@callbackFlow
        }
        val registration = firestore.collection("households").document(householdId)
            .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
                when {
                    auth.currentUser?.uid != expectedUid ->
                        close(IllegalStateException("Cloud session changed"))
                    error != null -> close(error)
                    snapshot != null && !snapshot.exists() ->
                        close(IllegalStateException("Household no longer available"))
                    snapshot != null -> trySend(snapshot)
                    else -> Unit
                }
            }
        awaitClose {
            registration.remove()
            auth.removeAuthStateListener(sessionListener)
        }
    }

    private fun occurrenceFilter(window: RemoteOccurrenceWindow): Filter {
        val range = Filter.and(
            Filter.greaterThanOrEqualTo("scheduledEpochDay", window.days.first),
            Filter.lessThanOrEqualTo("scheduledEpochDay", window.days.last)
        )
        if (!window.includeOlderUnresolved) return range
        // Legacy rows may omit skippedAt or scheduleCancelledAt. Check them after decoding.
        return Filter.or(range, Filter.and(
            Filter.lessThan("scheduledEpochDay", window.days.first),
            Filter.equalTo("completed", false)
        ))
    }

    private fun observeCollection(
        householdId: String,
        collectionName: String,
        expectedUid: String,
        window: RemoteOccurrenceWindow? = null
    ): Flow<QuerySnapshot> = callbackFlow {
        val sessionListener = FirebaseAuth.AuthStateListener { current ->
            if (current.currentUser?.uid != expectedUid) {
                close(IllegalStateException("Cloud session changed; discard cached household data"))
            }
        }
        auth.addAuthStateListener(sessionListener)
        if (auth.currentUser?.uid != expectedUid) {
            close(IllegalStateException("Cloud session changed before subscription"))
            awaitClose { auth.removeAuthStateListener(sessionListener) }
            return@callbackFlow
        }

        val reference = firestore.collection("households").document(householdId)
            .collection(collectionName)
        val query = if (window == null) reference else reference.where(occurrenceFilter(window))
        val registration = query.addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
            if (auth.currentUser?.uid != expectedUid) {
                close(IllegalStateException("Cloud session changed during subscription"))
            } else if (error != null) {
                close(error)
            } else if (snapshot != null) {
                trySend(snapshot)
            }
        }
        awaitClose {
            registration.remove()
            auth.removeAuthStateListener(sessionListener)
        }
    }

    private suspend fun call(name: String, data: Map<String, Any>, timeoutSeconds: Long = 60L): Map<*, *> {
        val expectedUid = requireUid()
        val result = functions.sharedCall(name, data, timeoutSeconds)
        check(auth.currentUser?.uid == expectedUid) {
            "Firebase account changed during cloud operation"
        }
        return result as? Map<*, *> ?: error("Malformed callable response")
    }

    private fun requireUid(): String {
        val uid = auth.currentUser?.uid?.takeIf(String::isNotBlank) ?: error("Sign in required")
        check(boundUid == null || boundUid == uid) { "Cloud session changed" }
        return uid
    }

    private fun decodeMembers(home: DocumentSnapshot, snapshot: QuerySnapshot, profiles: QuerySnapshot): List<RemoteHouseholdMember> {
        val ownerUid = requireNotNull(home.getString("ownerUid"))
        val names = profiles.documents.associate { doc ->
            check(doc.getString("uid") == doc.id)
            doc.id to requireNotNull(doc.getString("displayName")).also { check(normalizeSharedMemberName(it) == it) }
        }
        return listOf(RemoteHouseholdMember(ownerUid, true, names[ownerUid])) +
            snapshot.documents.filter { it.id != ownerUid }.map {
                check(it.getString("uid") == it.id && it.getString("role") == "member")
                RemoteHouseholdMember(it.id, false, names[it.id])
            }.sortedBy { it.uid }
    }

    private fun decodeSchedule(doc: DocumentSnapshot): RemoteSchedule? {
        val raw = doc.get("schedule") ?: return null
        val map = raw as? Map<*, *> ?: error("Invalid shared schedule")
        return RemoteSchedule(
            startEpochDay = (map["startEpochDay"] as Number).toLong(),
            repeatMode = map["repeatMode"] as String,
            weekdays = (map["weekdays"] as List<*>).map { (it as Number).toInt() },
            intervalDays = (map["intervalDays"] as Number).toInt(),
            assignmentMode = map["assignmentMode"] as String,
            memberUids = (map["memberUids"] as List<*>).map { it as String }
        )
    }

    private fun decodeChore(doc: DocumentSnapshot) = RemoteChore(
        id = doc.id,
        name = requireNotNull(doc.getString("name")),
        category = doc.getString("category").orEmpty(),
        points = requireNotNull(doc.getLong("points")).toInt(),
        assigneeUid = requireNotNull(doc.getString("assigneeUid")),
        revision = requireNotNull(doc.getLong("revision")),
        schedule = if (doc.getBoolean("ended") == true) null else decodeSchedule(doc),
        scheduledTime = doc.getString("scheduledTime").orEmpty(),
        description = doc.getString("description").orEmpty(),
        creatorUid = doc.getString("creatorUid"),
        ended = doc.getBoolean("ended") == true
    )

    private fun decodeOccurrence(doc: DocumentSnapshot, legacyPoints: Map<String, Int?>) = RemoteOccurrence(
        id = doc.id,
        definitionId = requireNotNull(doc.getString("definitionId")),
        scheduledEpochDay = requireNotNull(doc.getLong("scheduledEpochDay")),
        assignedUid = requireNotNull(doc.getString("assignedUid")),
        completed = requireNotNull(doc.getBoolean("completed")),
        completedByUid = doc.getString("completedByUid"),
        revision = requireNotNull(doc.getLong("revision")),
        skipped = doc.getTimestamp("skippedAt") != null,
        workloadPoints = doc.getLong("workloadPoints")?.toInt()
            ?: legacyPoints[requireNotNull(doc.getString("definitionId"))],
        scheduleCancelled = doc.getTimestamp("scheduleCancelledAt") != null,
        completedAtEpochMillis = doc.getTimestamp("completedAt")?.toDate()?.time,
        skipReason = doc.getString("skipReason")
    )
}
