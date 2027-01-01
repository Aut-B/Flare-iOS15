package dev.dimension.flare.feature.plugin.adapter

import dev.dimension.flare.common.Locale
import dev.dimension.flare.data.datasource.microblog.MicroblogDataSource
import dev.dimension.flare.data.datasource.microblog.paging.notSupported
import dev.dimension.flare.data.model.PostMediaLayout
import dev.dimension.flare.data.model.tab.TimelineCandidate
import dev.dimension.flare.data.model.tab.TimelineLoaderFactory
import dev.dimension.flare.data.model.tab.TimelineSpec
import dev.dimension.flare.data.model.tab.toUiTimelineTabItem
import dev.dimension.flare.data.repository.AccountService
import dev.dimension.flare.di.koinInject
import dev.dimension.flare.feature.plugin.abi.PluginJsonV1
import dev.dimension.flare.feature.plugin.host.PluginCallTimeoutV1
import dev.dimension.flare.feature.plugin.host.PluginInvocationContextV1
import dev.dimension.flare.feature.plugin.host.PluginUrlPolicy
import dev.dimension.flare.feature.plugin.host.accountHost
import dev.dimension.flare.feature.plugin.host.platformUuid
import dev.dimension.flare.feature.plugin.lifecycle.PluginRunningSnapshotV1
import dev.dimension.flare.feature.plugin.lifecycle.PluginStateIssueV1
import dev.dimension.flare.feature.plugin.lifecycle.RunningPluginV1
import dev.dimension.flare.feature.plugin.login.PluginCookieCheckResultV1
import dev.dimension.flare.feature.plugin.login.PluginFormLoginCoordinatorV1
import dev.dimension.flare.feature.plugin.login.PluginOAuthCallbackCoordinatorV1
import dev.dimension.flare.feature.plugin.login.PluginOAuthLoginCoordinatorV1
import dev.dimension.flare.feature.plugin.login.PluginOAuthStartV1
import dev.dimension.flare.feature.plugin.login.PluginQrLoginV2
import dev.dimension.flare.feature.plugin.login.PluginSessionChallengeCoordinatorV1
import dev.dimension.flare.feature.plugin.login.PluginWebCookieLoginCoordinatorV1
import dev.dimension.flare.feature.plugin.login.PluginWebCookieRequestV1
import dev.dimension.flare.feature.plugin.login.PluginWebCookieSessionV1
import dev.dimension.flare.feature.plugin.login.parsePluginOAuthCallback
import dev.dimension.flare.feature.plugin.manifest.DeepLinkManifestV1
import dev.dimension.flare.feature.plugin.manifest.DeepLinkPathSegmentV1
import dev.dimension.flare.feature.plugin.manifest.DeepLinkTargetTypeV1
import dev.dimension.flare.feature.plugin.manifest.LoginFieldTypeV1
import dev.dimension.flare.feature.plugin.manifest.LoginInteractionV1
import dev.dimension.flare.feature.plugin.manifest.LoginMethodManifestV1
import dev.dimension.flare.feature.plugin.manifest.PluginCatalogBundleV1
import dev.dimension.flare.feature.plugin.manifest.PluginTextV1
import dev.dimension.flare.feature.plugin.manifest.RecommendedOriginManifestV1
import dev.dimension.flare.feature.plugin.manifest.TimelineManifestV1
import dev.dimension.flare.feature.plugin.manifest.fallbackText
import dev.dimension.flare.feature.plugin.manifest.normalizePluginInvocationLocale
import dev.dimension.flare.feature.plugin.manifest.socialPlatform
import dev.dimension.flare.feature.plugin.manifest.toUiText
import dev.dimension.flare.feature.plugin.runtime.PluginRuntimeKeyV1
import dev.dimension.flare.feature.plugin.runtime.PluginRuntimePool
import dev.dimension.flare.feature.plugin.wire.CookieSnapshotV1
import dev.dimension.flare.feature.plugin.wire.CookieValueV1
import dev.dimension.flare.feature.plugin.wire.DetectorMatchV1
import dev.dimension.flare.feature.plugin.wire.DetectorRequestV1
import dev.dimension.flare.feature.plugin.wire.DetectorResultV1
import dev.dimension.flare.feature.plugin.wire.LoginSuccessV1
import dev.dimension.flare.feature.plugin.wire.normalizeUserAgent
import dev.dimension.flare.feature.plugin.wire.toHost
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.ComposeInitialTextContext
import dev.dimension.flare.model.InitialText
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.PlatformDataSourceContext
import dev.dimension.flare.model.PlatformDeepLink
import dev.dimension.flare.model.PlatformMetadata
import dev.dimension.flare.model.PlatformSpec
import dev.dimension.flare.model.PlatformSpecSource
import dev.dimension.flare.model.RecommendedInstance
import dev.dimension.flare.model.resolveReplyParticipantInitialText
import dev.dimension.flare.ui.model.UiInstance
import dev.dimension.flare.ui.model.UiInstanceMetadata
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.asType
import dev.dimension.flare.ui.presenter.login.LoginAction
import dev.dimension.flare.ui.presenter.login.LoginContext
import dev.dimension.flare.ui.presenter.login.LoginCookieProbe
import dev.dimension.flare.ui.presenter.login.LoginCookieSnapshot
import dev.dimension.flare.ui.presenter.login.LoginEffect
import dev.dimension.flare.ui.presenter.login.LoginField
import dev.dimension.flare.ui.presenter.login.LoginFieldType
import dev.dimension.flare.ui.presenter.login.LoginFlowState
import dev.dimension.flare.ui.presenter.login.LoginMethodHandler
import dev.dimension.flare.ui.presenter.login.LoginMethodSpec
import dev.dimension.flare.ui.presenter.login.LoginMethodType
import dev.dimension.flare.ui.presenter.login.LoginPlatformProvider
import dev.dimension.flare.ui.presenter.login.LoginQrCode
import dev.dimension.flare.ui.presenter.login.NodeDetection
import dev.dimension.flare.ui.presenter.login.PlatformDetector
import dev.dimension.flare.ui.presenter.login.requireReloginAccount
import dev.dimension.flare.ui.route.DeeplinkRoute
import io.ktor.http.Url
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.descriptors.element
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.encoding.decodeStructure
import kotlinx.serialization.encoding.encodeStructure
import kotlin.native.HiddenFromObjC

/** Captures the immutable process snapshot; [load] does no I/O and executes no JavaScript. */
@HiddenFromObjC
public class PluginPlatformSpecSourceV1(
    private val running: PluginRunningSnapshotV1,
    private val runtimePool: PluginRuntimePool,
    private val oauth: PluginOAuthLoginCoordinatorV1,
    private val form: PluginFormLoginCoordinatorV1,
    private val webCookie: PluginWebCookieLoginCoordinatorV1,
    private val coroutineScope: CoroutineScope,
    private val onIssue: (PluginStateIssueV1) -> Unit = {},
    private val sessionChallenge: PluginSessionChallengeCoordinatorV1? = null,
) : PlatformSpecSource {
    override fun load(occupiedPlatformIds: Set<String>): List<PlatformSpec> {
        val occupied = occupiedPlatformIds.mapTo(mutableSetOf(), String::lowercase)
        return running.plugins.values
            .sortedBy { it.installed.pluginId }
            .mapNotNull { plugin ->
                val platformId =
                    plugin.installed.manifest.platform
                        ?.id ?: return@mapNotNull null
                if (!occupied.add(platformId.lowercase())) {
                    onIssue(
                        PluginStateIssueV1(
                            code = "platform.conflict",
                            pluginId = plugin.installed.pluginId,
                            message = "Platform ID is already registered: $platformId",
                        ),
                    )
                    null
                } else {
                    runCatching {
                        PluginPlatformSpecV1(
                            plugin = plugin,
                            runtimePool = runtimePool,
                            oauth = oauth,
                            form = form,
                            webCookie = webCookie,
                            coroutineScope = plugin.session.scope(coroutineScope),
                            sessionChallenge = sessionChallenge,
                        )
                    }.getOrElse { error ->
                        onIssue(
                            PluginStateIssueV1(
                                code = "platform.invalid",
                                pluginId = plugin.installed.pluginId,
                                message = error.message ?: "Plugin platform is invalid",
                            ),
                        )
                        null
                    }
                }
            }
    }
}

internal fun PlatformSpec.belongsToPlugin(pluginId: String): Boolean = this is PluginPlatformSpecV1 && this.pluginId == pluginId

private class PluginPlatformSpecV1(
    private val plugin: RunningPluginV1,
    private val runtimePool: PluginRuntimePool,
    private val oauth: PluginOAuthLoginCoordinatorV1,
    private val form: PluginFormLoginCoordinatorV1,
    private val webCookie: PluginWebCookieLoginCoordinatorV1,
    private val coroutineScope: CoroutineScope,
    private val sessionChallenge: PluginSessionChallengeCoordinatorV1? = null,
) : PlatformSpec,
    LoginPlatformProvider {
    private val accountService: AccountService by koinInject()
    private val oauthCallbacks: PluginOAuthCallbackCoordinatorV1 by koinInject()
    private val manifest = plugin.installed.manifest
    private val platform = manifest.socialPlatform
    private val accountCapabilities = PluginAccountCapabilitiesV1(plugin, runtimePool, coroutineScope)
    private val standaloneGuestSources = MutableStateFlow<Map<Pair<String, String>, PluginDataSourceV1>>(emptyMap())
    private val recommendedOriginsByOrigin: Map<String, RecommendedOriginManifestV1> =
        platform.recommendedOrigins.associateBy { PluginUrlPolicy.requireOrigin(it.origin).lowercase() }

    val pluginId: String = plugin.installed.pluginId
    override val platformId: String = platform.id
    override val metadata: PlatformMetadata = plugin.platformMetadata()
    override val order: Int = 1_000 + (platform.detector?.priority ?: 0)
    override val isDefaultGuest: Boolean = false
    override val defaultMediaLayout: PostMediaLayout = platform.mediaLayout?.toHost() ?: PostMediaLayout.Grid
    override val defaultShowGalleryContent: Boolean = platform.showGalleryContent ?: false
    override val standaloneGuestHost: String? =
        platform.guest
            ?.takeIf { manifest.apiVersion >= 2 && it.enabled }
            ?.origin
            ?.let { Url(PluginUrlPolicy.requireOrigin(it)).accountHost() }

    private val hasTimelinePage: Boolean =
        "page" in platform.capabilities[dev.dimension.flare.feature.plugin.abi.PluginAbiV1.Capabilities.TIMELINE]?.operations.orEmpty()

    private val specs: Map<String, TimelineSpec<TimelineSpec.AccountResourceData>> =
        platform.timelines.associate { timeline ->
            timeline.id to timeline.toTimelineSpec()
        }

    private val guestSpecs: Map<String, TimelineSpec<TimelineSpec.GuestPluginResourceData>> =
        if (standaloneGuestHost != null && hasTimelinePage) {
            platform.timelines.associate { timeline ->
                timeline.id to timeline.toGuestTimelineSpec()
            }
        } else {
            emptyMap()
        }

    private val dynamicTimelineSpec: TimelineSpec<PluginTimelineDataV1>? =
        platform.capabilities[dev.dimension.flare.feature.plugin.abi.PluginAbiV1.Capabilities.TAB_CATALOG]
            ?.operations
            ?.takeIf { "page" in it }
            ?.let {
                TimelineSpec(
                    id = canonicalTimelineSpecId("catalog"),
                    title = platform.name.toUiText(manifest.id),
                    icon =
                        dev.dimension.flare.ui.model.UiIcon.World
                            .asType(),
                    serializer = PluginTimelineDataV1.serializer(),
                    targetId = { data ->
                        "${data.accountKey}:${data.timelineId}:${data.parameters.entries.sortedBy { it.key }}"
                    },
                    loaderFactory =
                        TimelineLoaderFactory { data, context ->
                            context.accountServiceFlow(AccountType.Specific(data.accountKey)).map { service ->
                                (service as? PluginNamedTimelineDataSourceV1)?.timeline(data.timelineId, data.parameters) ?: notSupported()
                            }
                        },
                )
            }

    override val timelineSpecs: ImmutableList<TimelineSpec<out TimelineSpec.Data>> =
        (specs.values + guestSpecs.values + listOfNotNull(dynamicTimelineSpec)).toImmutableList()

    override val guestDefaultTabs: ImmutableList<TimelineCandidate<*>> =
        if (standaloneGuestHost != null && hasTimelinePage) {
            platform.timelines
                .filter(TimelineManifestV1::defaultForNewAccount)
                .mapNotNull(::guestCandidate)
                .mapIndexed { index, candidate ->
                    if (index == 0) candidate.copy(title = metadata.displayNameText) else candidate
                }.toImmutableList()
        } else {
            persistentListOf()
        }

    override val guestTimelineTabs: ImmutableList<TimelineCandidate<*>> =
        if (standaloneGuestHost != null && hasTimelinePage) {
            platform.timelines
                .mapNotNull(::guestCandidate)
                .toImmutableList()
        } else {
            persistentListOf()
        }

    override fun resolveInitialText(context: ComposeInitialTextContext): InitialText? = context.resolveReplyParticipantInitialText()

    override fun deepLinks(accountKey: MicroBlogKey): ImmutableList<PlatformDeepLink<*>> =
        platform.deepLinks.map { it.toPlatformDeepLink(accountKey) }.toImmutableList()

    override fun createDataSource(context: PlatformDataSourceContext): MicroblogDataSource =
        PluginDataSourceV1
            .authenticated(plugin, runtimePool, context, specs, dynamicTimelineSpec, coroutineScope, sessionChallenge)
            .also { accountCapabilities.start(context) }

    override fun prepareCredential(credentialJson: String): String = plugin.prepareAccountCredential(credentialJson)

    override fun restoreCredential(credentialJson: String): String {
        if (plugin.installed.manifest.apiVersion < 2) return credentialJson
        val account = PluginJsonV1.decodeFromString<dev.dimension.flare.feature.plugin.wire.PluginAccountCredentialV1>(credentialJson)
        account.requireValid(plugin)
        return PluginJsonV1.encodeToString(
            dev.dimension.flare.feature.plugin.wire.PluginAccountCredentialV1
                .serializer(),
            account.copy(
                sessionEpoch =
                    dev.dimension.flare.feature.plugin.host
                        .platformUuid(),
                credentialRevision =
                    dev.dimension.flare.feature.plugin.host
                        .platformUuid(),
            ),
        )
    }

    override fun guestDataSource(
        host: String,
        locale: String,
    ): MicroblogDataSource {
        val origin =
            try {
                host.toHttpsOrigin()
            } catch (error: IllegalStateException) {
                throw IllegalArgumentException(error.message ?: "Invalid HTTPS origin", error)
            }
        requireAllowedOrigin(origin)
        val normalizedLocale = normalizePluginInvocationLocale(locale)

        fun create() =
            PluginDataSourceV1.guest(
                plugin = plugin,
                runtimePool = runtimePool,
                origin = origin,
                locale = normalizedLocale,
                timelineSpecs = specs,
                dynamicTimelineSpec = dynamicTimelineSpec,
            )
        if (standaloneGuestHost == null) return create()
        val key = origin to normalizedLocale
        return standaloneGuestSources
            .updateAndGet { sources -> if (key in sources) sources else sources + (key to create()) }
            .getValue(key)
    }

    override val detector: PlatformDetector =
        object : PlatformDetector {
            override val priority: Int =
                platform.detector?.priority ?: if (platform.recommendedOrigins.isNotEmpty()) 0 else Int.MIN_VALUE

            override suspend fun detect(host: String): NodeDetection? {
                if (platform.detector == null && platform.recommendedOrigins.isEmpty()) return null
                val origin = host.toHttpsOrigin()
                val recommended = recommendedOriginsByOrigin[origin.lowercase()]
                if (recommended != null) {
                    val canonicalOrigin = PluginUrlPolicy.requireOrigin(recommended.origin).lowercase()
                    return NodeDetection(
                        host = Url(canonicalOrigin).accountHost(),
                        software = platform.name.fallbackText,
                        compatibleMode = false,
                    )
                }
                if (!platform.allowCustomOrigin || platform.detector == null) return null
                val result = invokeDetector(origin, PluginCallTimeoutV1.Detector)
                if (result.match == DetectorMatchV1.None) return null
                val canonicalOrigin = PluginUrlPolicy.requireOrigin(result.canonicalOrigin)
                require(canonicalOrigin == origin) { "Detector changed the selected instance origin" }
                return NodeDetection(
                    host = Url(canonicalOrigin).accountHost(),
                    software = result.software ?: platform.name.fallbackText,
                    compatibleMode = result.compatibleMode,
                )
            }
        }

    private suspend fun invokeDetector(
        origin: String,
        timeout: PluginCallTimeoutV1,
    ): DetectorResultV1 =
        runtimePool.invoke(
            plugin = plugin,
            key = PluginRuntimeKeyV1.detector(manifest.id, plugin.installed.packageHash, platformUuid()),
            context =
                PluginInvocationContextV1.detector(
                    pluginId = manifest.id,
                    platformId = platformId,
                    packageHash = plugin.installed.packageHash,
                    candidateOrigin = origin,
                    locale = normalizePluginInvocationLocale(Locale.language),
                ),
            method = "detector.detect",
            request = DetectorRequestV1(origin),
            requestSerializer = DetectorRequestV1.serializer(),
            responseSerializer = DetectorResultV1.serializer(),
            timeout = timeout,
            validate = { it.requireValid(manifest.permissions.mediaNetwork) },
        )

    override val methods: List<LoginMethodSpec> =
        platform.loginMethods.map { method ->
            LoginMethodSpec(
                type = method.interaction.toLoginMethodType(),
                title = method.title.toUiText(manifest.id),
            )
        }

    override fun agreementUrl(host: String): String? = null

    override suspend fun recommendInstances(): List<RecommendedInstance> =
        platform.recommendedOrigins.map { item ->
            val canonicalOrigin = PluginUrlPolicy.requireOrigin(item.origin).lowercase()
            RecommendedInstance(
                instance =
                    UiInstance(
                        name = resolveText(item.name ?: platform.name),
                        description = (item.description ?: platform.description)?.let(::resolveText),
                        iconUrl = null,
                        domain = Url(canonicalOrigin).accountHost(),
                        platformId = platformId,
                        bannerUrl = null,
                        usersCount = 0,
                        platformDisplayName = metadata.displayName,
                        platformIcon = metadata.icon,
                    ),
                priority = 0,
            )
        }

    override suspend fun instanceMetadata(host: String): UiInstanceMetadata {
        val origin = host.toHttpsOrigin()
        requireAllowedOrigin(origin)
        val recommended = recommendedOriginsByOrigin[origin.lowercase()]
        val detected =
            if (platform.detector == null) {
                null
            } else {
                val result = invokeDetector(origin, PluginCallTimeoutV1.Normal)
                require(PluginUrlPolicy.requireOrigin(result.canonicalOrigin) == origin) {
                    "Detector changed the selected instance origin"
                }
                result.instance.takeUnless { result.match == DetectorMatchV1.None }
            }
        val domain = detected?.domain ?: Url(origin).accountHost()
        val compose = platform.composeDefaultsV3 ?: platform.composeDefaults
        return UiInstanceMetadata(
            instance =
                UiInstance(
                    name = detected?.title ?: recommended?.let { resolveText(it.name ?: platform.name) } ?: domain,
                    description =
                        detected?.description ?: recommended?.let { (it.description ?: platform.description)?.let(::resolveText) },
                    iconUrl = detected?.iconUrl,
                    domain = domain,
                    platformId = platformId,
                    bannerUrl = detected?.bannerUrl,
                    usersCount = detected?.usersCount ?: 0,
                    platformDisplayName = metadata.displayName,
                    platformIcon = metadata.icon,
                ),
            rules = persistentMapOf(),
            configuration =
                UiInstanceMetadata.Configuration(
                    registration = UiInstanceMetadata.Configuration.Registration(detected?.registrationEnabled ?: true),
                    statuses =
                        UiInstanceMetadata.Configuration.Statuses(
                            maxCharacters = compose?.text?.maxLength?.toLong() ?: 500,
                            maxMediaAttachments = compose?.media?.maxCount?.toLong() ?: 0,
                        ),
                    mediaAttachment =
                        UiInstanceMetadata.Configuration.MediaAttachment(
                            imageSizeLimit = compose?.media?.maxBytes ?: 0,
                            descriptionLimit = compose?.media?.altTextMaxLength?.toLong() ?: 0,
                            supportedMimeTypes =
                                compose
                                    ?.media
                                    ?.supportedMimeTypes
                                    .orEmpty()
                                    .toImmutableList(),
                        ),
                    poll =
                        UiInstanceMetadata.Configuration.Poll(
                            maxOptions = compose?.poll?.maxOptions?.toLong() ?: 0,
                            maxCharactersPerOption = 0,
                            minExpiration = 0,
                            maxExpiration = 0,
                        ),
                ),
        )
    }

    override fun createHandler(context: LoginContext): LoginMethodHandler {
        if (!platform.allowCustomOrigin) {
            requireAllowedOrigin(context.host.toHttpsOrigin())
        }
        val candidates = platform.loginMethods.filter { it.interaction.toLoginMethodType() == context.methodType }
        val method = candidates.singleOrNull() ?: error("Plugin login method is ambiguous or unavailable: ${context.methodType}")
        return PluginLoginMethodHandlerV1(
            plugin = plugin,
            method = method,
            context = context,
            oauth = oauth,
            oauthCallbacks = oauthCallbacks,
            form = form,
            webCookie = webCookie,
            accountService = accountService,
            coroutineScope = coroutineScope,
            runtimePool = runtimePool,
        )
    }

    private fun requireAllowedOrigin(origin: String) {
        require(platform.allowCustomOrigin || origin.lowercase() in recommendedOriginsByOrigin) {
            "Origin is not allowed for single-site platform: $platformId"
        }
    }

    private fun resolveText(text: PluginTextV1): String {
        val installed = plugin.installed
        return when (val uiText = text.toUiText(installed.pluginId)) {
            is UiText.Raw -> {
                uiText.string
            }

            is UiText.ExternalRef -> {
                runCatching {
                    PluginCatalogBundleV1(
                        pluginId = installed.pluginId,
                        defaultLocale = manifest.defaultLocale,
                        catalogs = installed.catalogs,
                    ).resolve(uiText, Locale.language)
                }.getOrElse { text.fallbackText }
            }

            else -> {
                text.fallbackText
            }
        }
    }

    private fun TimelineManifestV1.toTimelineSpec(): TimelineSpec<TimelineSpec.AccountResourceData> =
        TimelineSpec(
            id = canonicalTimelineSpecId("timeline:$id"),
            title = title.toUiText(manifest.id),
            icon = icon.toUiIcon().asType(),
            serializer = TimelineSpec.AccountResourceData.serializer(),
            targetId = { "${it.accountKey}:$id" },
            loaderFactory =
                TimelineLoaderFactory { data, context ->
                    context.accountServiceFlow(AccountType.Specific(data.accountKey)).map { service ->
                        (service as? PluginNamedTimelineDataSourceV1)?.timeline(id, parameters) ?: notSupported()
                    }
                },
        )

    private fun TimelineManifestV1.toGuestTimelineSpec(): TimelineSpec<TimelineSpec.GuestPluginResourceData> =
        TimelineSpec(
            id = canonicalTimelineSpecId("guest-timeline:$id"),
            title = title.toUiText(manifest.id),
            icon = icon.toUiIcon().asType(),
            serializer = TimelineSpec.GuestPluginResourceData.serializer(),
            targetId = { "${it.platformId}:${it.host}:$id" },
            loaderFactory =
                TimelineLoaderFactory { data, context ->
                    if (data.platformId != platformId || data.host != standaloneGuestHost || data.resourceId != id) {
                        flowOf(notSupported())
                    } else {
                        context.accountServiceFlow(AccountType.GuestPlugin(platformId, data.host)).map { service ->
                            (service as? PluginNamedTimelineDataSourceV1)?.timeline(id, parameters) ?: notSupported()
                        }
                    }
                },
        )

    private fun guestCandidate(timeline: TimelineManifestV1): TimelineCandidate<*>? {
        val host = standaloneGuestHost ?: return null
        val spec = guestSpecs[timeline.id] ?: return null
        val data = TimelineSpec.GuestPluginResourceData(platformId, host, timeline.id)
        val title = timeline.title.toUiText(manifest.id)
        val icon = if (timeline.defaultForNewAccount) metadata.icon else timeline.icon.toUiIcon().asType()
        return when (timeline.display) {
            dev.dimension.flare.feature.plugin.wire.TimelineDisplayV1.List -> spec.candidate(data, title, icon)
            dev.dimension.flare.feature.plugin.wire.TimelineDisplayV1.Grid -> spec.galleryCandidate(data, title, icon)
        }
    }

    private fun canonicalTimelineSpecId(kind: String): String =
        "plugin:${manifest.id}:$platformId:schema${platform.timelineSchemaVersion}:$kind"

    private fun DeepLinkManifestV1.toPlatformDeepLink(accountKey: MicroBlogKey): PlatformDeepLink<PluginDeepLinkArgumentsV1> {
        val origin =
            if (origin ==
                dev.dimension.flare.feature.plugin.abi.PluginAbiV1.ACCOUNT_ORIGIN
            ) {
                "https://${accountKey.host}"
            } else {
                origin
            }
        val captureNames = path.filterIsInstance<DeepLinkPathSegmentV1.Capture>().map(DeepLinkPathSegmentV1.Capture::name)
        val pattern =
            origin +
                path.joinToString(separator = "/", prefix = "/") { segment ->
                    when (segment) {
                        is DeepLinkPathSegmentV1.Literal -> segment.value
                        is DeepLinkPathSegmentV1.Capture -> "{${segment.name}}"
                    }
                }
        return PlatformDeepLink(
            uriPattern = pattern,
            serializer = PluginDeepLinkArgumentsSerializerV1(captureNames),
            matcher = { arguments -> arguments.values.values.all { it.length in 1..MAX_DEEP_LINK_CAPTURE_LENGTH } },
            callback = { arguments ->
                val value = target.value?.render(arguments.values)
                when (target.type) {
                    DeepLinkTargetTypeV1.Profile -> {
                        DeeplinkRoute.Profile.UserNameWithHost(
                            accountType = AccountType.Specific(accountKey),
                            userName = requireNotNull(value),
                            host = accountKey.host,
                        )
                    }

                    DeepLinkTargetTypeV1.Post -> {
                        DeeplinkRoute.Status.Detail(
                            statusKey = MicroBlogKey(requireNotNull(value), accountKey.host),
                            accountType = AccountType.Specific(accountKey),
                        )
                    }

                    DeepLinkTargetTypeV1.Timeline -> {
                        val timelineId = requireNotNull(value)
                        val timeline = requireNotNull(platform.timelines.firstOrNull { it.id == timelineId })
                        val spec = requireNotNull(specs[timelineId])
                        val data = TimelineSpec.AccountResourceData(accountKey, timelineId)
                        val title = timeline.title.toUiText(manifest.id)
                        val icon = timeline.icon.toUiIcon().asType()
                        val candidate =
                            when (timeline.display) {
                                dev.dimension.flare.feature.plugin.wire.TimelineDisplayV1.List -> spec.candidate(data, title, icon)
                                dev.dimension.flare.feature.plugin.wire.TimelineDisplayV1.Grid -> spec.galleryCandidate(data, title, icon)
                            }
                        DeeplinkRoute.Timeline.Source(candidate.toUiTimelineTabItem().loaderKey)
                    }

                    DeepLinkTargetTypeV1.Browser -> {
                        DeeplinkRoute.OpenLinkDirectly(pattern.render(arguments.values))
                    }
                }
            },
        )
    }
}

internal class PluginLoginMethodHandlerV1(
    private val plugin: RunningPluginV1,
    private val method: LoginMethodManifestV1,
    private val context: LoginContext,
    private val oauth: PluginOAuthLoginCoordinatorV1,
    private val oauthCallbacks: PluginOAuthCallbackCoordinatorV1,
    private val form: PluginFormLoginCoordinatorV1,
    private val webCookie: PluginWebCookieLoginCoordinatorV1,
    private val accountService: AccountService,
    private val coroutineScope: CoroutineScope,
    private val runtimePool: PluginRuntimePool,
) : LoginMethodHandler {
    private val values = method.fields.associate { it.id to "" }.toMutableMap()
    private val mutableEffects = MutableSharedFlow<LoginEffect>(extraBufferCapacity = 1)
    private var cookieSession: PluginWebCookieSessionV1? = null
    private val cookieCheckMutex = Mutex()
    private val qrAttempt = MutableStateFlow<Job?>(null)
    private val qrSuccess = MutableStateFlow<LoginSuccessV1?>(null)
    private var oauthFlowId: String? = null
    private val retired = MutableStateFlow(false)
    private val closed = MutableStateFlow(false)
    private val mutableState = MutableStateFlow(state())
    private val removeCleanup =
        plugin.session.onRetire {
            retired.value = true
            closeQr()?.join()
            cookieSession?.close()
            cookieSession = null
            oauthFlowId?.let {
                oauthCallbacks.unregister(it)
                oauth.cancel(it)
            }
            oauthFlowId = null
            values.keys.forEach { values[it] = "" }
            mutableState.value = state(error = "Plugin reloaded. Start login again.")
        }

    override val state: StateFlow<LoginFlowState> = mutableState
    override val effects: Flow<LoginEffect> = mutableEffects

    override fun updateField(
        id: String,
        value: String,
    ) {
        if (id !in values || value.length > 16 * 1_024) return
        values[id] = value
        mutableState.value = state()
    }

    override suspend fun perform(actionId: String) {
        if (retired.value || closed.value) return
        if (method.interaction == LoginInteractionV1.QrCode && actionId == CANCEL_QR_ACTION) {
            val attempt = closeQr()
            attempt?.join()
            if (qrAttempt.value == null && !retired.value && !closed.value) mutableState.value = state()
            return
        }
        if (actionId != LOGIN_ACTION || mutableState.value.loading) return
        if (method.interaction != LoginInteractionV1.QrCode) mutableState.value = state(loading = true)
        try {
            when (method.interaction) {
                LoginInteractionV1.OAuth -> {
                    closeOAuthFlow(cancelPending = true)?.join()
                    when (
                        val result =
                            oauth.begin(
                                plugin = plugin,
                                methodId = method.id,
                                origin = context.host.toHttpsOrigin(),
                                locale = normalizePluginInvocationLocale(Locale.language),
                                expectedAccountId = context.reloginTarget?.accountKey?.id,
                            )
                    ) {
                        is PluginOAuthStartV1.ExternalBrowser -> {
                            oauthFlowId = result.flowId
                            oauthCallbacks.register(result.flowId) { success ->
                                if (oauthFlowId == result.flowId) {
                                    oauthFlowId = null
                                    complete(success)
                                }
                            }
                            mutableEffects.emit(LoginEffect.OpenUrl(result.url))
                            mutableState.value = state()
                        }

                        is PluginOAuthStartV1.Success -> {
                            complete(result.value)
                        }
                    }
                }

                LoginInteractionV1.Password,
                LoginInteractionV1.CredentialImport,
                LoginInteractionV1.Form,
                -> {
                    complete(
                        form.login(
                            plugin = plugin,
                            methodId = method.id,
                            origin = context.host.toHttpsOrigin(),
                            locale = normalizePluginInvocationLocale(Locale.language),
                            values = values,
                            expectedAccountId = context.reloginTarget?.accountKey?.id,
                        ),
                    )
                }

                LoginInteractionV1.WebCookie -> {
                    closeCookieSession()?.join()
                    val session =
                        webCookie.begin(
                            plugin = plugin,
                            methodId = method.id,
                            origin = context.host.toHttpsOrigin(),
                            locale = normalizePluginInvocationLocale(Locale.language),
                            expectedAccountId = context.reloginTarget?.accountKey?.id,
                        )
                    cookieSession = session
                    mutableEffects.emit(
                        LoginEffect.OpenWebCookieLogin(
                            url = session.request.startUrl,
                            probes =
                                session.request.probes.map { probe ->
                                    LoginCookieProbe(
                                        url = probe.url,
                                        names = probe.cookies.map { it.name },
                                    )
                                },
                        ),
                    )
                    mutableState.value = state()
                }

                LoginInteractionV1.QrCode -> {
                    performQr()
                }
            }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            mutableState.value = state(error = error.message ?: "Plugin login failed")
        }
    }

    private suspend fun performQr() =
        coroutineScope {
            val attempt = requireNotNull(currentCoroutineContext()[Job])
            if (!qrAttempt.compareAndSet(null, attempt)) return@coroutineScope
            try {
                if (retired.value || closed.value) return@coroutineScope
                mutableState.value = state(loading = true)
                val success =
                    qrSuccess.value ?: PluginQrLoginV2(
                        runtimePool = runtimePool,
                        plugin = plugin,
                        methodId = method.id,
                        origin = context.host.toHttpsOrigin(),
                        locale = normalizePluginInvocationLocale(Locale.language),
                        expectedAccountId = context.reloginTarget?.accountKey?.id,
                    ).login { content, scanned ->
                        if (attempt.isActive) {
                            mutableState.value =
                                state(qrCode = LoginQrCode(content, method.description?.toUiText(plugin.installed.pluginId), scanned))
                        }
                    }
                attempt.ensureActive()
                if (success == null) {
                    mutableState.value = state(qrCode = LoginQrCode(content = null))
                    return@coroutineScope
                }
                qrSuccess.value = success
                mutableState.value = state(loading = true)
                plugin.session.invoke("login.${method.id}.save") {
                    complete(success, beforeCommit = {
                        attempt.ensureActive()
                        if (closed.value || retired.value) throw CancellationException("QR login was closed")
                    })
                }
            } catch (error: Throwable) {
                if (error is CancellationException) {
                    qrSuccess.value = null
                    throw error
                }
                if (attempt.isActive) {
                    mutableState.value = state(error = error.message ?: "Plugin login failed")
                }
            } finally {
                qrAttempt.compareAndSet(attempt, null)
            }
        }

    private fun closeQr(): Job? {
        val attempt = qrAttempt.value
        attempt?.cancel()
        qrSuccess.value = null
        return attempt
    }

    override suspend fun resume(value: String) {
        if (method.interaction != LoginInteractionV1.OAuth || mutableState.value.loading) return
        val expectedFlowId = oauthFlowId ?: return
        mutableState.value = state(loading = true)
        try {
            require(parsePluginOAuthCallback(value).flowId == expectedFlowId) {
                "OAuth callback belongs to another login flow"
            }
            if (!oauthCallbacks.handle(value, normalizePluginInvocationLocale(Locale.language))) {
                throw IllegalArgumentException("Unsupported OAuth callback")
            }
            if (oauthFlowId != null) mutableState.value = state()
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            mutableState.value = state(error = error.message ?: "Plugin login failed")
        }
    }

    override fun canResume(value: String): Boolean =
        method.interaction == LoginInteractionV1.OAuth &&
            oauthFlowId?.let { expected ->
                runCatching { parsePluginOAuthCallback(value).flowId == expected }.getOrDefault(false)
            } == true

    override suspend fun checkCookies(snapshot: LoginCookieSnapshot): Boolean {
        if (!cookieCheckMutex.tryLock()) return false
        try {
            return checkCookieSession(snapshot)
        } finally {
            cookieCheckMutex.unlock()
        }
    }

    private suspend fun checkCookieSession(snapshot: LoginCookieSnapshot): Boolean {
        val session = cookieSession ?: return false
        return try {
            val result =
                session.check(
                    CookieSnapshotV1(
                        cookies =
                            snapshot.values
                                .map { cookie ->
                                    CookieValueV1(
                                        sourceUrl = cookie.sourceUrl,
                                        name = cookie.name,
                                        value = cookie.value,
                                        attributes =
                                            cookie.attributes
                                                ?.let { attributes ->
                                                    dev.dimension.flare.feature.plugin.wire.CookieAttributesV2(
                                                        attributes.domain,
                                                        attributes.hostOnly,
                                                        attributes.path,
                                                        attributes.expiresAt,
                                                        attributes.session,
                                                        attributes.secure,
                                                        attributes.httpOnly,
                                                        attributes.sameSite,
                                                    )
                                                }.takeIf { plugin.installed.manifest.apiVersion >= 2 },
                                    )
                                }.let { cookies ->
                                    if (plugin.installed.manifest.apiVersion ==
                                        1
                                    ) {
                                        cookies.distinctBy { it.sourceUrl to it.name }
                                    } else {
                                        cookies
                                    }
                                },
                        userAgent = normalizeUserAgent(snapshot.userAgent),
                    ),
                )
            if (result is PluginCookieCheckResultV1.Success) {
                complete(result.value, session)
            } else if (result !is PluginCookieCheckResultV1.Busy) {
                mutableState.value = state()
            }
            result is PluginCookieCheckResultV1.Success
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            mutableState.value = state(error = error.message ?: "Plugin login failed")
            false
        }
    }

    override fun clear() {
        if (retired.value || closed.value) return
        closeQr()
        values.keys.forEach { values[it] = "" }
        closeCookieSession()
        closeOAuthFlow(cancelPending = true)
        mutableState.value = state()
    }

    override fun close() {
        closed.value = true
        removeCleanup()
        closeQr()
        closeCookieSession()
        // Keep the pending flow for unattended completion after its UI is disposed.
        closeOAuthFlow(cancelPending = false)
    }

    private suspend fun complete(
        success: LoginSuccessV1,
        expectedCookieSession: PluginWebCookieSessionV1? = null,
        beforeCommit: () -> Unit = {},
    ) {
        plugin.session.ensureActive()
        val accountKey = MicroBlogKey(success.accountId, Url(success.origin).accountHost())
        context.requireReloginAccount(accountKey)
        accountService.addPluginAccount(plugin, success) {
            beforeCommit()
            if (expectedCookieSession != null) {
                if (cookieSession !== expectedCookieSession) throw CancellationException("Cookie login flow was replaced")
                if (plugin.installed.manifest.apiVersion >= 2) expectedCookieSession.requireActive()
            }
        }
        if (expectedCookieSession != null) {
            expectedCookieSession.close()
            if (cookieSession !== expectedCookieSession) return
            cookieSession = null
        }
        qrSuccess.value = null
        mutableState.value = state()
        context.onSuccess()
    }

    private fun closeCookieSession(): Job? {
        val session = cookieSession ?: return null
        cookieSession = null
        return coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) { withContext(NonCancellable) { session.close() } }
    }

    private fun closeOAuthFlow(cancelPending: Boolean): Job? {
        val flowId = oauthFlowId ?: return null
        oauthFlowId = null
        return coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                if (cancelPending) oauth.cancel(flowId)
                oauthCallbacks.unregister(flowId)
            }
        }
    }

    private fun state(
        loading: Boolean = false,
        error: String? = null,
        qrCode: LoginQrCode? = null,
    ): LoginFlowState =
        LoginFlowState(
            fields =
                method.fields.map { field ->
                    LoginField(
                        id = field.id,
                        type = field.type.toLoginFieldType(),
                        label = field.label.toUiText(plugin.installed.pluginId),
                        placeholder = field.placeholder?.toUiText(plugin.installed.pluginId),
                        value = values[field.id].orEmpty(),
                    )
                },
            actions =
                if (method.interaction == LoginInteractionV1.QrCode) {
                    val title = method.title.toUiText(plugin.installed.pluginId)
                    when {
                        retired.value || closed.value -> {
                            emptyList()
                        }

                        loading -> {
                            listOf(LoginAction(LOGIN_ACTION, title, enabled = false))
                        }

                        qrCode?.content != null -> {
                            listOf(LoginAction(CANCEL_QR_ACTION, UiStrings.Cancel))
                        }

                        qrCode != null -> {
                            listOf(
                                LoginAction(LOGIN_ACTION, UiStrings.QrLoginNewCode),
                                LoginAction(CANCEL_QR_ACTION, UiStrings.Cancel),
                            )
                        }

                        qrSuccess.value != null -> {
                            listOf(
                                LoginAction(LOGIN_ACTION, UiStrings.QrLoginRetrySave),
                                LoginAction(CANCEL_QR_ACTION, UiStrings.Cancel),
                            )
                        }

                        else -> {
                            listOf(LoginAction(LOGIN_ACTION, title))
                        }
                    }
                } else {
                    listOf(
                        LoginAction(
                            id = LOGIN_ACTION,
                            label = UiStrings.Next,
                            enabled =
                                !retired.value && !loading && method.fields.filter { it.required }.all { !values[it.id].isNullOrBlank() },
                        ),
                    )
                },
            loading = loading,
            error = error,
            qrCode = qrCode,
        )
}

private data class PluginDeepLinkArgumentsV1(
    val values: Map<String, String>,
)

private class PluginDeepLinkArgumentsSerializerV1(
    private val names: List<String>,
) : KSerializer<PluginDeepLinkArgumentsV1> {
    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor("PluginDeepLinkArgumentsV1") {
            names.forEach { element<String>(it) }
        }

    override fun deserialize(decoder: Decoder): PluginDeepLinkArgumentsV1 {
        val values = linkedMapOf<String, String>()
        decoder.decodeStructure(descriptor) {
            while (true) {
                val index = decodeElementIndex(descriptor)
                if (index == CompositeDecoder.DECODE_DONE) break
                values[names[index]] = decodeStringElement(descriptor, index)
            }
        }
        require(values.keys.containsAll(names)) { "Deep Link is missing captured values" }
        return PluginDeepLinkArgumentsV1(values)
    }

    override fun serialize(
        encoder: Encoder,
        value: PluginDeepLinkArgumentsV1,
    ) {
        encoder.encodeStructure(descriptor) {
            names.forEachIndexed { index, name -> encodeStringElement(descriptor, index, value.values.getValue(name)) }
        }
    }
}

private fun DetectorResultV1.requireValid(mediaNetwork: Boolean) {
    require(canonicalOrigin.length <= 8_192) { "Detector origin is too long" }
    PluginUrlPolicy.requireOrigin(canonicalOrigin)
    require(software == null || software.length <= 1_024) { "Detector software name is too long" }
    instance?.let {
        require(it.domain.isNotBlank() && it.domain.length <= 253) { "Invalid detected instance domain" }
        require(it.title.length <= 4_096 && (it.description?.length ?: 0) <= 64 * 1_024) { "Detected instance text is too long" }
        listOf(it.iconUrl, it.bannerUrl).filterNotNull().forEach { url ->
            require(mediaNetwork) { "Plugin has no media network permission" }
            PluginUrlPolicy.requireRequestUrl(url, setOf(PluginUrlPolicy.requireOrigin(canonicalOrigin)))
        }
    }
}

private fun LoginInteractionV1.toLoginMethodType(): LoginMethodType =
    when (this) {
        LoginInteractionV1.OAuth -> LoginMethodType.OAuth
        LoginInteractionV1.Password -> LoginMethodType.Password
        LoginInteractionV1.CredentialImport -> LoginMethodType.CredentialImport
        LoginInteractionV1.WebCookie -> LoginMethodType.WebCookie
        LoginInteractionV1.Form -> LoginMethodType.Form
        LoginInteractionV1.QrCode -> LoginMethodType.QrConnect
    }

private fun LoginFieldTypeV1.toLoginFieldType(): LoginFieldType =
    when (this) {
        LoginFieldTypeV1.Text,
        LoginFieldTypeV1.Username,
        -> LoginFieldType.TextInput

        LoginFieldTypeV1.Password,
        LoginFieldTypeV1.Secret,
        -> LoginFieldType.PasswordInput

        LoginFieldTypeV1.Otp -> LoginFieldType.OtpInput
    }

private fun String.toHttpsOrigin(): String =
    PluginUrlPolicy.requireOrigin(
        trim()
            .let { if (it.startsWith("https://", ignoreCase = true)) it else "https://$it" },
    )

private fun String.render(values: Map<String, String>): String =
    DEEP_LINK_CAPTURE.replace(this) { match -> values.getValue(match.groupValues[1]) }

private val DEEP_LINK_CAPTURE = Regex("\\{([A-Za-z][A-Za-z0-9_.-]{0,127})\\}")
private const val LOGIN_ACTION = "login"
private const val CANCEL_QR_ACTION = "cancel"
private const val MAX_DEEP_LINK_CAPTURE_LENGTH = 4_096
