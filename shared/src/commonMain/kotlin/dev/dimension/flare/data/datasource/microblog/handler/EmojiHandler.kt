package dev.dimension.flare.data.datasource.microblog.handler

import dev.dimension.flare.common.Cacheable
import dev.dimension.flare.common.decodeProtobuf
import dev.dimension.flare.common.encodeProtobuf
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.model.DbEmoji
import dev.dimension.flare.data.database.cache.model.EmojiContent
import dev.dimension.flare.data.datasource.microblog.loader.EmojiLoader
import dev.dimension.flare.di.koinInject
import dev.dimension.flare.ui.model.UiEmoji
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlin.native.HiddenFromObjC
import kotlin.time.Clock

@HiddenFromObjC
public class EmojiHandler(
    private val host: String,
    private val loader: EmojiLoader,
    private val refreshTtlMs: Long = DEFAULT_REFRESH_TTL_MS,
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private class CachedSnapshot(
        val data: ImmutableMap<String, ImmutableList<UiEmoji>>,
        val encodedBytes: ByteArray?,
        val fetchedAtMs: Long?,
    )

    private val database: CacheDatabase by koinInject()
    private val memoryCache = MutableStateFlow<CachedSnapshot?>(null)
    private val fetchMutex = Mutex()

    public val emoji: Cacheable<ImmutableMap<String, ImmutableList<UiEmoji>>> =
        Cacheable(
            fetchSource = {
                fetchMutex.withLock {
                    val now = nowMs()
                    val snapshot = memoryCache.value
                    val lastFetched = snapshot?.fetchedAtMs
                    if (snapshot != null && lastFetched != null && now - lastFetched < refreshTtlMs) {
                        if (database.emojiDao().countByHost(host) > 0) {
                            return@withLock
                        }
                        memoryCache.value = null
                    }
                    val emojis = loader.emojis()
                    val emojiContent = EmojiContent(emojis)
                    val encoded = emojiContent.encodeProtobuf()
                    database.emojiDao().insert(
                        DbEmoji(
                            host = host,
                            content = emojiContent,
                        ),
                    )
                    memoryCache.value =
                        CachedSnapshot(
                            data = emojis,
                            encodedBytes = encoded,
                            fetchedAtMs = nowMs(),
                        )
                }
            },
            cacheSource = {
                database
                    .emojiDao()
                    .getContent(host)
                    .distinctUntilChanged()
                    .transform { content ->
                        if (content == null) {
                            if (memoryCache.value != null) {
                                memoryCache.value = null
                            }
                            return@transform
                        }
                        val snapshot = memoryCache.value
                        if (snapshot != null && snapshot.encodedBytes != null && content.contentEquals(snapshot.encodedBytes)) {
                            emit(snapshot.data)
                            return@transform
                        }
                        val decoded =
                            runCatching {
                                if (content.isEmpty()) {
                                    EmojiContent()
                                } else {
                                    content.decodeProtobuf<EmojiContent>()
                                }
                            }.getOrElse { throwable ->
                                if (throwable is SerializationException) {
                                    database.emojiDao().delete(host)
                                    memoryCache.value = null
                                    return@transform
                                }
                                throw throwable
                            }
                        memoryCache.value =
                            CachedSnapshot(
                                data = decoded.data,
                                encodedBytes = content,
                                fetchedAtMs = memoryCache.value?.fetchedAtMs,
                            )
                        emit(decoded.data)
                    }.distinctUntilChanged()
                    .flowOn(Dispatchers.Default)
            },
            initialValue = { memoryCache.value?.data },
        )

    private companion object {
        private const val DEFAULT_REFRESH_TTL_MS = 30L * 60L * 1000L
    }
}
