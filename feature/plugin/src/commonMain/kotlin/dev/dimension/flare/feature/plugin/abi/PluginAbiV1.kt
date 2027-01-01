package dev.dimension.flare.feature.plugin.abi

import kotlin.native.HiddenFromObjC

@HiddenFromObjC
public object PluginAbiV1 {
    public const val API_VERSION: Int = 1
    public val supportedApiVersions: Set<Int> = setOf(1, 2)
    public const val MANIFEST_SCHEMA_VERSION: Int = 1

    /** Default template asset; packages may instead include one supported raster icon extension. */
    public const val ICON_PATH: String = "assets/icon.png"
    public const val ENTRY_PATH: String = "plugin.js"
    public const val MANIFEST_PATH: String = "manifest.json"
    public const val ACCOUNT_ORIGIN: String = "\$accountOrigin"

    internal val capabilityIdPattern = Regex("[a-z0-9.-]+/[a-z0-9.-]+")
    internal val postContextTabOperations = setOf("contextTabs", "contextPage")
    internal val searchV2Operations = setOf("searchPage", "suggest")

    public object Capabilities {
        public const val ACCOUNT_CAPABILITIES: String = "flare.datasource.account-capabilities/v1"
        public const val ACCOUNT_EDIT: String = "flare.datasource.account-edit/v1"
        public const val ACCOUNT_HTTP: String = "flare.datasource.account-http/v1"
        public const val SESSION_CHALLENGE: String = "flare.datasource.session-challenge/v1"
        public const val TIMELINE_PAGE: String = "flare.datasource.timeline-page/v1"
        public const val TIMELINE: String = "flare.datasource.timeline/v1"
        public const val SEARCH: String = "flare.datasource.search/v1"
        public const val PROFILE: String = "flare.datasource.profile/v1"
        public const val POST: String = "flare.datasource.post/v1"
        public const val RELATION: String = "flare.datasource.relation/v1"
        public const val COMPOSE_V1: String = "flare.datasource.compose/v1"
        public const val COMPOSE: String = "flare.datasource.compose/v2"
        public const val COMPOSE_V3: String = "flare.datasource.compose/v3"
        public const val NOTIFICATION: String = "flare.datasource.notification/v1"
        public const val LIST: String = "flare.datasource.list/v1"
        public const val DIRECT_MESSAGE: String = "flare.datasource.direct-message/v1"
        public const val ARTICLE: String = "flare.datasource.article/v1"
        public const val GALLERY: String = "flare.datasource.gallery/v1"
        public const val MANGA: String = "flare.datasource.manga/v1"
        public const val TAB_CATALOG: String = "flare.datasource.tab-catalog/v1"
    }

    /** Capability versions are independent of the runtime API version. */
    public val knownCapabilityOperations: Map<String, Set<String>> =
        mapOf(
            Capabilities.ACCOUNT_CAPABILITIES to setOf("negotiate"),
            Capabilities.ACCOUNT_EDIT to setOf("load", "update"),
            Capabilities.ACCOUNT_HTTP to setOf("authenticate"),
            Capabilities.SESSION_CHALLENGE to setOf("complete"),
            Capabilities.TIMELINE_PAGE to setOf("load"),
            Capabilities.TIMELINE to setOf("page"),
            Capabilities.SEARCH to
                setOf(
                    "posts",
                    "profiles",
                    "discoverPosts",
                    "discoverProfiles",
                    "discoverHashtags",
                ) + searchV2Operations,
            Capabilities.PROFILE to setOf("byId", "byHandle", "timeline", "following", "followers"),
            Capabilities.POST to setOf("detail", "context", "delete", "mutate") + postContextTabOperations,
            Capabilities.RELATION to setOf("state", "mutate"),
            Capabilities.COMPOSE_V1 to setOf("publish"),
            Capabilities.COMPOSE to setOf("publish"),
            Capabilities.COMPOSE_V3 to setOf("publish"),
            Capabilities.NOTIFICATION to setOf("page", "badge"),
            Capabilities.LIST to
                setOf(
                    "page",
                    "detail",
                    "create",
                    "update",
                    "delete",
                    "timeline",
                    "members",
                    "memberships",
                    "addMember",
                    "removeMember",
                ),
            Capabilities.DIRECT_MESSAGE to
                setOf(
                    "rooms",
                    "room",
                    "messages",
                    "send",
                    "delete",
                    "leave",
                    "create",
                    "badge",
                    "canSend",
                ),
            Capabilities.ARTICLE to setOf("detail", "comments"),
            Capabilities.GALLERY to setOf("detail", "comments", "recommendations", "ugoiraMetadata"),
            Capabilities.MANGA to setOf("detail", "pages", "pageImage", "comments", "recommendations"),
            Capabilities.TAB_CATALOG to setOf("page"),
        )

    /** Operations required before a capability can be exposed through its Host interface. */
    public val requiredCapabilityOperations: Map<String, Set<String>> =
        knownCapabilityOperations.mapValues { (capability, operations) ->
            when (capability) {
                Capabilities.PROFILE -> setOf("byId", "byHandle")
                Capabilities.POST -> setOf("detail")
                Capabilities.NOTIFICATION, Capabilities.SEARCH -> emptySet()
                Capabilities.GALLERY -> setOf("detail", "comments", "recommendations")
                Capabilities.MANGA -> setOf("detail", "pages")
                else -> operations
            }
        }

    public fun hasRequiredOperations(
        capabilityId: String,
        operations: Set<String>,
    ): Boolean =
        operations.isNotEmpty() &&
            requiredCapabilityOperations[capabilityId]?.let(operations::containsAll) == true &&
            (capabilityId != Capabilities.POST || hasPairedPostContextTabOperations(operations))

    internal fun hasValidCapabilityOperations(
        capabilityId: String,
        operations: Set<String>,
        apiVersion: Int,
    ): Boolean =
        hasRequiredOperations(capabilityId, operations) ||
            (apiVersion >= 2 && capabilityId == Capabilities.POST && operations == setOf("mutate"))

    internal fun hasPairedPostContextTabOperations(operations: Set<String>): Boolean =
        operations.none { it in postContextTabOperations } || operations.containsAll(postContextTabOperations)

    internal fun knownCapabilities(capabilities: Map<String, Set<String>>): Map<String, Set<String>> {
        return capabilities
            .mapNotNull { (id, operations) ->
                val known = knownCapabilityOperations[id] ?: return@mapNotNull null
                val supported = operations.intersect(known)
                if (operations.isNotEmpty() && supported.isEmpty()) null else id to supported
            }.toMap()
    }

    public fun isDisplayableCapability(
        capabilityId: String,
        operations: Set<String>,
    ): Boolean =
        capabilityId in DISPLAY_CAPABILITIES &&
            hasRequiredOperations(capabilityId, operations) &&
            (capabilityId != Capabilities.NOTIFICATION || "page" in operations)

    public fun capabilityMethod(
        capabilityId: String,
        operation: String,
    ): String? {
        if (operation !in knownCapabilityOperations[capabilityId].orEmpty()) return null
        val service =
            when (capabilityId) {
                Capabilities.ACCOUNT_CAPABILITIES -> "accountCapabilities"
                Capabilities.ACCOUNT_EDIT -> "accountEdit"
                Capabilities.ACCOUNT_HTTP -> "accountHttp"
                Capabilities.SESSION_CHALLENGE -> "sessionChallenge"
                Capabilities.TIMELINE_PAGE -> "timelinePage"
                Capabilities.TIMELINE -> "timeline"
                Capabilities.SEARCH -> "search"
                Capabilities.PROFILE -> "profile"
                Capabilities.POST -> "post"
                Capabilities.RELATION -> "relation"
                Capabilities.COMPOSE_V1, Capabilities.COMPOSE -> "compose"
                Capabilities.COMPOSE_V3 -> "composeV3"
                Capabilities.NOTIFICATION -> "notification"
                Capabilities.LIST -> "list"
                Capabilities.DIRECT_MESSAGE -> "directMessage"
                Capabilities.ARTICLE -> "article"
                Capabilities.GALLERY -> "gallery"
                Capabilities.MANGA -> "manga"
                Capabilities.TAB_CATALOG -> "tabCatalog"
                else -> return null
            }
        return "capabilities.$service.$operation"
    }

    private val DISPLAY_CAPABILITIES =
        setOf(
            Capabilities.TIMELINE,
            Capabilities.SEARCH,
            Capabilities.PROFILE,
            Capabilities.POST,
            Capabilities.NOTIFICATION,
            Capabilities.LIST,
            Capabilities.DIRECT_MESSAGE,
            Capabilities.ARTICLE,
            Capabilities.GALLERY,
            Capabilities.MANGA,
            Capabilities.TAB_CATALOG,
        )
}
