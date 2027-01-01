package dev.dimension.flare.data.database.cache.mapper

import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.connect
import dev.dimension.flare.data.database.cache.model.DbUser
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.withProxy

internal fun UiProfile.toDbUser(host: String = this.host ?: key.host) =
    DbUser(
        userKey = key,
        name = name.raw,
        canonicalHandle = handle.canonical,
        host = host,
        content = withProxy(ProxyRef.Unbound),
    )

internal suspend fun CacheDatabase.upsertUser(user: DbUser) {
    upsertUsers(listOf(user))
}

internal suspend fun CacheDatabase.upsertUsers(users: List<DbUser>) {
    if (users.isEmpty()) {
        return
    }
    val distinctUsers = users.distinctBy { it.userKey }
    val rawByKey = distinctUsers.associateBy { it.userKey }
    val existingVersions =
        distinctUsers
            .map { it.userKey }
            .chunked(USER_QUERY_BATCH_SIZE)
            .flatMap { userDao().getVersionsByKeys(it) }
            .associateBy { it.userKey }
    val newUsers = mutableListOf<DbUser>()
    val potentiallyChangedUsers = mutableListOf<DbUser>()
    distinctUsers.forEach { user ->
        val existing = existingVersions[user.userKey]
        if (existing == null) {
            newUsers += user
        } else if (
            existing.contentFingerprint != user.contentFingerprint ||
            existing.name != user.name ||
            existing.canonicalHandle != user.canonicalHandle ||
            existing.host != user.host
        ) {
            potentiallyChangedUsers += user
        }
    }
    if (newUsers.isEmpty() && potentiallyChangedUsers.isEmpty()) {
        return
    }
    val updatedUsers =
        if (potentiallyChangedUsers.isEmpty()) {
            emptyList()
        } else {
            val existingUsers =
                potentiallyChangedUsers
                    .map { it.userKey }
                    .chunked(USER_QUERY_BATCH_SIZE)
                    .flatMap { userDao().getByKeys(it) }
                    .associateBy { it.userKey }
            potentiallyChangedUsers.mapNotNull { user ->
                val existing = existingUsers[user.userKey] ?: return@mapNotNull null
                val merged = user.mergeWith(existing)
                if (merged == existing) null else merged
            }
        }
    if (newUsers.isEmpty() && updatedUsers.isEmpty()) {
        return
    }
    val newKeySet = newUsers.mapTo(mutableSetOf()) { it.userKey }
    val changedByKey = LinkedHashMap<MicroBlogKey, DbUser>(newUsers.size + updatedUsers.size)
    newUsers.forEach { changedByKey[it.userKey] = it }
    updatedUsers.forEach { changedByKey[it.userKey] = it }
    val orderedChanges = distinctUsers.mapNotNull { changedByKey[it.userKey] }
    // Deduplicate handle collisions within the batch keeping the last entry to preserve REPLACE semantics.
    val dedupedChanges =
        orderedChanges
            .asReversed()
            .distinctBy { it.canonicalHandle to it.host }
            .asReversed()
    val finalToInsert = LinkedHashMap<MicroBlogKey, DbUser>()
    val finalToUpdate = LinkedHashMap<MicroBlogKey, DbUser>()
    dedupedChanges.forEach { user ->
        if (user.userKey in newKeySet) {
            finalToInsert[user.userKey] = user
        } else {
            finalToUpdate[user.userKey] = user
        }
    }
    connect {
        val dao = userDao()
        val reconciledChanges =
            if (dedupedChanges.isEmpty()) {
                emptyList()
            } else {
                val latestVersions =
                    dedupedChanges
                        .map { it.userKey }
                        .chunked(USER_QUERY_BATCH_SIZE)
                        .flatMap { dao.getVersionsByKeys(it) }
                        .associateBy { it.userKey }
                val needsMergeKeys =
                    dedupedChanges
                        .filter { user ->
                            val latest = latestVersions[user.userKey] ?: return@filter false
                            val isNew = user.userKey in newKeySet
                            val changedSinceRead =
                                existingVersions[user.userKey]?.let { prior ->
                                    prior.contentFingerprint != latest.contentFingerprint ||
                                        prior.name != latest.name ||
                                        prior.canonicalHandle != latest.canonicalHandle ||
                                        prior.host != latest.host
                                } ?: false
                            isNew || changedSinceRead
                        }.map { it.userKey }
                val latestRows =
                    if (needsMergeKeys.isEmpty()) {
                        emptyMap()
                    } else {
                        needsMergeKeys
                            .chunked(USER_QUERY_BATCH_SIZE)
                            .flatMap { dao.getByKeys(it) }
                            .associateBy { it.userKey }
                    }
                val mergedChanges =
                    dedupedChanges.mapNotNull { user ->
                        val latestVersion = latestVersions[user.userKey]
                        if (latestVersion == null) {
                            user
                        } else if (
                            latestVersion.contentFingerprint == user.contentFingerprint &&
                            latestVersion.name == user.name &&
                            latestVersion.canonicalHandle == user.canonicalHandle &&
                            latestVersion.host == user.host
                        ) {
                            null
                        } else {
                            val latestRow = latestRows[user.userKey]
                            if (latestRow == null) {
                                user
                            } else {
                                val merged = (rawByKey[user.userKey] ?: user).mergeWith(latestRow)
                                if (merged == latestRow) null else merged
                            }
                        }
                    }
                val finalChanges =
                    mergedChanges
                        .asReversed()
                        .distinctBy { it.canonicalHandle to it.host }
                        .asReversed()
                finalToInsert.clear()
                finalToUpdate.clear()
                finalChanges.forEach { user ->
                    if (user.userKey in latestVersions) {
                        finalToUpdate[user.userKey] = user
                    } else {
                        finalToInsert[user.userKey] = user
                    }
                }
                finalChanges
            }
        reconciledChanges.forEach { user ->
            val conflictKey =
                dao.getKeyByCanonicalHandleAndHost(
                    canonicalHandle = user.canonicalHandle,
                    host = user.host,
                )
            if (conflictKey != null && conflictKey != user.userKey) {
                dao.deleteByCanonicalHandleAndHostExcludingKey(
                    canonicalHandle = user.canonicalHandle,
                    host = user.host,
                    excludingUserKey = user.userKey,
                )
                finalToUpdate.remove(conflictKey)?.let { displaced ->
                    finalToInsert[conflictKey] = displaced
                }
            }
        }
        if (finalToInsert.isNotEmpty()) {
            dao.insertNew(finalToInsert.values.toList())
        }
        if (finalToUpdate.isNotEmpty()) {
            dao.updateExisting(finalToUpdate.values.toList())
        }
    }
}

private const val USER_QUERY_BATCH_SIZE = 500

private fun DbUser.mergeWith(existing: DbUser): DbUser =
    DbUser(
        userKey = userKey,
        name = name.ifBlank { existing.name },
        canonicalHandle = canonicalHandle.ifBlank { existing.canonicalHandle },
        host = host.ifBlank { existing.host },
        content = content.mergeWith(existing.content),
    )
