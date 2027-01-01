package dev.dimension.flare.ui.presenter.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.paging.Pager
import androidx.paging.filter
import androidx.paging.map
import dev.dimension.flare.common.PagingState
import dev.dimension.flare.common.collectAsPagingItems
import dev.dimension.flare.common.toPagingState
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.CacheSearchQuerySupport
import dev.dimension.flare.data.database.cache.TimelineRevisionCallback
import dev.dimension.flare.data.database.cache.model.DbStatusWithReference
import dev.dimension.flare.data.database.cache.model.DbUser
import dev.dimension.flare.data.database.cache.model.TranslationDisplayOptions
import dev.dimension.flare.data.datasource.microblog.offsetPagingConfig
import dev.dimension.flare.data.datasource.microblog.paging.OffsetFromStartPagingSource
import dev.dimension.flare.data.datasource.microblog.paging.ReaderFirstTableDbPageLoader
import dev.dimension.flare.data.datasource.microblog.paging.TimelinePagingMapper
import dev.dimension.flare.data.datasource.microblog.pagingConfig
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.repository.AccountRepository
import dev.dimension.flare.di.koinInject
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.collectAsUiState
import dev.dimension.flare.ui.model.flatMap
import dev.dimension.flare.ui.model.map
import dev.dimension.flare.ui.model.withProxy
import dev.dimension.flare.ui.presenter.PresenterBase
import dev.dimension.flare.ui.presenter.status.LogStatusHistoryPresenter
import dev.dimension.flare.web.shared.WebPresenter
import kotlinx.coroutines.flow.map

@WebPresenter("localCacheSearch")
public class LocalCacheSearchPresenter : PresenterBase<LocalCacheSearchPresenter.State>() {
    private val database: CacheDatabase by koinInject()
    private val accountRepository: AccountRepository by koinInject()

    @androidx.compose.runtime.Immutable
    public interface State {
        public val data: PagingState<UiTimelineV2>
        public val history: PagingState<UiTimelineV2>
        public val userHistory: PagingState<UiProfile>
        public val searchUser: PagingState<UiProfile>

        public fun setQuery(value: String)
    }

    @Composable
    override fun body(): State {
        var query by remember { mutableStateOf("") }
        val allAccounts by accountRepository.allAccounts.collectAsUiState()
        val normalizedQuery = query.trim()
        val paging =
            remember(normalizedQuery) {
                if (normalizedQuery.isBlank()) {
                    UiState.Error(Throwable("Query is empty"))
                } else {
                    Pager(
                        config = offsetPagingConfig,
                    ) {
                        OffsetFromStartPagingSource(
                            LocalCacheStatusSearchDbPageLoader(
                                database = database,
                                query = normalizedQuery,
                            ),
                        )
                    }.flow.let {
                        UiState.Success(it)
                    }
                }
            }
        val history =
            remember(allAccounts) {
                allAccounts.map { accounts ->
                    Pager(
                        config = pagingConfig,
                    ) {
                        database
                            .pagingTimelineDao()
                            .getStatusHistoryPagingSource(pagingKey = LogStatusHistoryPresenter.PAGING_KEY)
                    }.flow.map {
                        it.map {
                            TimelinePagingMapper.toUi(
                                item = it,
                                pagingKey = it.timeline.pagingKey,
                                translationDisplayOptions = localCacheTranslationDisplayOptions,
                            )
                        }
                    }
                }
            }.map {
                it.collectAsPagingItems()
            }.toPagingState()
        val data =
            remember(paging, allAccounts) {
                allAccounts.flatMap { accounts ->
                    paging.map { pagingData ->
                        pagingData.map {
                            it.map {
                                TimelinePagingMapper.toUi(
                                    item = it,
                                    pagingKey = LOCAL_CACHE_SEARCH_PAGING_KEY,
                                    translationDisplayOptions = localCacheTranslationDisplayOptions,
                                )
                            }
                        }
                    }
                }
            }.map {
                it.collectAsPagingItems()
            }.toPagingState()

        val userHistory =
            remember {
                Pager(
                    config = pagingConfig,
                ) {
                    database.userDao().getUserHistory()
                }.flow.map {
                    it
                        .filter {
                            it.data.accountType is AccountType.Specific
                        }.map {
                            it.user.content.withProxy(ProxyRef.forAccountType(it.data.accountType as AccountType))
                        }
                }
            }.collectAsPagingItems().toPagingState()

        val searchUser =
            remember(normalizedQuery) {
                if (normalizedQuery.isBlank()) {
                    UiState.Error(Throwable("Query is empty"))
                } else {
                    UiState.Success(
                        Pager(
                            config = offsetPagingConfig,
                        ) {
                            OffsetFromStartPagingSource(
                                LocalCacheUserSearchDbPageLoader(
                                    database = database,
                                    query = normalizedQuery,
                                ),
                            )
                        }.flow.map {
                            it.map { user ->
                                user.content.withProxy(ProxyRef.Global)
                            }
                        },
                    )
                }
            }.map {
                it.collectAsPagingItems()
            }.toPagingState()

        return object : State {
            override fun setQuery(value: String) {
                query = value
            }

            override val data: PagingState<UiTimelineV2> = data
            override val history: PagingState<UiTimelineV2> = history
            override val userHistory: PagingState<UiProfile> = userHistory
            override val searchUser: PagingState<UiProfile> = searchUser
        }
    }
}

private val localCacheTranslationDisplayOptions =
    TranslationDisplayOptions(
        translationEnabled = false,
        autoDisplayEnabled = false,
        providerCacheKey = "",
    )

private const val LOCAL_CACHE_SEARCH_PAGING_KEY = "local_cache_search"

internal class LocalCacheStatusSearchDbPageLoader(
    database: CacheDatabase,
    query: String,
) : ReaderFirstTableDbPageLoader<DbStatusWithReference>(
        database = database,
        tableNames = arrayOf("DbStatusSearch", "DbStatus", "status_reference", "DbTranslation"),
    ) {
    private val normalizedQuery = query.trim()
    private val likePattern = CacheSearchQuerySupport.toLikePattern(normalizedQuery)

    override suspend fun loadPage(
        offset: Int,
        limit: Int,
    ): List<DbStatusWithReference> {
        if (normalizedQuery.isBlank()) {
            return emptyList()
        }
        val dao = database.pagingTimelineDao()
        return if (TimelineRevisionCallback.isFts5Available() &&
            CacheSearchQuerySupport.supportsFts5TrigramQuery(normalizedQuery)
        ) {
            dao.searchCachedStatusesFtsPage(
                ftsPhrase = CacheSearchQuerySupport.toFts5Phrase(normalizedQuery),
                likePattern = likePattern,
                offset = offset,
                limit = limit,
            )
        } else {
            dao.searchCachedStatusesLikePage(
                likePattern = likePattern,
                offset = offset,
                limit = limit,
            )
        }
    }
}

internal class LocalCacheUserSearchDbPageLoader(
    database: CacheDatabase,
    query: String,
) : ReaderFirstTableDbPageLoader<DbUser>(
        database = database,
        tableNames = arrayOf("DbUser"),
    ) {
    private val normalizedQuery = query.trim()
    private val likePattern = CacheSearchQuerySupport.toLikePattern(normalizedQuery)

    override suspend fun loadPage(
        offset: Int,
        limit: Int,
    ): List<DbUser> {
        if (normalizedQuery.isBlank()) {
            return emptyList()
        }
        val dao = database.userDao()
        return if (TimelineRevisionCallback.isFts5Available() &&
            CacheSearchQuerySupport.supportsFts5TrigramQuery(normalizedQuery)
        ) {
            dao.searchUserFtsPage(
                ftsPhrase = CacheSearchQuerySupport.toFts5Phrase(normalizedQuery),
                likePattern = likePattern,
                offset = offset,
                limit = limit,
            )
        } else {
            dao.searchUserLikePage(
                likePattern = likePattern,
                offset = offset,
                limit = limit,
            )
        }
    }
}
