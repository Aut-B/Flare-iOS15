package dev.dimension.flare.ui.presenter.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.model.DbEmojiHistory
import dev.dimension.flare.di.koinInject
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.ui.model.UiEmoji
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.map
import dev.dimension.flare.ui.presenter.PresenterBase
import dev.dimension.flare.web.shared.WebPresenter
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.native.HiddenFromObjC
import kotlin.time.Clock

public class EmojiHistoryPresenter(
    private val accountType: AccountType,
    private val emojis: ImmutableList<UiEmoji>,
) : PresenterBase<EmojiHistoryPresenter.State>() {
    private val cacheDatabase by koinInject<CacheDatabase>()
    private val scope by koinInject<CoroutineScope>()

    @Immutable
    public interface State {
        public val history: UiState<ImmutableList<UiEmoji>>

        public fun addHistory(emoji: UiEmoji)
    }

    @Composable
    override fun body(): State {
        val specificAccount = accountType as? AccountType.Specific
        val shortcodesState =
            if (specificAccount == null) {
                UiState.Success(emptyList())
            } else {
                rememberHistoryShortcodesState(specificAccount, cacheDatabase)
            }
        val emojiByShortcode =
            remember(emojis) {
                emojis.associateBy { it.shortcode }
            }
        val historyState =
            remember(shortcodesState, emojiByShortcode) {
                shortcodesState.map { shortcodes ->
                    shortcodes.mapNotNull { emojiByShortcode[it] }.toImmutableList()
                }
            }
        return object : State {
            override val history = historyState

            override fun addHistory(emoji: UiEmoji) {
                recordEmojiHistoryUsage(
                    cacheDatabase = cacheDatabase,
                    scope = scope,
                    accountType = specificAccount,
                    shortcode = emoji.shortcode,
                )
            }
        }
    }
}

@HiddenFromObjC
@WebPresenter("emojiHistory")
public class WebEmojiHistoryPresenter(
    private val accountType: AccountType?,
    shortcodesText: String,
) : PresenterBase<WebEmojiHistoryPresenter.State>() {
    private val shortcodes = shortcodesText.split(SHORTCODE_SEPARATOR).filter { it.isNotEmpty() }
    private val cacheDatabase by koinInject<CacheDatabase>()
    private val scope by koinInject<CoroutineScope>()

    @Immutable
    public interface State {
        public val historyShortcodes: UiState<ImmutableList<String>>

        public fun addHistory(shortcode: String)
    }

    @Composable
    override fun body(): State {
        val specificAccount = accountType as? AccountType.Specific
        val shortcodesState =
            if (specificAccount == null) {
                UiState.Success(emptyList())
            } else {
                rememberHistoryShortcodesState(specificAccount, cacheDatabase)
            }
        val validShortcodes = remember(shortcodes) { shortcodes.toHashSet() }
        val historyState =
            remember(shortcodesState, validShortcodes) {
                shortcodesState.map { cached ->
                    cached.filter { it in validShortcodes }.toImmutableList()
                }
            }
        return object : State {
            override val historyShortcodes = historyState

            override fun addHistory(shortcode: String) {
                recordEmojiHistoryUsage(
                    cacheDatabase = cacheDatabase,
                    scope = scope,
                    accountType = specificAccount,
                    shortcode = shortcode,
                )
            }
        }
    }

    private companion object {
        private const val SHORTCODE_SEPARATOR = "\u001f"
    }
}

@Composable
private fun rememberHistoryShortcodesState(
    accountType: AccountType.Specific,
    cacheDatabase: CacheDatabase,
): UiState<List<String>> {
    val cachedShortcodes =
        remember(accountType, cacheDatabase) {
            cacheDatabase.emojiHistoryCache.peek(accountType)
        }
    if (cachedShortcodes != null) {
        return UiState.Success(cachedShortcodes)
    }
    // Load once per presentation (no live Flow) to avoid list flickering while picking emojis.
    return produceState<UiState<List<String>>>(
        initialValue = UiState.Loading(),
        key1 = accountType,
    ) {
        value =
            try {
                val loadGeneration = cacheDatabase.emojiHistoryCache.currentGeneration()
                val dbShortcodes =
                    cacheDatabase
                        .emojiDao()
                        .getHistory(accountType)
                        .map { it.shortCode }
                UiState.Success(
                    cacheDatabase.emojiHistoryCache.seedFromDatabase(
                        accountType = accountType,
                        shortcodes = dbShortcodes,
                        expectedGeneration = loadGeneration,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                UiState.Error(e)
            }
    }.value
}

private fun recordEmojiHistoryUsage(
    cacheDatabase: CacheDatabase,
    scope: CoroutineScope,
    accountType: AccountType.Specific?,
    shortcode: String,
) {
    if (accountType == null) return
    cacheDatabase.emojiHistoryCache.recordUsage(
        accountType = accountType,
        shortcode = shortcode,
    )
    scope.launch {
        cacheDatabase.emojiDao().insertHistory(
            DbEmojiHistory(
                accountType = accountType,
                shortCode = shortcode,
                lastUse = Clock.System.now().toEpochMilliseconds(),
            ),
        )
    }
}
