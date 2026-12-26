package dev.dimension.flare.data.datasource.bluesky

import app.bsky.actor.PutPreferencesRequest
import app.bsky.actor.SavedFeed
import app.bsky.actor.SavedFeedType
import app.bsky.actor.SavedFeedsPref
import app.bsky.actor.SavedFeedsPrefV2
import app.bsky.feed.GetFeedGeneratorQueryParams
import app.bsky.feed.GetFeedGeneratorsQueryParams
import com.atproto.repo.CreateRecordRequest
import com.atproto.repo.DeleteRecordRequest
import com.atproto.repo.StrongRef
import dev.dimension.flare.data.datasource.microblog.list.ListMetaData
import dev.dimension.flare.data.datasource.microblog.list.ListMetaDataType
import dev.dimension.flare.data.datasource.microblog.loader.ListLoader
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.datasource.microblog.paging.PagingResult
import dev.dimension.flare.data.network.bluesky.BlueskyService
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiList
import dev.dimension.flare.ui.model.mapper.render
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import sh.christian.ozone.BlueskyJson
import sh.christian.ozone.api.AtUri
import sh.christian.ozone.api.Cid
import sh.christian.ozone.api.Did
import sh.christian.ozone.api.Nsid
import sh.christian.ozone.api.RKey
import sh.christian.ozone.api.model.JsonContent
import sh.christian.ozone.api.model.JsonContent.Companion.encodeAsJsonContent
import kotlin.time.Clock
import kotlin.uuid.Uuid

internal class BlueskyFeedLoader(
    private val getService: suspend () -> BlueskyService,
    private val accountKey: MicroBlogKey,
) : ListLoader<UiList.Feed> {
    override suspend fun load(
        pageSize: Int,
        request: PagingRequest,
    ): PagingResult<UiList.Feed> {
        val service = getService()
        val cursor =
            when (request) {
                is PagingRequest.Append -> request.nextKey
                is PagingRequest.Refresh -> null
                is PagingRequest.Prepend -> return PagingResult()
            }

        // Feed loading usually doesn't support pagination in the same way lists do via preferences
        // But we can implement a basic fetch.
        // Bluesky preferences don't really support pagination for saved feeds.
        // We'll load all if cursor is null, otherwise return empty (end of list).
        if (cursor != null) {
            return PagingResult(
                data = persistentListOf(),
                nextKey = null,
            )
        }

        val preferences =
            service
                .getPreferences()
                .requireResponse()
                .preferences

        val items =
            preferences
                .firstOrNull { it.preferenceType() == SAVED_FEEDS_PREF_V2_TYPE }
                ?.decodeSavedFeedsPrefV2()
                ?.items
                ?.filter {
                    it.type == SavedFeedType.Feed
                }.orEmpty()

        val feeds =
            service
                .getFeedGenerators(
                    GetFeedGeneratorsQueryParams(
                        feeds =
                            items
                                .map { AtUri(it.value) }
                                .toImmutableList(),
                    ),
                ).requireResponse()
                .feeds
                .map {
                    it.render(accountKey)
                }.toImmutableList()

        return PagingResult(
            data = feeds,
            nextKey = null,
        )
    }

    override suspend fun info(listId: String): UiList.Feed =
        getService()
            .getFeedGenerator(
                GetFeedGeneratorQueryParams(
                    feed = AtUri(listId),
                ),
            ).requireResponse()
            .view
            .render(accountKey)

    override val supportedMetaData: ImmutableList<ListMetaDataType>
        get() = persistentListOf()

    override suspend fun create(metaData: ListMetaData): UiList.Feed = throw UnsupportedOperationException("Create feed is not supported")

    override suspend fun update(
        listId: String,
        metaData: ListMetaData,
    ): UiList.Feed = throw UnsupportedOperationException("Update feed is not supported")

    override suspend fun delete(listId: String) {
        val service = getService()
        val currentPreferences = service.getPreferences().requireResponse()
        val feedInfo =
            service
                .getFeedGenerator(GetFeedGeneratorQueryParams(feed = AtUri(listId)))
                .requireResponse()
        val newPreferences = currentPreferences.preferences.toMutableList()
        val prefIndex = newPreferences.indexOfFirst { it.preferenceType() == SAVED_FEEDS_PREF_TYPE }
        if (prefIndex != -1) {
            val pref = newPreferences[prefIndex].decodeSavedFeedsPref()
            val newPref =
                pref.copy(
                    saved =
                        pref.saved
                            .filterNot { it == feedInfo.view.uri }
                            .toImmutableList(),
                    pinned =
                        pref.pinned
                            .filterNot { it == feedInfo.view.uri }
                            .toImmutableList(),
                )
            newPreferences[prefIndex] = newPref.toPreferenceJsonContent(SAVED_FEEDS_PREF_TYPE, SavedFeedsPref.serializer())
        }
        val prefV2Index =
            newPreferences.indexOfFirst { it.preferenceType() == SAVED_FEEDS_PREF_V2_TYPE }
        if (prefV2Index != -1) {
            val pref = newPreferences[prefV2Index].decodeSavedFeedsPrefV2()
            val newPref =
                pref.copy(
                    items =
                        pref.items
                            .filterNot { it.value == feedInfo.view.uri.atUri }
                            .toImmutableList(),
                )
            newPreferences[prefV2Index] = newPref.toPreferenceJsonContent(SAVED_FEEDS_PREF_V2_TYPE, SavedFeedsPrefV2.serializer())
        }
        service.putPreferences(
            request =
                PutPreferencesRequest(
                    preferences = newPreferences.toImmutableList(),
                ),
        )
    }

    suspend fun subscribe(feedUri: String) {
        val service = getService()
        val currentPreferences = service.getPreferences().requireResponse()
        val feedInfo =
            service
                .getFeedGenerator(GetFeedGeneratorQueryParams(feed = AtUri(feedUri)))
                .requireResponse()
        val newPreferences = currentPreferences.preferences.toMutableList()
        val prefIndex = newPreferences.indexOfFirst { it.preferenceType() == SAVED_FEEDS_PREF_TYPE }
        if (prefIndex != -1) {
            val pref = newPreferences[prefIndex].decodeSavedFeedsPref()
            val newPref =
                pref.copy(
                    saved = (pref.saved + feedInfo.view.uri).toImmutableList(),
                    pinned = (pref.pinned + feedInfo.view.uri).toImmutableList(),
                )
            newPreferences[prefIndex] = newPref.toPreferenceJsonContent(SAVED_FEEDS_PREF_TYPE, SavedFeedsPref.serializer())
        }
        val prefV2Index =
            newPreferences.indexOfFirst { it.preferenceType() == SAVED_FEEDS_PREF_V2_TYPE }
        if (prefV2Index != -1) {
            val pref = newPreferences[prefV2Index].decodeSavedFeedsPrefV2()
            val newPref =
                pref.copy(
                    items =
                        (
                            pref.items +
                                SavedFeed(
                                    type = SavedFeedType.Feed,
                                    value = feedInfo.view.uri.atUri,
                                    pinned = true,
                                    id = Uuid.random().toString(),
                                )
                        ).toImmutableList(),
                )
            newPreferences[prefV2Index] = newPref.toPreferenceJsonContent(SAVED_FEEDS_PREF_V2_TYPE, SavedFeedsPrefV2.serializer())
        }

        service.putPreferences(
            request =
                PutPreferencesRequest(
                    preferences = newPreferences.toImmutableList(),
                ),
        )
    }

    suspend fun favourite(feedUri: String) {
        val service = getService()
        val feedInfo =
            service
                .getFeedGenerator(GetFeedGeneratorQueryParams(feed = AtUri(feedUri)))
                .requireResponse()
        val likedUri =
            feedInfo.view.viewer
                ?.like
                ?.atUri

        // If already liked, technically we shouldn't be here if called correctly, or we treat as idempotent?
        // User request said "favourite" and "unfavourite" separate methods.
        if (likedUri == null) {
            createLikeRecord(cid = feedInfo.view.cid.cid, uri = feedInfo.view.uri.atUri)
        }
    }

    suspend fun unfavourite(feedUri: String) {
        val service = getService()
        val feedInfo =
            service
                .getFeedGenerator(GetFeedGeneratorQueryParams(feed = AtUri(feedUri)))
                .requireResponse()
        val likedUri =
            feedInfo.view.viewer
                ?.like
                ?.atUri

        if (likedUri != null) {
            deleteLikeRecord(likedUri)
        }
    }

    private suspend fun createLikeRecord(
        cid: String,
        uri: String,
    ) {
        val service = getService()
        service
            .createRecord(
                CreateRecordRequest(
                    repo = Did(did = accountKey.id),
                    collection = Nsid("app.bsky.feed.like"),
                    record =
                        app.bsky.feed
                            .Like(
                                subject =
                                    StrongRef(
                                        uri = AtUri(uri),
                                        cid = Cid(cid),
                                    ),
                                createdAt = Clock.System.now(),
                            ).bskyJson(),
                ),
            ).requireResponse()
    }

    private suspend fun deleteLikeRecord(likedUri: String) =
        getService().deleteRecord(
            DeleteRecordRequest(
                repo = Did(did = accountKey.id),
                collection = Nsid("app.bsky.feed.like"),
                rkey = RKey(likedUri.substringAfterLast('/')),
            ),
        )

    private companion object {
        const val SAVED_FEEDS_PREF_TYPE = "app.bsky.actor.defs#savedFeedsPref"
        const val SAVED_FEEDS_PREF_V2_TYPE = "app.bsky.actor.defs#savedFeedsPrefV2"
    }
}

internal fun JsonContent.preferenceType(): String? =
    (runCatching { decodeAs<JsonElement>() }.getOrNull() as? JsonObject)
        ?.get("\$type")
        ?.jsonPrimitive
        ?.contentOrNull

internal fun JsonContent.decodeSavedFeedsPref(): SavedFeedsPref =
    BlueskyJson.decodeFromJsonElement(SavedFeedsPref.serializer(), decodeAs<JsonElement>())

internal fun JsonContent.decodeSavedFeedsPrefV2(): SavedFeedsPrefV2 =
    BlueskyJson.decodeFromJsonElement(SavedFeedsPrefV2.serializer(), decodeAs<JsonElement>())

internal fun <T> T.toPreferenceJsonContent(
    type: String,
    serializer: SerializationStrategy<T>,
): JsonContent {
    val encoded = BlueskyJson.encodeToJsonElement(serializer, this).jsonObject
    return BlueskyJson.encodeAsJsonContent(
        JsonObject(
            buildMap {
                put("\$type", JsonPrimitive(type))
                putAll(encoded)
            },
        ),
    )
}
