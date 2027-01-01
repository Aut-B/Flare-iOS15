package dev.dimension.flare.data.repository

import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.CacheSearchQuerySupport
import dev.dimension.flare.data.database.cache.TimelineRevisionCallback
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.contentPostOrNull
import dev.dimension.flare.ui.model.withProxy
import org.koin.core.annotation.Single
import kotlin.native.HiddenFromObjC

@HiddenFromObjC
public interface LocalCacheRepository {
    public suspend fun searchPosts(
        query: String,
        limit: Int,
    ): List<UiTimelineV2.Post>

    public suspend fun listViewedPosts(limit: Int): List<UiTimelineV2.Post>

    public suspend fun searchUsers(
        query: String,
        limit: Int,
    ): List<UiProfile>

    public suspend fun listViewedUsers(limit: Int): List<UiProfile>
}

@Single(binds = [LocalCacheRepository::class])
internal class DatabaseLocalCacheRepository(
    private val cacheDatabase: CacheDatabase,
) : LocalCacheRepository {
    override suspend fun searchPosts(
        query: String,
        limit: Int,
    ): List<UiTimelineV2.Post> {
        val normalizedQuery = query.trim()
        if (normalizedQuery.isBlank()) {
            return emptyList()
        }
        val likePattern = CacheSearchQuerySupport.toLikePattern(normalizedQuery)
        val normalizedLimit = limit.normalizedLocalCacheLimit()
        val dao = cacheDatabase.pagingTimelineDao()
        val rows =
            if (TimelineRevisionCallback.isFts5Available() &&
                CacheSearchQuerySupport.supportsFts5TrigramQuery(normalizedQuery)
            ) {
                dao.searchCachedStatusesFts(
                    ftsPhrase = CacheSearchQuerySupport.toFts5Phrase(normalizedQuery),
                    likePattern = likePattern,
                    limit = normalizedLimit,
                )
            } else {
                dao.searchCachedStatusesLike(
                    likePattern = likePattern,
                    limit = normalizedLimit,
                )
            }
        return rows
            .mapNotNull {
                it.status.data.content
                    .contentPostOrNull()
            }.distinctBy { it.platformId to it.statusKey }
    }

    override suspend fun listViewedPosts(limit: Int): List<UiTimelineV2.Post> =
        cacheDatabase
            .pagingTimelineDao()
            .getStatusHistoryPage(
                pagingKey = STATUS_HISTORY_PAGING_KEY,
                limit = limit.normalizedLocalCacheLimit(),
            ).mapNotNull {
                it.status.status.data.content
                    .contentPostOrNull()
            }.distinctBy { it.platformId to it.statusKey }

    override suspend fun searchUsers(
        query: String,
        limit: Int,
    ): List<UiProfile> {
        val normalizedQuery = query.trim()
        if (normalizedQuery.isBlank()) {
            return emptyList()
        }
        val likePattern = CacheSearchQuerySupport.toLikePattern(normalizedQuery)
        val normalizedLimit = limit.normalizedLocalCacheLimit()
        val dao = cacheDatabase.userDao()
        val rows =
            if (TimelineRevisionCallback.isFts5Available() &&
                CacheSearchQuerySupport.supportsFts5TrigramQuery(normalizedQuery)
            ) {
                dao.searchUserFts(
                    ftsPhrase = CacheSearchQuerySupport.toFts5Phrase(normalizedQuery),
                    likePattern = likePattern,
                    limit = normalizedLimit,
                )
            } else {
                dao.searchUserLike(
                    likePattern = likePattern,
                    limit = normalizedLimit,
                )
            }
        return rows
            .map { it.content.withProxy(ProxyRef.Global) }
            .distinctBy { it.platformId to it.key }
    }

    override suspend fun listViewedUsers(limit: Int): List<UiProfile> =
        cacheDatabase
            .userDao()
            .getUserHistory(limit.normalizedLocalCacheLimit())
            .asSequence()
            .filter { it.data.accountType is AccountType.Specific }
            .map { it.user.content.withProxy(ProxyRef.forAccountType(it.data.accountType as AccountType)) }
            .distinctBy { it.platformId to it.key }
            .toList()
}

private fun Int.normalizedLocalCacheLimit(): Int = coerceIn(1, MAX_LOCAL_CACHE_QUERY_LIMIT)

private const val MAX_LOCAL_CACHE_QUERY_LIMIT = 100

internal const val STATUS_HISTORY_PAGING_KEY = "status_history"
