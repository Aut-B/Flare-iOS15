package dev.dimension.flare.feature.plugin.wire

import kotlinx.serialization.Serializable
import kotlin.native.HiddenFromObjC

@HiddenFromObjC
@Serializable
public data class SearchPageRequestV1(
    val query: String,
    val tabId: String,
    val page: PageRequestV1,
    val filterId: String? = null,
)

@HiddenFromObjC
@Serializable
public data class SearchSuggestRequestV1(
    val query: String,
    val limit: Int = 5,
)

@HiddenFromObjC
@Serializable
public data class SearchSuggestionsV1(
    val users: List<ProfileV1> = emptyList(),
    val hashtags: List<HashtagV1> = emptyList(),
)
