package dev.dimension.flare.data.repository

import androidx.compose.runtime.Stable
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.connect
import dev.dimension.flare.data.database.cache.model.DbSearchProfileHistory
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.DbAccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.withProxy
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.core.annotation.Single
import kotlin.time.Clock

@Stable
@Single
internal class SearchProfileHistoryRepository internal constructor(
    private val cacheDatabase: CacheDatabase,
    private val coroutineScope: CoroutineScope,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    fun observeRecentProfiles(
        accountType: AccountType,
        limit: Int = MAX_RECENT_PROFILES,
    ): Flow<ImmutableList<UiProfile>> {
        val dbAccountType = accountType.toDbAccountType()
        val proxyRef = ProxyRef.forAccountType(accountType)
        return cacheDatabase
            .searchProfileHistoryDao()
            .observeByAccountType(dbAccountType, limit.coerceAtLeast(0))
            .map { entries ->
                entries.map { it.profile.withProxy(proxyRef) }.toImmutableList()
            }.distinctUntilChanged()
    }

    fun recordSearchedProfile(
        accountType: AccountType,
        profile: UiProfile,
    ) = coroutineScope.launch {
        val dbAccountType = accountType.toDbAccountType()
        val entry =
            DbSearchProfileHistory(
                accountType = dbAccountType,
                userKey = profile.key,
                profile = profile.withProxy(ProxyRef.Unbound),
                searchedAt = clock(),
            )
        cacheDatabase.connect {
            val dao = cacheDatabase.searchProfileHistoryDao()
            dao.upsert(entry)
            dao.trimToLimit(dbAccountType, MAX_RECENT_PROFILES)
        }
    }

    fun deleteSearchedProfile(
        accountType: AccountType,
        userKey: MicroBlogKey,
    ) = coroutineScope.launch {
        val dbAccountType = accountType.toDbAccountType()
        cacheDatabase.connect {
            cacheDatabase.searchProfileHistoryDao().delete(dbAccountType, userKey)
        }
    }

    fun clearSearchedProfiles(accountType: AccountType) =
        coroutineScope.launch {
            val dbAccountType = accountType.toDbAccountType()
            cacheDatabase.connect {
                cacheDatabase.searchProfileHistoryDao().deleteByAccountType(dbAccountType)
            }
        }

    companion object {
        internal const val MAX_RECENT_PROFILES = 20
    }
}

private fun AccountType.toDbAccountType(): DbAccountType =
    when (this) {
        is AccountType.Specific -> this as DbAccountType
        AccountType.Guest -> this as DbAccountType
        is AccountType.GuestHost -> this as DbAccountType
        is AccountType.GuestPlugin -> this as DbAccountType
    }
