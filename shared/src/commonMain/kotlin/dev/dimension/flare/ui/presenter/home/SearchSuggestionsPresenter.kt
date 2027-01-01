package dev.dimension.flare.ui.presenter.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import dev.dimension.flare.data.datasource.microblog.SearchCapability
import dev.dimension.flare.data.datasource.microblog.SearchTabKind
import dev.dimension.flare.data.datasource.microblog.capabilities
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.repository.AccountRepository
import dev.dimension.flare.data.repository.SearchHistoryRepository
import dev.dimension.flare.data.repository.SearchProfileHistoryRepository
import dev.dimension.flare.di.koinInject
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiHashtag
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiSearchHistory
import dev.dimension.flare.ui.model.takeSuccess
import dev.dimension.flare.ui.presenter.PresenterBase
import dev.dimension.flare.web.shared.WebIgnore
import dev.dimension.flare.web.shared.WebPresenter
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration.Companion.milliseconds

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@WebPresenter("searchSuggestions")
public class SearchSuggestionsPresenter(
    private val initialAccountType: AccountType = AccountType.Guest,
) : PresenterBase<SearchSuggestionsState>() {
    private val accountRepository: AccountRepository by koinInject()
    private val searchHistoryRepository: SearchHistoryRepository by koinInject()
    private val searchProfileHistoryRepository: SearchProfileHistoryRepository by koinInject()

    private val draftQueryFlow = MutableStateFlow("")
    private val accountTypeFlow = MutableStateFlow(initialAccountType)

    private val allKeywordsFlow by lazy {
        searchHistoryRepository.allSearchHistory.map { it.toImmutableList() }
    }

    private data class RemoteSuggestionsResult(
        val users: ImmutableList<UiProfile> = persistentListOf(),
        val hashtags: ImmutableList<UiHashtag> = persistentListOf(),
        val isLoading: Boolean = false,
    )

    @Composable
    override fun body(): SearchSuggestionsState {
        val draftQuery by draftQueryFlow.collectAsState()
        val accountType by accountTypeFlow.collectAsState()
        val allKeywords by allKeywordsFlow.collectAsState(initial = persistentListOf())
        val allProfiles by key(accountType) {
            remember {
                searchProfileHistoryRepository.observeRecentProfiles(accountType)
            }.collectAsState(initial = persistentListOf())
        }
        val (serviceState, _) = rememberSearchAccountService(accountType, accountRepository)
        val dataSource = serviceState.takeSuccess()
        val search = remember(dataSource) { dataSource?.capabilities?.search }
        val canSuggest = search?.supportsRemoteSuggestions == true

        val trimmedQuery = draftQuery.trim()
        val recentKeywords =
            remember(trimmedQuery, allKeywords) {
                if (trimmedQuery.isEmpty()) {
                    allKeywords
                } else {
                    allKeywords
                        .filter { it.keyword.contains(trimmedQuery, ignoreCase = true) }
                        .toImmutableList()
                }
            }
        val recentProfiles =
            remember(trimmedQuery, allProfiles) {
                if (trimmedQuery.isEmpty()) {
                    allProfiles
                } else {
                    allProfiles
                        .filter { it.matchesSearchQuery(trimmedQuery) }
                        .toImmutableList()
                }
            }

        val remoteSuggestions by key(accountType, search) {
            remember {
                if (search == null || !search.supportsRemoteSuggestions) {
                    flowOf(RemoteSuggestionsResult())
                } else {
                    draftQueryFlow
                        .map { it.trim() }
                        .distinctUntilChanged()
                        .flatMapLatest { query ->
                            if (query.isEmpty()) {
                                flowOf(RemoteSuggestionsResult())
                            } else {
                                flow {
                                    emit(RemoteSuggestionsResult())
                                    delay(REMOTE_SUGGESTIONS_DEBOUNCE)
                                    emit(RemoteSuggestionsResult(isLoading = true))
                                    emit(fetchRemoteSuggestions(search, query))
                                }
                            }
                        }
                }
            }.collectAsState(initial = RemoteSuggestionsResult())
        }

        val suggestedUsers = remoteSuggestions.users
        val suggestedHashtags = remoteSuggestions.hashtags

        return object : SearchSuggestionsState {
            override val draftQuery = draftQuery
            override val recentProfiles = recentProfiles
            override val recentKeywords = recentKeywords
            override val suggestedUsers = suggestedUsers
            override val suggestedHashtags = suggestedHashtags
            override val isLoadingSuggestions = canSuggest && remoteSuggestions.isLoading
            override val canSuggest = canSuggest

            override fun updateDraftQuery(query: String) {
                draftQueryFlow.value = query
            }

            override fun updateAccountType(accountType: AccountType) {
                accountTypeFlow.value = accountType
            }

            override fun recordKeyword(keyword: String) {
                val normalized = keyword.trim()
                if (normalized.isNotEmpty()) {
                    searchHistoryRepository.addSearchHistory(normalized)
                }
            }

            override fun deleteKeyword(keyword: String) {
                searchHistoryRepository.deleteSearchHistory(keyword)
            }

            override fun clearKeywords() {
                searchHistoryRepository.deleteAllSearchHistory()
            }

            override fun recordSearchedProfile(profile: UiProfile) {
                searchProfileHistoryRepository.recordSearchedProfile(accountType, profile)
            }

            override fun recordSearchedProfileByKey(userKey: MicroBlogKey) {
                val profile =
                    suggestedUsers.firstOrNull { it.key == userKey }
                        ?: recentProfiles.firstOrNull { it.key == userKey }
                        ?: return
                searchProfileHistoryRepository.recordSearchedProfile(accountType, profile)
            }

            override fun deleteSearchedProfile(userKey: MicroBlogKey) {
                searchProfileHistoryRepository.deleteSearchedProfile(accountType, userKey)
            }

            override fun clearSearchedProfiles() {
                searchProfileHistoryRepository.clearSearchedProfiles(accountType)
            }
        }
    }

    private suspend fun fetchRemoteSuggestions(
        search: SearchCapability,
        query: String,
    ): RemoteSuggestionsResult {
        val direct =
            try {
                search.searchSuggestions(query)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                return RemoteSuggestionsResult()
            }
        coroutineContext.ensureActive()
        if (direct != null) {
            return RemoteSuggestionsResult(
                users = direct.users.distinctBy { it.key }.take(MAX_SUGGESTIONS_PER_SECTION).toImmutableList(),
                hashtags = direct.hashtags.distinctBy { it.hashtag }.take(MAX_SUGGESTIONS_PER_SECTION).toImmutableList(),
                isLoading = false,
            )
        }

        val tabs =
            try {
                search.searchTabs(query)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                return RemoteSuggestionsResult()
            }
        coroutineContext.ensureActive()

        val usersTab = tabs.firstOrNull { it.kind == SearchTabKind.Users && it.userLoader != null }
        val hashtagsTab = tabs.firstOrNull { it.kind == SearchTabKind.Hashtags && it.hashtagLoader != null }
        if (usersTab == null && hashtagsTab == null) {
            return RemoteSuggestionsResult()
        }

        val (users, hashtags) =
            coroutineScope {
                val usersDeferred =
                    usersTab?.let { tab ->
                        async {
                            try {
                                tab
                                    .userLoader!!(tab.filter?.defaultOptionId)
                                    .load(pageSize = MAX_SUGGESTIONS_PER_SECTION, request = PagingRequest.Refresh)
                                    .data
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Exception) {
                                emptyList()
                            }
                        }
                    }
                val hashtagsDeferred =
                    hashtagsTab?.let { tab ->
                        async {
                            try {
                                tab
                                    .hashtagLoader!!(tab.filter?.defaultOptionId)
                                    .load(pageSize = MAX_SUGGESTIONS_PER_SECTION, request = PagingRequest.Refresh)
                                    .data
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Exception) {
                                emptyList()
                            }
                        }
                    }
                (usersDeferred?.await().orEmpty()) to (hashtagsDeferred?.await().orEmpty())
            }
        coroutineContext.ensureActive()
        return RemoteSuggestionsResult(
            users = users.distinctBy { it.key }.take(MAX_SUGGESTIONS_PER_SECTION).toImmutableList(),
            hashtags = hashtags.distinctBy { it.hashtag }.take(MAX_SUGGESTIONS_PER_SECTION).toImmutableList(),
            isLoading = false,
        )
    }

    private companion object {
        val REMOTE_SUGGESTIONS_DEBOUNCE = 300.milliseconds
        const val MAX_SUGGESTIONS_PER_SECTION = 5
    }
}

private fun UiProfile.matchesSearchQuery(query: String): Boolean =
    name.raw.contains(query, ignoreCase = true) ||
        handle.display.contains(query, ignoreCase = true) ||
        handle.raw.contains(query, ignoreCase = true)

@Immutable
public interface SearchSuggestionsState {
    public val draftQuery: String
    public val recentProfiles: ImmutableList<UiProfile>
    public val recentKeywords: ImmutableList<UiSearchHistory>
    public val suggestedUsers: ImmutableList<UiProfile>
    public val suggestedHashtags: ImmutableList<UiHashtag>
    public val isLoadingSuggestions: Boolean
    public val canSuggest: Boolean

    public fun updateDraftQuery(query: String)

    public fun updateAccountType(accountType: AccountType)

    public fun recordKeyword(keyword: String)

    public fun deleteKeyword(keyword: String)

    public fun clearKeywords()

    @WebIgnore
    public fun recordSearchedProfile(profile: UiProfile)

    public fun recordSearchedProfileByKey(userKey: MicroBlogKey)

    public fun deleteSearchedProfile(userKey: MicroBlogKey)

    public fun clearSearchedProfiles()
}
