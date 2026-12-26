package dev.dimension.flare.feature.plugin.manifest

import dev.dimension.flare.feature.plugin.abi.PluginAbiV1
import dev.dimension.flare.feature.plugin.wire.requireValid
import dev.dimension.flare.feature.plugin.wire.withLegacyComposeTypes
import kotlinx.datetime.TimeZoneContext
import kotlin.native.HiddenFromObjC

@HiddenFromObjC
public data class ManifestValidationV1(
    val errors: List<ManifestIssueV1>,
    val warnings: List<ManifestIssueV1>,
) {
    public val isValid: Boolean
        get() = errors.isEmpty()

    public fun requireValid() {
        require(isValid) { errors.joinToString(separator = "; ") { "${it.path}: ${it.message}" } }
    }
}

@HiddenFromObjC
public data class ManifestIssueV1(
    val code: String,
    val path: String,
    val message: String,
)

@HiddenFromObjC
public fun PluginManifestV1.validate(methodTable: PluginMethodTableV1? = null): ManifestValidationV1 {
    val errors = mutableListOf<ManifestIssueV1>()
    val warnings = mutableListOf<ManifestIssueV1>()

    fun check(
        condition: Boolean,
        code: String,
        path: String,
        message: String,
    ) {
        if (!condition) errors += ManifestIssueV1(code, path, message)
    }

    check(schemaVersion == PluginAbiV1.MANIFEST_SCHEMA_VERSION, "manifest.schema", "schemaVersion", "Unsupported schema")
    check(apiVersion in PluginAbiV1.supportedApiVersions, "manifest.api", "apiVersion", "Unsupported API version")
    check(PLUGIN_ID.matches(id), "manifest.id", "id", "Invalid plugin ID")
    check(PLUGIN_SEMVER.matches(version), "manifest.version", "version", "Invalid semantic version")
    check(isValidLocaleTag(defaultLocale), "manifest.locale", "defaultLocale", "Invalid default locale")
    validateText(name, "name", errors)
    description?.let { validateText(it, "description", errors) }

    check(
        platform != null || translation != null || settings != null || platformExtension != null || timelineProcessor != null,
        "manifest.empty",
        "manifest",
        "Plugin must provide a capability or settings page",
    )
    check(permissions.authOrigins.size <= 16, "permission.count", "permissions.authOrigins", "Too many auth origins")
    permissions.authOrigins.forEachIndexed { index, origin ->
        check(origin.isExactHttpsOrigin(), "permission.origin", "permissions.authOrigins[$index]", "Auth origin must be exact HTTPS origin")
    }
    check(permissions.httpOrigins.size <= 16, "permission.count", "permissions.httpOrigins", "Too many HTTP origins")
    permissions.httpOrigins.forEachIndexed { index, origin ->
        check(origin.isExactHttpsOrigin(), "permission.origin", "permissions.httpOrigins[$index]", "HTTP origin must be exact HTTPS origin")
    }

    check(
        (translation == null && settings == null && platformExtension == null && timelineProcessor == null) || apiVersion >= 2,
        "manifest.features",
        "apiVersion",
        "Translation, settings, platform extensions and timeline processors require Host API v2",
    )
    translation?.let {
        check(it.apiVersion == 1, "translation.version", "translation.apiVersion", "Unsupported translation interface")
        val namespaces = it.cache.storageNamespaces
        check(
            namespaces == null ||
                (
                    namespaces.size <= 64 && namespaces.distinct().size == namespaces.size &&
                        namespaces.all(String::isValidStorageNamespace)
                ),
            "translation.cache",
            "translation.cache.storageNamespaces",
            "Invalid storage dependencies",
        )
    }
    timelineProcessor?.let { processor ->
        check(
            processor.apiVersion == 1,
            "timelineProcessor.version",
            "timelineProcessor.apiVersion",
            "Unsupported timeline processor interface",
        )
        check(
            processor.maxBatchSize in 1..50,
            "timelineProcessor.batchSize",
            "timelineProcessor.maxBatchSize",
            "Batch size must be between 1 and 50",
        )
        processor.filter?.let { filter ->
            check(
                filter.containsAny.size <= 32,
                "timelineProcessor.filter.containsAny",
                "timelineProcessor.filter.containsAny",
                "Too many containsAny filters",
            )
            filter.containsAny.forEachIndexed { index, needle ->
                check(
                    needle.isNotBlank() &&
                        runCatching { needle.encodeToByteArray(throwOnInvalidSequence = true).size <= 256 }.getOrDefault(false),
                    "timelineProcessor.filter.containsAny",
                    "timelineProcessor.filter.containsAny[$index]",
                    "Filter needle must be non-blank and at most 256 UTF-8 bytes",
                )
            }
            filter.regex?.let { pattern ->
                check(
                    pattern.isNotBlank() && pattern.length <= 512 && compileTimelineFilterRegex(pattern) != null,
                    "timelineProcessor.filter.regex",
                    "timelineProcessor.filter.regex",
                    "Filter regex must be a valid pattern of at most 512 characters",
                )
            }
            check(
                filter.linkHosts.size <= 32,
                "timelineProcessor.filter.linkHosts",
                "timelineProcessor.filter.linkHosts",
                "Too many link host filters",
            )
            filter.linkHosts.forEachIndexed { index, host ->
                check(
                    host.isCanonicalLowercaseHost(),
                    "timelineProcessor.filter.linkHost",
                    "timelineProcessor.filter.linkHosts[$index]",
                    "Filter link host must be a canonical lowercase hostname",
                )
            }
        }
        val namespaces = processor.cache.storageNamespaces
        check(
            namespaces == null ||
                (
                    namespaces.size <= 16 && namespaces.distinct().size == namespaces.size &&
                        namespaces.all(String::isValidStorageNamespace)
                ),
            "timelineProcessor.cache",
            "timelineProcessor.cache.storageNamespaces",
            "Invalid storage dependencies",
        )
    }
    settings?.let {
        check(it.bridgeVersion == 1, "settings.version", "settings.bridgeVersion", "Unsupported settings bridge")
        check(
            isPluginSettingsPath(it.entry) && it.entry.endsWith(".html"),
            "settings.entry",
            "settings.entry",
            "Settings entry must be a packaged HTML file under settings/",
        )
    }
    platformExtension?.let { extension ->
        check(extension.apiVersion == 1, "extension.version", "platformExtension.apiVersion", "Unsupported extension interface")
        check(extension.targets.size in 1..8, "extension.targets", "platformExtension.targets", "Expected 1 to 8 targets")
        check(
            extension.targets
                .map { it.platformId.lowercase() }
                .distinct()
                .size == extension.targets.size,
            "extension.targets",
            "platformExtension.targets",
            "Duplicate platform targets",
        )
        extension.targets.forEachIndexed { index, target ->
            val path = "platformExtension.targets[$index]"
            check(ID.matches(target.platformId), "extension.platform", "$path.platformId", "Invalid platform ID")
            check(target.authOrigins.size in 1..16, "extension.origins", "$path.authOrigins", "Expected 1 to 16 origins")
            target.authOrigins.forEach { origin ->
                check(
                    origin == PluginAbiV1.ACCOUNT_ORIGIN || origin.isExactHttpsOrigin(),
                    "extension.origin",
                    "$path.authOrigins",
                    "Expected an exact HTTPS origin or account origin",
                )
            }
        }
        check(extension.actions.size in 1..16, "extension.actions", "platformExtension.actions", "Expected 1 to 16 actions")
        validateUniqueIds(extension.actions.map { it.id }, "platformExtension.actions", errors)
        extension.actions.forEachIndexed { index, action ->
            val path = "platformExtension.actions[$index]"
            check(
                action.platformIds.size <= 8 &&
                    action.platformIds.all { id ->
                        extension.targets.any { it.platformId == id }
                    },
                "extension.action.platforms",
                "$path.platformIds",
                "Action platforms must be declared targets",
            )
            check(
                Regex("[A-Za-z][A-Za-z0-9_]{0,63}").matches(action.id) && action.id !in setOf("constructor", "prototype", "__proto__"),
                "extension.action",
                "$path.id",
                "Invalid action ID",
            )
            validateText(action.title, "$path.title", errors)
            action.description?.let { validateText(it, "$path.description", errors) }
            check(
                action.dailyTimeZone == null || runCatching { TimeZoneContext.System.get(action.dailyTimeZone) }.isSuccess,
                "extension.timezone",
                "$path.dailyTimeZone",
                "Invalid timezone",
            )
        }
    }
    platform?.let { platform ->
        check(PLATFORM_ID.matches(platform.id), "platform.id", "platform.id", "Invalid platform ID")
        validateText(platform.name, "platform.name", errors)
        platform.description?.let { validateText(it, "platform.description", errors) }
        check(
            platform.credentialSchemaVersion in 1..1_000_000,
            "platform.credentialSchema",
            "platform.credentialSchemaVersion",
            "Invalid credential schema version",
        )
        check(
            platform.timelineSchemaVersion in 1..1_000_000,
            "platform.timelineSchema",
            "platform.timelineSchemaVersion",
            "Invalid timeline schema version",
        )
        platform.detector?.let {
            check(it.priority in -10_000..10_000, "detector.priority", "platform.detector.priority", "Invalid detector priority")
        }
        if (platform.recommendedOrigins.isNotEmpty() || !platform.allowCustomOrigin) {
            check(
                apiVersion >= 2,
                "recommendedOrigins.version",
                if (platform.recommendedOrigins.isNotEmpty()) "platform.recommendedOrigins" else "platform.allowCustomOrigin",
                "Recommended origins and single-site origin restrictions require Host API v2",
            )
        }
        if (platform.mediaLayout != null) {
            check(
                apiVersion >= 2,
                "mediaLayout.version",
                "platform.mediaLayout",
                "Default media layout requires Host API v2",
            )
        }
        if (platform.showGalleryContent != null) {
            check(
                apiVersion >= 2,
                "showGalleryContent.version",
                "platform.showGalleryContent",
                "Default gallery content visibility requires Host API v2",
            )
        }
        check(
            platform.recommendedOrigins.size <= 8,
            "recommendedOrigins.count",
            "platform.recommendedOrigins",
            "Too many recommended origins",
        )
        if (!platform.allowCustomOrigin) {
            check(
                platform.recommendedOrigins.isNotEmpty(),
                "recommendedOrigins.required",
                "platform.recommendedOrigins",
                "Single-site platforms must declare at least one recommended origin",
            )
        }
        val seenRecommendedOrigins = mutableSetOf<String>()
        platform.recommendedOrigins.forEachIndexed { index, item ->
            val path = "platform.recommendedOrigins[$index]"
            check(
                item.origin.isExactHttpsOrigin(),
                "recommendedOrigins.origin",
                "$path.origin",
                "Recommended origin must be exact HTTPS origin",
            )
            check(
                seenRecommendedOrigins.add(item.origin.lowercase()),
                "recommendedOrigins.duplicate",
                "$path.origin",
                "Duplicate recommended origin",
            )
            item.name?.let { validateText(it, "$path.name", errors) }
            item.description?.let { validateText(it, "$path.description", errors) }
        }
        platform.guest?.let { guest ->
            if (!guest.enabled) {
                check(
                    guest.origin == null,
                    "guest.origin.disabled",
                    "platform.guest.origin",
                    "Disabled guest config cannot declare an origin",
                )
            }
            guest.origin?.let { origin ->
                check(apiVersion >= 2, "guest.origin.version", "platform.guest.origin", "Standalone guest origin requires Host API v2")
                check(origin.isExactHttpsOrigin(), "guest.origin", "platform.guest.origin", "Guest origin must be exact HTTPS origin")
                if (!platform.allowCustomOrigin && guest.enabled) {
                    check(
                        platform.recommendedOrigins.any { it.origin.equals(origin, ignoreCase = true) },
                        "guest.origin.unrecommended",
                        "platform.guest.origin",
                        "Standalone guest origin must be listed in recommendedOrigins when custom origins are disallowed",
                    )
                }
            }
        }

        check(platform.capabilities.size <= 32, "capability.count", "platform.capabilities", "Too many capabilities")
        platform.capabilities.forEach { (capabilityId, declaration) ->
            val path = "platform.capabilities.$capabilityId"
            check(
                capabilityId != PluginAbiV1.Capabilities.TIMELINE_PAGE || apiVersion >= 2,
                "capability.version",
                path,
                "Timeline pages require plugin API v2",
            )
            check(
                capabilityId != PluginAbiV1.Capabilities.MANGA || apiVersion >= 2,
                "capability.version",
                path,
                "Manga capability requires plugin API v2",
            )
            check(
                capabilityId != PluginAbiV1.Capabilities.SESSION_CHALLENGE || apiVersion >= 2,
                "capability.version",
                path,
                "Session challenge requires plugin API v2",
            )
            check(
                capabilityId != PluginAbiV1.Capabilities.ACCOUNT_EDIT || apiVersion >= 2,
                "capability.version",
                path,
                "Account editing requires plugin API v2",
            )
            check(CAPABILITY_ID.matches(capabilityId), "capability.id", path, "Invalid capability ID")
            val knownOperations = PluginAbiV1.knownCapabilityOperations[capabilityId] ?: return@forEach
            check(declaration.operations.size <= 32, "capability.operations", path, "Too many operations")
            if (declaration.operations.isNotEmpty() && declaration.operations.keys.none { it in knownOperations }) return@forEach
            if (capabilityId == PluginAbiV1.Capabilities.ACCOUNT_HTTP) {
                check(apiVersion >= 2, "capability.version", path, "Account HTTP requires plugin API v2")
                check(
                    declaration.authOrigins.size in 1..16,
                    "capability.auth.origins",
                    "$path.authOrigins",
                    "Expected 1 to 16 authentication origins",
                )
                declaration.authOrigins.forEach { origin ->
                    check(
                        origin == PluginAbiV1.ACCOUNT_ORIGIN || origin.isExactHttpsOrigin(),
                        "capability.auth.origin",
                        "$path.authOrigins",
                        "Expected an exact HTTPS origin or account origin",
                    )
                }
            } else {
                check(
                    declaration.authOrigins.isEmpty(),
                    "capability.config",
                    "$path.authOrigins",
                    "Authentication origins are only valid for account HTTP",
                )
            }
            if (capabilityId == PluginAbiV1.Capabilities.SESSION_CHALLENGE) {
                validateCookieProbes(declaration.challengeProbes, "$path.challengeProbes", permissions, errors)
            } else {
                check(
                    declaration.challengeProbes.isEmpty(),
                    "capability.config",
                    "$path.challengeProbes",
                    "Challenge probes are only valid for session challenge",
                )
            }
            check(declaration.operations.isNotEmpty(), "capability.empty", path, "Capability has no operations")
            val operations = declaration.operations.keys
            val allowsPostMutateOnly =
                apiVersion >= 2 &&
                    capabilityId == PluginAbiV1.Capabilities.POST &&
                    operations.intersect(knownOperations) == setOf("mutate")
            check(
                allowsPostMutateOnly || operations.containsAll(PluginAbiV1.requiredCapabilityOperations.getValue(capabilityId)),
                "capability.incomplete",
                path,
                "Capability is missing operations required by the Host interface",
            )
            if (capabilityId == PluginAbiV1.Capabilities.POST) {
                check(
                    apiVersion >= 2 || operations.none { it in PluginAbiV1.postContextTabOperations },
                    "capability.version",
                    path,
                    "Post context tabs require plugin API v2",
                )
                check(
                    PluginAbiV1.hasPairedPostContextTabOperations(operations),
                    "capability.incomplete",
                    path,
                    "Post context tabs require both contextTabs and contextPage",
                )
            }
            if (capabilityId == PluginAbiV1.Capabilities.SEARCH) {
                check(
                    apiVersion >= 2 || operations.none { it in PluginAbiV1.searchV2Operations },
                    "capability.version",
                    path,
                    "Search tabs, searchPage, and suggest require plugin API v2",
                )
            }
            if (capabilityId == PluginAbiV1.Capabilities.MANGA) {
                check(
                    permissions.mediaNetwork,
                    "capability.permission",
                    path,
                    "Manga capability requires permissions.mediaNetwork",
                )
                listOf("detail", "pages", "pageImage").forEach { operation ->
                    check(
                        declaration.operations[operation]?.directions.isNullOrEmpty(),
                        "capability.directions",
                        "$path.$operation.directions",
                        "Non-paging manga operations cannot declare directions",
                    )
                }
            }
            declaration.operations.forEach { (operation, config) ->
                if (operation in knownOperations) {
                    check(config.directions.size <= 3, "capability.directions", "$path.$operation.directions", "Invalid paging directions")
                }
            }
            when (capabilityId) {
                PluginAbiV1.Capabilities.NOTIFICATION -> {
                    check(
                        "page" !in declaration.operations || declaration.notificationFilters.isNotEmpty(),
                        "notification.filters",
                        "$path.notificationFilters",
                        "Notification page requires at least one static filter",
                    )
                    check(
                        declaration.relationActions.isEmpty(),
                        "capability.config",
                        "$path.relationActions",
                        "Relation actions are only valid for the relation capability",
                    )
                }

                PluginAbiV1.Capabilities.RELATION -> {
                    check(
                        declaration.relationActions.isNotEmpty(),
                        "relation.actions",
                        "$path.relationActions",
                        "Relation capability requires at least one static action",
                    )
                    check(
                        declaration.notificationFilters.isEmpty(),
                        "capability.config",
                        "$path.notificationFilters",
                        "Notification filters are only valid for the notification capability",
                    )
                }

                else -> {
                    check(
                        declaration.notificationFilters.isEmpty() && declaration.relationActions.isEmpty(),
                        "capability.config",
                        path,
                        "Capability-specific configuration is not valid here",
                    )
                }
            }
        }

        validateUniqueIds(platform.timelines.map(TimelineManifestV1::id), "platform.timelines", errors)
        platform.timelines.forEachIndexed { index, timeline ->
            val path = "platform.timelines[$index]"
            check(ID.matches(timeline.id), "timeline.id", "$path.id", "Invalid timeline ID")
            validateText(timeline.title, "$path.title", errors)
            validateParameters(timeline.parameters, "$path.parameters", errors)
        }
        if (platform.timelines.isNotEmpty()) {
            check(
                platform.hasOperation(PluginAbiV1.Capabilities.TIMELINE, "page"),
                "timeline.capability",
                "platform.timelines",
                "Timeline page operation is required",
            )
            check(
                platform.timelines.any(TimelineManifestV1::defaultForNewAccount),
                "timeline.default",
                "platform.timelines",
                "At least one timeline must be a default for new accounts",
            )
        } else if (platform.hasOperation(PluginAbiV1.Capabilities.TIMELINE, "page")) {
            check(false, "timeline.missing", "platform.timelines", "Timeline capability requires a declared timeline")
        }
        if (PluginAbiV1.Capabilities.ACCOUNT_EDIT in platform.capabilities) {
            check(
                platform.hasOperation(PluginAbiV1.Capabilities.PROFILE, "byId") &&
                    platform.hasOperation(PluginAbiV1.Capabilities.PROFILE, "byHandle"),
                "accountEdit.profile",
                "platform.capabilities.${PluginAbiV1.Capabilities.ACCOUNT_EDIT}",
                "Account editing requires the profile capability",
            )
        }
        if (platform.hasOperation(PluginAbiV1.Capabilities.TAB_CATALOG, "page")) {
            check(
                platform.hasOperation(PluginAbiV1.Capabilities.TIMELINE, "page"),
                "tabCatalog.timeline",
                "platform.capabilities.${PluginAbiV1.Capabilities.TAB_CATALOG}",
                "Tab catalog requires the timeline page operation",
            )
        }

        validateUniqueIds(platform.profileTabs.map(ProfileTabManifestV1::id), "platform.profileTabs", errors)
        platform.profileTabs.forEachIndexed { index, tab ->
            val path = "platform.profileTabs[$index]"
            check(ID.matches(tab.id), "profileTab.id", "$path.id", "Invalid profile tab ID")
            validateText(tab.title, "$path.title", errors)
            validateParameters(tab.parameters, "$path.parameters", errors)
        }
        if (platform.profileTabs.isNotEmpty()) {
            check(
                platform.hasOperation(PluginAbiV1.Capabilities.PROFILE, "timeline"),
                "profileTab.capability",
                "platform.profileTabs",
                "Profile timeline operation is required",
            )
        }

        val hasSearchPage = platform.hasOperation(PluginAbiV1.Capabilities.SEARCH, "searchPage")
        if (platform.searchTabs.isNotEmpty()) {
            check(
                apiVersion >= 2,
                "searchTab.version",
                "platform.searchTabs",
                "Search tabs require Host API v2",
            )
        }
        check(
            platform.searchTabs.isNotEmpty() == hasSearchPage,
            "searchTab.capability",
            "platform.searchTabs",
            "Search tabs and searchPage operation must be declared together",
        )
        check(
            platform.searchTabs.size <= 16,
            "searchTab.count",
            "platform.searchTabs",
            "Too many search tabs",
        )
        validateUniqueIds(platform.searchTabs.map(SearchTabManifestV1::id), "platform.searchTabs", errors)
        platform.searchTabs.forEachIndexed { index, tab ->
            val path = "platform.searchTabs[$index]"
            check(ID.matches(tab.id), "searchTab.id", "$path.id", "Invalid search tab ID")
            validateText(tab.title, "$path.title", errors)
            validateParameters(tab.parameters, "$path.parameters", errors)
            tab.filter?.let { filter ->
                val filterPath = "$path.filter"
                check(
                    filter.options.size in 1..32,
                    "searchTab.filter.options",
                    "$filterPath.options",
                    "Invalid number of search tab filter options",
                )
                validateUniqueIds(filter.options.map(SearchTabFilterOptionManifestV1::id), "$filterPath.options", errors)
                filter.options.forEachIndexed { optionIndex, option ->
                    val optionPath = "$filterPath.options[$optionIndex]"
                    check(ID.matches(option.id), "searchTab.filter.option.id", "$optionPath.id", "Invalid search tab filter option ID")
                    validateText(option.title, "$optionPath.title", errors)
                }
                check(
                    filter.options.any { it.id == filter.defaultOptionId },
                    "searchTab.filter.default",
                    "$filterPath.defaultOptionId",
                    "Default search tab filter option must reference a declared option",
                )
            }
        }

        validateUniqueIds(platform.loginMethods.map(LoginMethodManifestV1::id), "platform.loginMethods", errors)
        platform.loginMethods
            .groupBy(LoginMethodManifestV1::interaction)
            .filterValues { it.size > 1 }
            .forEach { (interaction, methods) ->
                errors +=
                    ManifestIssueV1(
                        code = "login.interaction.duplicate",
                        path = "platform.loginMethods",
                        message =
                            "Only one $interaction login method is supported; found " +
                                methods.joinToString { it.id },
                    )
            }
        platform.loginMethods.forEachIndexed { index, method ->
            check(
                method.interaction != LoginInteractionV1.QrCode || apiVersion >= 2,
                "login.qr.version",
                "platform.loginMethods[$index].interaction",
                "QR login requires Host API v2",
            )
            validateLogin(method, index, permissions, errors)
        }
        check(platform.deepLinks.size <= 64, "deepLink.count", "platform.deepLinks", "Too many Deep Link rules")
        val timelineIds = platform.timelines.mapTo(hashSetOf(), TimelineManifestV1::id)
        platform.deepLinks.forEachIndexed { index, rule -> validateDeepLink(rule, index, permissions, timelineIds, errors) }
        listOf(
            Triple(
                "platform.composeDefaults",
                if (platform.hasOperation(PluginAbiV1.Capabilities.COMPOSE, "publish")) {
                    PluginAbiV1.Capabilities.COMPOSE
                } else {
                    PluginAbiV1.Capabilities.COMPOSE_V1
                },
                platform.composeDefaults,
            ),
            Triple("platform.composeDefaultsV3", PluginAbiV1.Capabilities.COMPOSE_V3, platform.composeDefaultsV3),
        ).forEach { (path, capability, config) ->
            val publishes = platform.hasOperation(capability, "publish")
            if (config != null) {
                val extended = capability == PluginAbiV1.Capabilities.COMPOSE_V3
                runCatching {
                    requireNotNull(config.withLegacyComposeTypes(capability == PluginAbiV1.Capabilities.COMPOSE_V1))
                        .requireValid(allowExtendedVisibility = extended)
                    require(!extended || config.visibility != null) { "compose/v3 requires explicit visibility defaults" }
                }.onFailure { error ->
                    errors += ManifestIssueV1("compose.config", path, error.message ?: "Invalid Compose config")
                }
                check(publishes, "compose.capability", path, "Compose publish operation is required")
            }
            if (publishes) {
                check(config != null, "compose.defaults", path, "Compose publish requires conservative manifest defaults")
            }
        }
        if (platform.hasOperation(PluginAbiV1.Capabilities.COMPOSE_V3, "publish") &&
            platform.hasOperation(PluginAbiV1.Capabilities.COMPOSE, "publish")
        ) {
            check(
                platform.composeDefaults?.visibility != null,
                "compose.config",
                "platform.composeDefaults.visibility",
                "Legacy compose alongside compose/v3 requires explicit visibility defaults",
            )
        }
    }

    methodTable?.let { table ->
        check(table.apiVersion == apiVersion, "methods.api", "methodTable.apiVersion", "Method table API mismatch")
        requiredMethods().forEach { method ->
            check(method in table.methods, "methods.missing", "methodTable.methods", "Missing method $method")
        }
        table.methods.forEach { method ->
            check(METHOD_PATH.matches(method), "methods.path", "methodTable.methods", "Invalid method path $method")
        }
    }

    return ManifestValidationV1(errors = errors, warnings = warnings)
}

internal const val TIMELINE_PROCESS_BATCH_METHOD = "timelineProcessor.processBatch"

@HiddenFromObjC
public fun PluginManifestV1.requiredMethods(): Set<String> =
    buildSet {
        platform?.let { platform ->
            if (platform.detector != null) add("detector.detect")
            platform.loginMethods.forEach { method ->
                add("login.${method.id}.begin")
                when (method.interaction) {
                    LoginInteractionV1.OAuth -> {
                        add("login.${method.id}.resume")
                    }

                    LoginInteractionV1.WebCookie -> {
                        add("login.${method.id}.check")
                    }

                    LoginInteractionV1.QrCode -> {
                        add("login.${method.id}.poll")
                    }

                    LoginInteractionV1.Password,
                    LoginInteractionV1.CredentialImport,
                    LoginInteractionV1.Form,
                    -> {}
                }
            }
            platform.capabilities.forEach { (capability, declaration) ->
                declaration.operations.keys.mapNotNullTo(this) { operation -> PluginAbiV1.capabilityMethod(capability, operation) }
            }
        }
        if (translation != null) {
            add("translation.translateDocumentJson")
            add("translation.translateBatchDocumentJson")
        }
        platformExtension?.actions?.forEach { add("platformExtension.actions.${it.id}") }
        if (timelineProcessor != null) {
            add(TIMELINE_PROCESS_BATCH_METHOD)
        }
    }

private fun validateLogin(
    method: LoginMethodManifestV1,
    index: Int,
    permissions: PluginPermissionsV1,
    errors: MutableList<ManifestIssueV1>,
) {
    val path = "platform.loginMethods[$index]"
    addErrorUnless(ID.matches(method.id), errors, "login.id", "$path.id", "Invalid login method ID")
    validateText(method.title, "$path.title", errors)
    method.description?.let { validateText(it, "$path.description", errors) }
    validateUniqueIds(method.fields.map(LoginFieldManifestV1::id), "$path.fields", errors)
    method.fields.forEachIndexed { fieldIndex, field ->
        val fieldPath = "$path.fields[$fieldIndex]"
        addErrorUnless(ID.matches(field.id), errors, "login.field.id", "$fieldPath.id", "Invalid field ID")
        validateText(field.label, "$fieldPath.label", errors)
        field.placeholder?.let { validateText(it, "$fieldPath.placeholder", errors) }
    }
    when (method.interaction) {
        LoginInteractionV1.OAuth -> {
            addErrorUnless(method.fields.isEmpty(), errors, "login.oauth.fields", "$path.fields", "OAuth cannot declare form fields")
            addErrorUnless(method.cookie == null, errors, "login.oauth.cookie", "$path.cookie", "OAuth cannot declare Cookie probes")
        }

        LoginInteractionV1.WebCookie -> {
            addErrorUnless(method.fields.isEmpty(), errors, "login.cookie.fields", "$path.fields", "WebCookie cannot declare form fields")
            val cookie = method.cookie
            addErrorUnless(cookie != null, errors, "login.cookie.config", "$path.cookie", "WebCookie requires Cookie configuration")
            cookie?.let { validateCookie(it, path, permissions, errors) }
        }

        LoginInteractionV1.QrCode -> {
            addErrorUnless(method.fields.isEmpty(), errors, "login.qr.fields", "$path.fields", "QR login cannot declare form fields")
            addErrorUnless(method.cookie == null, errors, "login.qr.cookie", "$path.cookie", "QR login cannot declare Cookie probes")
        }

        LoginInteractionV1.Password,
        LoginInteractionV1.CredentialImport,
        LoginInteractionV1.Form,
        -> {
            addErrorUnless(method.fields.isNotEmpty(), errors, "login.fields", "$path.fields", "Login method requires fields")
            addErrorUnless(
                method.cookie == null,
                errors,
                "login.cookie.unexpected",
                "$path.cookie",
                "Only WebCookie may declare Cookie probes",
            )
        }
    }
}

private fun validateCookie(
    cookie: WebCookieManifestV1,
    parentPath: String,
    permissions: PluginPermissionsV1,
    errors: MutableList<ManifestIssueV1>,
) {
    addErrorUnless(
        cookie.startUrl.isHttpsUrl(),
        errors,
        "cookie.startUrl",
        "$parentPath.cookie.startUrl",
        "Cookie start URL must use HTTPS",
    )
    val startOrigin = cookie.startUrl.approvedOriginOrNull()
    addErrorUnless(
        startOrigin == PluginAbiV1.ACCOUNT_ORIGIN || startOrigin in permissions.authOrigins,
        errors,
        "cookie.startUrl.origin",
        "$parentPath.cookie.startUrl",
        "Cookie start URL origin is not approved",
    )
    validateCookieProbes(cookie.probes, "$parentPath.cookie.probes", permissions, errors)
}

private fun validateCookieProbes(
    probes: List<CookieProbeManifestV1>,
    probesPath: String,
    permissions: PluginPermissionsV1,
    errors: MutableList<ManifestIssueV1>,
) {
    addErrorUnless(
        probes.isNotEmpty() && probes.size <= 16,
        errors,
        "cookie.probes",
        probesPath,
        "Invalid Cookie probe count",
    )
    probes.forEachIndexed { index, probe ->
        val path = "$probesPath[$index]"
        addErrorUnless(probe.url.isHttpsUrl(), errors, "cookie.probe.url", "$path.url", "Cookie probe URL must use HTTPS")
        val origin = probe.url.approvedOriginOrNull()
        addErrorUnless(
            origin == PluginAbiV1.ACCOUNT_ORIGIN || origin in permissions.authOrigins,
            errors,
            "cookie.probe.origin",
            "$path.url",
            "Cookie probe origin is not approved",
        )
        addErrorUnless(
            probe.cookies.isNotEmpty() && probe.cookies.size <= 32,
            errors,
            "cookie.names",
            "$path.cookies",
            "Invalid Cookie requirement count",
        )
        addErrorUnless(
            probe.cookies
                .map {
                    it.name.lowercase()
                }.distinct()
                .size == probe.cookies.size,
            errors,
            "cookie.names.duplicate",
            "$path.cookies",
            "Duplicate Cookie name",
        )
        probe.cookies.forEachIndexed { cookieIndex, requirement ->
            addErrorUnless(
                COOKIE_NAME.matches(requirement.name),
                errors,
                "cookie.name",
                "$path.cookies[$cookieIndex].name",
                "Invalid Cookie name",
            )
        }
    }
}

private fun validateDeepLink(
    rule: DeepLinkManifestV1,
    index: Int,
    permissions: PluginPermissionsV1,
    timelineIds: Set<String>,
    errors: MutableList<ManifestIssueV1>,
) {
    val path = "platform.deepLinks[$index]"
    addErrorUnless(
        rule.origin == PluginAbiV1.ACCOUNT_ORIGIN || rule.origin in permissions.authOrigins,
        errors,
        "deepLink.origin",
        "$path.origin",
        "Deep Link origin is not approved",
    )
    addErrorUnless(rule.path.isNotEmpty() && rule.path.size <= 32, errors, "deepLink.path", "$path.path", "Invalid Deep Link path")
    val captures = mutableSetOf<String>()
    rule.path.forEachIndexed { segmentIndex, segment ->
        when (segment) {
            is DeepLinkPathSegmentV1.Literal -> {
                addErrorUnless(
                    PATH_SEGMENT.matches(segment.value),
                    errors,
                    "deepLink.literal",
                    "$path.path[$segmentIndex]",
                    "Invalid literal segment",
                )
            }

            is DeepLinkPathSegmentV1.Capture -> {
                addErrorUnless(ID.matches(segment.name), errors, "deepLink.capture", "$path.path[$segmentIndex]", "Invalid capture name")
                addErrorUnless(
                    captures.add(segment.name),
                    errors,
                    "deepLink.capture.duplicate",
                    "$path.path[$segmentIndex]",
                    "Duplicate capture name",
                )
            }
        }
    }
    val value = rule.target.value
    when (rule.target.type) {
        DeepLinkTargetTypeV1.Profile,
        DeepLinkTargetTypeV1.Post,
        -> {
            addErrorUnless(
                value != null && value.referencesOnly(captures),
                errors,
                "deepLink.target",
                "$path.target.value",
                "Entity target must reference captured values",
            )
        }

        DeepLinkTargetTypeV1.Timeline -> {
            addErrorUnless(
                value != null && value in timelineIds,
                errors,
                "deepLink.timeline",
                "$path.target.value",
                "Timeline target must reference a declared timeline",
            )
        }

        DeepLinkTargetTypeV1.Browser -> {
            addErrorUnless(
                value == null,
                errors,
                "deepLink.browser",
                "$path.target.value",
                "Browser target does not accept a value",
            )
        }
    }
}

private fun validateText(
    text: PluginTextV1,
    path: String,
    errors: MutableList<ManifestIssueV1>,
) {
    runCatching { text.requireValid(path) }.onFailure {
        errors += ManifestIssueV1("text.invalid", path, it.message ?: "Invalid text")
    }
}

private fun validateUniqueIds(
    ids: List<String>,
    path: String,
    errors: MutableList<ManifestIssueV1>,
) {
    addErrorUnless(ids.distinct().size == ids.size, errors, "id.duplicate", path, "Duplicate ID")
}

private fun validateParameters(
    parameters: Map<String, String>,
    path: String,
    errors: MutableList<ManifestIssueV1>,
) {
    addErrorUnless(parameters.size <= 32, errors, "parameters.count", path, "Too many parameters")
    addErrorUnless(
        parameters.all { (key, value) ->
            ID.matches(key) && value.length <= 4_096
        },
        errors,
        "parameters.invalid",
        path,
        "Invalid parameters",
    )
}

private fun addErrorUnless(
    condition: Boolean,
    errors: MutableList<ManifestIssueV1>,
    code: String,
    path: String,
    message: String,
) {
    if (!condition) errors += ManifestIssueV1(code, path, message)
}

private fun PluginPlatformManifestV1.hasOperation(
    capability: String,
    operation: String,
): Boolean = capability in capabilities && operation in capabilities.getValue(capability).operations

private fun String.referencesOnly(captures: Set<String>): Boolean {
    val matches = TARGET_CAPTURE.findAll(this).map { it.groupValues[1] }.toList()
    return matches.isNotEmpty() && matches.all(captures::contains) && TARGET_CAPTURE.replace(this, "").isEmpty()
}

private fun String.isExactHttpsOrigin(): Boolean = httpsOriginOrNull() == this

private fun String.isHttpsUrl(): Boolean = approvedOriginOrNull() != null

private fun String.approvedOriginOrNull(): String? =
    if (this == PluginAbiV1.ACCOUNT_ORIGIN || startsWith("${PluginAbiV1.ACCOUNT_ORIGIN}/")) {
        PluginAbiV1.ACCOUNT_ORIGIN
    } else {
        httpsOriginOrNull()
    }

private fun String.httpsOriginOrNull(): String? {
    val match = HTTPS_URL.matchEntire(this) ?: return null
    val host = match.groupValues[1]
    if (!host.isValidDnsHost()) return null
    val port = match.groupValues[2]
    val parsedPort = port.takeIf(String::isNotEmpty)?.toIntOrNull()
    if (port.isNotEmpty() && (parsedPort == null || parsedPort !in 1..65_535)) return null
    val origin = "https://${host.lowercase()}${parsedPort?.takeIf { it != 443 }?.let { ":$it" }.orEmpty()}"
    return origin
}

private fun String.isValidStorageNamespace(): Boolean =
    isNotEmpty() &&
        runCatching { encodeToByteArray(throwOnInvalidSequence = true).size <= 256 }.getOrDefault(false) &&
        none { char -> char.code < 32 }

private fun String.isCanonicalLowercaseHost(): Boolean = LOWERCASE_ASCII_HOST.matches(this) && isValidDnsHost()

private fun String.isValidDnsHost(): Boolean =
    length <= 253 &&
        split('.').all { label ->
            label.length in 1..63 &&
                label.first().isLetterOrDigit() &&
                label.last().isLetterOrDigit() &&
                label.all { it.isLetterOrDigit() || it == '-' }
        }

private val LOWERCASE_ASCII_HOST = Regex("[a-z0-9.-]+")
private val PLUGIN_ID = Regex("[a-z][a-z0-9]*(?:\\.[a-z][a-z0-9-]*)+")
private val PLATFORM_ID = Regex("[A-Za-z][A-Za-z0-9_.-]{0,63}")
private val ID = Regex("[A-Za-z][A-Za-z0-9_.-]{0,127}")
private val CAPABILITY_ID = Regex("[a-z0-9.-]+/[a-z0-9.-]+")
private val METHOD_PATH = Regex("[A-Za-z][A-Za-z0-9_-]*(?:\\.[A-Za-z][A-Za-z0-9_-]*)+")
private val COOKIE_NAME = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]{1,128}")
private val PATH_SEGMENT = Regex("[^/\\s?#]{1,256}")
private val TARGET_CAPTURE = Regex("\\{([A-Za-z][A-Za-z0-9_.-]{0,127})\\}")
private val HTTPS_URL = Regex("https://([A-Za-z0-9.-]+)(?::([0-9]{1,5}))?(?:/[^\\s]*)?")
private const val SEMVER_IDENTIFIER = "(?:0|[1-9][0-9]*|[0-9A-Za-z-]*[A-Za-z-][0-9A-Za-z-]*)"
internal val PLUGIN_SEMVER =
    Regex(
        "(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)" +
            "(?:-$SEMVER_IDENTIFIER(?:\\.$SEMVER_IDENTIFIER)*)?" +
            "(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?",
    )

@HiddenFromObjC
public fun isPluginSettingsPath(path: String): Boolean =
    path.startsWith("settings/") && path.length <= 512 &&
        path.split('/').all {
            it.isNotEmpty() && it != "." && it != ".." &&
                it.all { char -> (char.isLetterOrDigit() && char.code < 128) || char in "._-" }
        } &&
        path.substringAfterLast('.').lowercase() in
        setOf("html", "js", "mjs", "css", "json", "png", "jpg", "jpeg", "webp", "gif", "ico", "woff", "woff2", "ttf")
