package dev.dimension.flare.data.datasource.microblog.handler

import dev.dimension.flare.common.Cacheable
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.model.DbProfileTabs
import dev.dimension.flare.data.database.observeReaderFirst
import dev.dimension.flare.data.datasource.microblog.CachedProfileTab
import dev.dimension.flare.data.datasource.microblog.ProfileCapability
import dev.dimension.flare.data.datasource.microblog.ProfileTab
import dev.dimension.flare.data.datasource.microblog.datasource.restoreProfileTabs
import dev.dimension.flare.data.repository.AccountRepository
import dev.dimension.flare.di.koinInject
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.DbAccountType
import dev.dimension.flare.model.MicroBlogKey
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.json.Json
import kotlin.native.HiddenFromObjC

@HiddenFromObjC
public class ProfileTabsHandler(
    private val accountType: AccountType,
    private val profile: ProfileCapability,
) {
    private val database: CacheDatabase by koinInject()
    private val accounts: AccountRepository by koinInject()

    public fun profileTabs(userKey: MicroBlogKey): Cacheable<ImmutableList<ProfileTab>> {
        val dbAccountType = accountType as DbAccountType
        val dynamicProfileTabs = profile.dynamicProfileTabs
        val fetchedTabs = MutableStateFlow<ImmutableList<ProfileTab>?>(null)
        return Cacheable(
            fetchSource = {
                accounts.refreshAccountCache(
                    accountType,
                    fetch = {
                        val tabs = profile.profileTabs(userKey)
                        tabs to profileTabsJson.encodeToString(tabs.map { it.toCached() })
                    },
                    save = { (tabs, tabsJson) ->
                        val dao = database.userDao()
                        if (dao.getProfileTabsSync(dbAccountType, userKey)?.tabsJson != tabsJson) {
                            dao.insertProfileTabs(DbProfileTabs(dbAccountType, userKey, tabsJson))
                        }
                        fetchedTabs.value = tabs
                    },
                )
            },
            cacheSource = {
                val dbFlow =
                    database
                        .observeReaderFirst("DbProfileTabs") {
                            database.userDao().getProfileTabsSync(
                                accountType = dbAccountType,
                                userKey = userKey,
                            )
                        }.map { entry ->
                            if (dynamicProfileTabs == null) {
                                null
                            } else {
                                entry?.tabsJson?.let { raw ->
                                    runCatching {
                                        profileTabsJson.decodeFromString<List<CachedProfileTab>>(raw)
                                    }.getOrNull()?.let { cached ->
                                        dynamicProfileTabs.restoreProfileTabs(userKey, cached)
                                    }
                                }
                            }
                        }.onStart { emit(null) }
                combine(dbFlow, fetchedTabs) { cached, fetched ->
                    fetched ?: cached
                }.filterNotNull()
                    .distinctUntilChangedBy { tabs -> tabs.map { it.toCached() } }
            },
        )
    }

    private companion object {
        val profileTabsJson: Json =
            Json {
                ignoreUnknownKeys = true
            }
    }
}
