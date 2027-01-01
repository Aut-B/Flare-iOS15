package dev.dimension.flare.data.datasource.microblog.handler

import dev.dimension.flare.common.Cacheable
import dev.dimension.flare.common.Locale
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.mapper.toDbUser
import dev.dimension.flare.data.database.cache.mapper.upsertUser
import dev.dimension.flare.data.database.cache.model.DbTranslation
import dev.dimension.flare.data.database.cache.model.DbUser
import dev.dimension.flare.data.database.cache.model.TranslationEntityType
import dev.dimension.flare.data.database.cache.model.applyTranslation
import dev.dimension.flare.data.database.cache.model.translationEntityKey
import dev.dimension.flare.data.database.observeReaderFirst
import dev.dimension.flare.data.datasource.microblog.loader.UserLoader
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.translation.PreTranslationService
import dev.dimension.flare.data.translation.TranslationSettingsSupport
import dev.dimension.flare.di.koinInject
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiHandle
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.withProxy
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapNotNull
import kotlin.native.HiddenFromObjC

@HiddenFromObjC
public class UserHandler(
    private val host: String,
    private val loader: UserLoader,
    private val proxy: ProxyRef = ProxyRef.Global,
) {
    private val database: CacheDatabase by koinInject()
    private val appDataStore: AppDataStore by koinInject()
    private val preTranslationService: PreTranslationService by koinInject()

    private val translationDisplayFlow by lazy {
        TranslationSettingsSupport.displayOptionsFlow(appDataStore)
    }

    public suspend fun updateUser(user: UiProfile) {
        database.upsertUser(user.toDbUser())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    public fun userByHandleAndHost(uiHandle: UiHandle): Cacheable<UiProfile> {
        val resolvedKey = MutableStateFlow<MicroBlogKey?>(null)
        return Cacheable(
            fetchSource = {
                val user = loader.userByHandleAndHost(uiHandle)
                val dbUser = user.toDbUser()
                database.upsertUser(
                    dbUser,
                )
                resolvedKey.value = user.key
                preTranslationService.enqueueProfile(dbUser)
            },
            cacheSource = {
                translatedUserFlow(
                    resolvedKey
                        .flatMapLatest { key ->
                            if (key != null) {
                                observeUserByKey(key)
                            } else {
                                observeUserByCanonicalHandleAndHost(
                                    canonicalHandle = uiHandle.canonical,
                                    host = uiHandle.normalizedHost,
                                )
                            }
                        }.distinctUntilChanged(),
                )
            },
        )
    }

    public fun userById(id: String): Cacheable<dev.dimension.flare.ui.model.UiProfile> =
        Cacheable(
            fetchSource = {
                val user = loader.userById(id)
                val dbUser = user.toDbUser()
                database.upsertUser(
                    dbUser,
                )
                preTranslationService.enqueueProfile(dbUser)
            },
            cacheSource = {
                translatedUserFlow(
                    observeUserByKey(
                        MicroBlogKey(
                            id = id,
                            host = host,
                        ),
                    ),
                )
            },
        )

    private fun observeUserByKey(userKey: MicroBlogKey): Flow<DbUser?> =
        database.observeReaderFirst("DbUser") {
            database.userDao().getByKey(userKey)
        }

    private fun observeUserByCanonicalHandleAndHost(
        canonicalHandle: String,
        host: String,
    ): Flow<DbUser?> =
        database.observeReaderFirst("DbUser") {
            database.userDao().getByCanonicalHandleAndHost(canonicalHandle, host)
        }

    private fun observeProfileTranslation(
        entityKey: String,
        targetLanguage: String,
    ): Flow<DbTranslation?> =
        database.observeReaderFirst("DbTranslation") {
            database.translationDao().get(
                entityType = TranslationEntityType.Profile,
                entityKey = entityKey,
                targetLanguage = targetLanguage,
            )
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun translatedUserFlow(userFlow: Flow<DbUser?>) =
        combine(userFlow, translationDisplayFlow) { user, translationDisplayOptions ->
            user to translationDisplayOptions
        }.flatMapLatest { (user, translationDisplayOptions) ->
            if (user == null || !translationDisplayOptions.translationEnabled) {
                flowOf(user?.content)
            } else {
                combine(
                    flowOf(user),
                    observeProfileTranslation(
                        entityKey = user.translationEntityKey(),
                        targetLanguage = Locale.language,
                    ),
                ) { dbUser, translation ->
                    dbUser.content.applyTranslation(
                        options = translationDisplayOptions,
                        translation = translation,
                    )
                }
            }
        }.mapNotNull { it?.withProxy(proxy) }
}
