package dev.dimension.flare.feature.agent.common

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.agents.core.tools.ToolParameterDescriptor
import ai.koog.agents.core.tools.ToolParameterType
import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.serialization.JSONObject
import ai.koog.serialization.kotlinx.KotlinxSerializer
import dev.dimension.flare.feature.agent.status.LoadDiscoverHashtagsTool
import dev.dimension.flare.feature.agent.status.LoadDiscoverStatusesTool
import dev.dimension.flare.feature.agent.status.LoadDiscoverUsersTool
import dev.dimension.flare.feature.agent.status.LoadFollowersTool
import dev.dimension.flare.feature.agent.status.LoadFollowingTool
import dev.dimension.flare.feature.agent.status.LoadHomeTimelineTool
import dev.dimension.flare.feature.agent.status.LoadPostContextTool
import dev.dimension.flare.feature.agent.status.LoadProfileTabsTool
import dev.dimension.flare.feature.agent.status.LoadStatusContextTool
import dev.dimension.flare.feature.agent.status.LoadUserProfileTool
import dev.dimension.flare.feature.agent.status.LoadUserTimelineTool
import dev.dimension.flare.feature.agent.status.SearchPostsTool
import dev.dimension.flare.feature.agent.status.SearchUsersTool
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.test.Test
import kotlin.test.assertEquals

class ToolDescriptorParityTest {
    @Serializable
    enum class SampleMode {
        @SerialName("fast_mode")
        Fast,
        Slow,
    }

    @Serializable
    data class NestedItem(
        @property:LLMDescription("Item identifier")
        val id: String,
        val count: Int = 1,
        @property:LLMDescription("Optional label")
        val label: String? = null,
    )

    @Serializable
    data class AllShapesArgs(
        @property:LLMDescription("Required text")
        val text: String,
        val requiredInt: Int,
        val requiredLong: Long,
        val requiredDouble: Double,
        val requiredBoolean: Boolean,
        @property:LLMDescription("Required nullable text")
        val requiredNullable: String?,
        val optionalString: String = "default",
        val optionalNullable: Int? = null,
        @property:LLMDescription("Tag list")
        val tags: List<String> = emptyList(),
        val items: List<NestedItem>,
        @property:LLMDescription("Execution mode")
        val mode: SampleMode,
        val optionalMode: SampleMode? = null,
        @property:LLMDescription("Nested config")
        val nested: NestedItem,
        val optionalNested: NestedItem? = null,
    )

    @Serializable
    class EmptyArgs

    private class SampleFlareTool :
        FlareSimpleTool<AllShapesArgs>(
            argsSerializer = AllShapesArgs.serializer(),
            name = "all_shapes",
            description = "All shapes",
        ) {
        override suspend fun execute(args: AllShapesArgs): String = "${args.text}:${args.mode}:${args.items.size}:${args.optionalString}"
    }

    @Test
    fun buildToolDescriptorMatchesKoogBaselineForRepresentativeShapes() {
        assertEquals(
            ToolDescriptor(
                name = "all_shapes",
                description = "All shapes",
                requiredParameters =
                    listOf(
                        param("text", "Required text", ToolParameterType.String),
                        param("requiredInt", "", ToolParameterType.Integer),
                        param("requiredLong", "", ToolParameterType.Integer),
                        param("requiredDouble", "", ToolParameterType.Float),
                        param("requiredBoolean", "", ToolParameterType.Boolean),
                        param("requiredNullable", "Required nullable text", nullable(ToolParameterType.String)),
                        param(
                            "items",
                            "",
                            ToolParameterType.List(
                                ToolParameterType.Object(
                                    properties =
                                        listOf(
                                            param("id", "Item identifier", ToolParameterType.String),
                                            param("count", "", ToolParameterType.Integer),
                                            param("label", "Optional label", nullable(ToolParameterType.String)),
                                        ),
                                    requiredProperties = listOf("id"),
                                    additionalProperties = false,
                                    additionalPropertiesType = null,
                                ),
                            ),
                        ),
                        param("mode", "Execution mode", ToolParameterType.Enum(arrayOf("fast_mode", "Slow"))),
                        param(
                            "nested",
                            "Nested config",
                            ToolParameterType.Object(
                                properties =
                                    listOf(
                                        param("id", "Item identifier", ToolParameterType.String),
                                        param("count", "", ToolParameterType.Integer),
                                        param("label", "Optional label", nullable(ToolParameterType.String)),
                                    ),
                                requiredProperties = listOf("id"),
                                additionalProperties = false,
                                additionalPropertiesType = null,
                            ),
                        ),
                    ),
                optionalParameters =
                    listOf(
                        param("optionalString", "", ToolParameterType.String),
                        param("optionalNullable", "", nullable(ToolParameterType.Integer)),
                        param("tags", "Tag list", ToolParameterType.List(ToolParameterType.String)),
                        param("optionalMode", "", nullable(ToolParameterType.Enum(arrayOf("fast_mode", "Slow")))),
                        param(
                            "optionalNested",
                            "",
                            nullable(
                                ToolParameterType.Object(
                                    properties =
                                        listOf(
                                            param("id", "Item identifier", ToolParameterType.String),
                                            param("count", "", ToolParameterType.Integer),
                                            param("label", "Optional label", nullable(ToolParameterType.String)),
                                        ),
                                    requiredProperties = listOf("id"),
                                    additionalProperties = false,
                                    additionalPropertiesType = null,
                                ),
                            ),
                        ),
                    ),
            ),
            buildToolDescriptor("all_shapes", "All shapes", AllShapesArgs.serializer().descriptor),
        )
        assertEquals(
            ToolDescriptor(
                name = "empty",
                description = "Empty",
                requiredParameters = emptyList(),
                optionalParameters = emptyList(),
            ),
            buildToolDescriptor("empty", "Empty", EmptyArgs.serializer().descriptor),
        )
    }

    @Test
    fun flareSimpleToolDecodesArgsAndEncodesResultWithoutReflection() =
        runTest {
            val tool = SampleFlareTool()
            val serializer = KotlinxSerializer()
            val payload =
                serializer.decodeJSONElementFromString(
                    """
                    {
                      "text": "hello",
                      "requiredInt": 7,
                      "requiredLong": 99,
                      "requiredDouble": 2.5,
                      "requiredBoolean": true,
                      "requiredNullable": null,
                      "items": [{"id": "a"}],
                      "mode": "fast_mode",
                      "nested": {"id": "b", "count": 3, "label": "lbl"}
                    }
                    """.trimIndent(),
                ) as JSONObject
            val args = tool.decodeArgs(payload, serializer)
            assertEquals("hello:Fast:1:default", tool.execute(args))
            assertEquals("raw-output", tool.encodeResultToString("raw-output", serializer))
            assertEquals(
                buildToolDescriptor("all_shapes", "All shapes", AllShapesArgs.serializer().descriptor),
                tool.descriptor,
            )
        }

    @Test
    fun buildToolDescriptorMatchesKoogBaselineForAll48FlareTools() {
        val cases =
            listOf(
                "ListBuiltInTimelinesTool" to (
                    ToolDescriptor(
                        name = "list_builtin_timelines",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param(
                                    "platforms",
                                    "Platform names to filter by. Leave empty to list every built-in timeline.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                                param(
                                    "query",
                                    "Optional title, timeline id, or spec id substring to filter timelines.",
                                    ToolParameterType.String,
                                ),
                            ),
                    )
                        to buildToolDescriptor(ListBuiltInTimelinesTool.NAME, "desc", ListBuiltInTimelinesTool.Args.serializer().descriptor)
                ),
                "LoadBuiltInTimelineTool" to (
                    ToolDescriptor(
                        name = "load_builtin_timeline",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param(
                                    "timelineId",
                                    "Exact timelineId returned by list_builtin_timelines. Preferred when available.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "specId",
                                    "Timeline spec id, such as common.home or mastodon.local. Use only when timelineId is unavailable.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "title",
                                    "Timeline title, such as Home, Discover, Bookmark, Favourite, Local, Public, Featured, or Liked.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "accountId",
                                    "Account id to load from. Leave blank only when other fields resolve to exactly one timeline.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "accountHost",
                                    "Account host. Leave blank only when the account key has no host.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "platforms",
                                    "Platform names to narrow timeline selection.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                                param(
                                    "maxItems",
                                    "Maximum timeline items to return. Defaults to 20 and is capped at 50.",
                                    ToolParameterType.Integer,
                                ),
                            ),
                    )
                        to buildToolDescriptor(LoadBuiltInTimelineTool.NAME, "desc", LoadBuiltInTimelineTool.Args.serializer().descriptor)
                ),
                "ListListsTool" to (
                    ToolDescriptor(
                        name = "list_lists",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param(
                                    "platforms",
                                    "Platform names to load. Leave empty to load every list-capable signed-in platform.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                                param("query", "Optional title or description substring to filter lists.", ToolParameterType.String),
                                param(
                                    "maxItems",
                                    "Maximum number of lists per account. Defaults to 20 and is capped at 50.",
                                    ToolParameterType.Integer,
                                ),
                            ),
                    )
                        to buildToolDescriptor(ListListsTool.NAME, "desc", ListListsTool.Args.serializer().descriptor)
                ),
                "LoadListInfoTool" to (
                    ToolDescriptor(
                        name = "load_list_info",
                        description = "desc",
                        requiredParameters = listOf(param("listId", "List id.", ToolParameterType.String)),
                        optionalParameters =
                            listOf(
                                param(
                                    "accountId",
                                    "Account id to load from. Leave blank only when platform selection resolves to one account.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "accountHost",
                                    "Account host. Leave blank only when the account key has no host.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "platforms",
                                    "Platform names to narrow account selection.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                            ),
                    )
                        to buildToolDescriptor(LoadListInfoTool.NAME, "desc", LoadListInfoTool.Args.serializer().descriptor)
                ),
                "LoadListTimelineTool" to (
                    ToolDescriptor(
                        name = "load_list_timeline",
                        description = "desc",
                        requiredParameters = listOf(param("listId", "List id.", ToolParameterType.String)),
                        optionalParameters =
                            listOf(
                                param(
                                    "accountId",
                                    "Account id to load from. Leave blank only when platform selection resolves to one account.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "accountHost",
                                    "Account host. Leave blank only when the account key has no host.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "platforms",
                                    "Platform names to narrow account selection.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                                param(
                                    "maxItems",
                                    "Maximum timeline items per account. Defaults to 20 and is capped at 50.",
                                    ToolParameterType.Integer,
                                ),
                            ),
                    )
                        to buildToolDescriptor(LoadListTimelineTool.NAME, "desc", LoadListTimelineTool.Args.serializer().descriptor)
                ),
                "LoadUserListsTool" to (
                    ToolDescriptor(
                        name = "load_user_lists",
                        description = "desc",
                        requiredParameters = listOf(param("userId", "User id.", ToolParameterType.String)),
                        optionalParameters =
                            listOf(
                                param(
                                    "userHost",
                                    "User host. Leave blank only when the user key has no host.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "accountId",
                                    "Account id to load from. Leave blank to try every matching list-capable account.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "accountHost",
                                    "Account host. Leave blank only when the account key has no host.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "platforms",
                                    "Platform names to narrow account selection.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                                param(
                                    "maxItems",
                                    "Maximum lists per account. Defaults to 20 and is capped at 50.",
                                    ToolParameterType.Integer,
                                ),
                            ),
                    )
                        to buildToolDescriptor(LoadUserListsTool.NAME, "desc", LoadUserListsTool.Args.serializer().descriptor)
                ),
                "CreateListTool" to (
                    ToolDescriptor(
                        name = "create_list",
                        description = "desc",
                        requiredParameters = listOf(param("title", "", ToolParameterType.String)),
                        optionalParameters =
                            listOf(
                                param("description", "", ToolParameterType.String),
                                param("accountId", "", ToolParameterType.String),
                                param("accountHost", "", ToolParameterType.String),
                                param("platforms", "", ToolParameterType.List(ToolParameterType.String)),
                                param("confirmed", "", ToolParameterType.Boolean),
                            ),
                    )
                        to buildToolDescriptor(CreateListTool.NAME, "desc", CreateListTool.Args.serializer().descriptor)
                ),
                "UpdateListTool" to (
                    ToolDescriptor(
                        name = "update_list",
                        description = "desc",
                        requiredParameters =
                            listOf(
                                param("listId", "", ToolParameterType.String),
                                param("title", "", ToolParameterType.String),
                            ),
                        optionalParameters =
                            listOf(
                                param("description", "", ToolParameterType.String),
                                param("accountId", "", ToolParameterType.String),
                                param("accountHost", "", ToolParameterType.String),
                                param("platforms", "", ToolParameterType.List(ToolParameterType.String)),
                                param("confirmed", "", ToolParameterType.Boolean),
                            ),
                    )
                        to buildToolDescriptor(UpdateListTool.NAME, "desc", UpdateListTool.Args.serializer().descriptor)
                ),
                "DeleteListTool" to (
                    ToolDescriptor(
                        name = "delete_list",
                        description = "desc",
                        requiredParameters = listOf(param("listId", "", ToolParameterType.String)),
                        optionalParameters =
                            listOf(
                                param("accountId", "", ToolParameterType.String),
                                param("accountHost", "", ToolParameterType.String),
                                param("platforms", "", ToolParameterType.List(ToolParameterType.String)),
                                param("confirmed", "", ToolParameterType.Boolean),
                            ),
                    )
                        to buildToolDescriptor(DeleteListTool.NAME, "desc", DeleteListTool.Args.serializer().descriptor)
                ),
                "AddListMemberTool" to (
                    ToolDescriptor(
                        name = "add_list_member",
                        description = "desc",
                        requiredParameters =
                            listOf(
                                param("listId", "", ToolParameterType.String),
                                param("userId", "", ToolParameterType.String),
                            ),
                        optionalParameters =
                            listOf(
                                param("userHost", "", ToolParameterType.String),
                                param("accountId", "", ToolParameterType.String),
                                param("accountHost", "", ToolParameterType.String),
                                param("platforms", "", ToolParameterType.List(ToolParameterType.String)),
                                param("confirmed", "", ToolParameterType.Boolean),
                            ),
                    )
                        to buildToolDescriptor(AddListMemberTool.NAME, "desc", AddListMemberTool.Args.serializer().descriptor)
                ),
                "RemoveListMemberTool" to (
                    ToolDescriptor(
                        name = "remove_list_member",
                        description = "desc",
                        requiredParameters =
                            listOf(
                                param("listId", "", ToolParameterType.String),
                                param("userId", "", ToolParameterType.String),
                            ),
                        optionalParameters =
                            listOf(
                                param("userHost", "", ToolParameterType.String),
                                param("accountId", "", ToolParameterType.String),
                                param("accountHost", "", ToolParameterType.String),
                                param("platforms", "", ToolParameterType.List(ToolParameterType.String)),
                                param("confirmed", "", ToolParameterType.Boolean),
                            ),
                    )
                        to buildToolDescriptor(RemoveListMemberTool.NAME, "desc", RemoveListMemberTool.Args.serializer().descriptor)
                ),
                "SearchCachedPostsTool" to (
                    ToolDescriptor(
                        name = "search_cached_posts",
                        description = "desc",
                        requiredParameters =
                            listOf(
                                param("query", "Text to search for in cached local post content.", ToolParameterType.String),
                            ),
                        optionalParameters =
                            listOf(
                                param(
                                    "maxItems",
                                    "Maximum number of local cached posts to return. Defaults to 20 and is capped at 50.",
                                    ToolParameterType.Integer,
                                ),
                            ),
                    )
                        to buildToolDescriptor(SearchCachedPostsTool.NAME, "desc", SearchCachedPostsTool.Args.serializer().descriptor)
                ),
                "ListViewedPostsTool" to (
                    ToolDescriptor(
                        name = "list_viewed_posts",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param(
                                    "maxItems",
                                    "Maximum number of viewed posts to return. Defaults to 20 and is capped at 50.",
                                    ToolParameterType.Integer,
                                ),
                            ),
                    )
                        to buildToolDescriptor(ListViewedPostsTool.NAME, "desc", ListViewedPostsTool.Args.serializer().descriptor)
                ),
                "SearchCachedUsersTool" to (
                    ToolDescriptor(
                        name = "search_cached_users",
                        description = "desc",
                        requiredParameters =
                            listOf(
                                param("query", "Name or handle text to search for in cached local users.", ToolParameterType.String),
                            ),
                        optionalParameters =
                            listOf(
                                param(
                                    "maxItems",
                                    "Maximum number of local cached users to return. Defaults to 20 and is capped at 50.",
                                    ToolParameterType.Integer,
                                ),
                            ),
                    )
                        to buildToolDescriptor(SearchCachedUsersTool.NAME, "desc", SearchCachedUsersTool.Args.serializer().descriptor)
                ),
                "ListViewedUsersTool" to (
                    ToolDescriptor(
                        name = "list_viewed_users",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param(
                                    "maxItems",
                                    "Maximum number of viewed users to return. Defaults to 20 and is capped at 50.",
                                    ToolParameterType.Integer,
                                ),
                            ),
                    )
                        to buildToolDescriptor(ListViewedUsersTool.NAME, "desc", ListViewedUsersTool.Args.serializer().descriptor)
                ),
                "ListPostActionsTool" to (
                    ToolDescriptor(
                        name = "list_post_actions",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param(
                                    "targetPostRef",
                                    "Exact post attachmentRef marker or ref from a previous tool result, such as " +
                                        "[[post:Mastodon:host:id]].",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "targetStatusId",
                                    "Target status id. Prefer targetPostRef when available.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "targetStatusHost",
                                    "Target status host. Leave blank only when the target key has no host.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "useCurrentStatus",
                                    "In a post insight session, set true to target the current post.",
                                    ToolParameterType.Boolean,
                                ),
                            ),
                    )
                        to buildToolDescriptor(ListPostActionsTool.NAME, "desc", ListPostActionsTool.Args.serializer().descriptor)
                ),
                "ExecutePostActionTool" to (
                    ToolDescriptor(
                        name = "execute_post_action",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param(
                                    "actionId",
                                    "Action id returned by list_post_actions. Prefer this over actionName.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "actionName",
                                    "Action label/name, such as Like, Unlike, Retweet, Bookmark, React, Favorite, or Vote.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "targetPostRef",
                                    "Exact post attachmentRef marker or ref from a previous tool result, such as " +
                                        "[[post:Mastodon:host:id]].",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "targetStatusId",
                                    "Target status id. Prefer targetPostRef when available.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "targetStatusHost",
                                    "Target status host. Leave blank only when the target key has no host.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "useCurrentStatus",
                                    "In a post insight session, set true to target the current post.",
                                    ToolParameterType.Boolean,
                                ),
                                param(
                                    "confirmed",
                                    "Set true only after the latest user message explicitly confirms the exact target post and action.",
                                    ToolParameterType.Boolean,
                                ),
                            ),
                    )
                        to buildToolDescriptor(ExecutePostActionTool.NAME, "desc", ExecutePostActionTool.Args.serializer().descriptor)
                ),
                "LoadUserRelationTool" to (
                    ToolDescriptor(
                        name = "load_user_relation",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param(
                                    "targetUserRef",
                                    "Exact user attachmentRef marker or ref from a previous tool result, such as " +
                                        "[[user:Mastodon:host:id]].",
                                    ToolParameterType.String,
                                ),
                                param("targetUserId", "Target user id. Prefer targetUserRef when available.", ToolParameterType.String),
                                param(
                                    "targetUserHost",
                                    "Target user host. Leave blank only when the target key has no host.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "accountId",
                                    "Account id to inspect from. Leave blank to inspect every matching relation-capable account.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "accountHost",
                                    "Account host to inspect from. Leave blank only when the account key has no host.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "platforms",
                                    "Platform names or aliases to narrow account selection. Leave empty to use the target " +
                                        "user's platform when known, otherwise every relation-capable account.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                                param(
                                    "useCurrentPostAuthor",
                                    "In a post insight session, set true to target the current post's author.",
                                    ToolParameterType.Boolean,
                                ),
                            ),
                    )
                        to buildToolDescriptor(LoadUserRelationTool.NAME, "desc", LoadUserRelationTool.Args.serializer().descriptor)
                ),
                "ListRelationActionsTool" to (
                    ToolDescriptor(
                        name = "list_relation_actions",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param(
                                    "targetUserRef",
                                    "Exact user attachmentRef marker or ref from a previous tool result, such as " +
                                        "[[user:Mastodon:host:id]].",
                                    ToolParameterType.String,
                                ),
                                param("targetUserId", "Target user id. Prefer targetUserRef when available.", ToolParameterType.String),
                                param(
                                    "targetUserHost",
                                    "Target user host. Leave blank only when the target key has no host.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "accountId",
                                    "Account id to use. Leave blank when account selection is ambiguous.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "accountHost",
                                    "Account host to use. Leave blank only when the account key has no host.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "platforms",
                                    "Platform names or aliases to narrow account selection. Leave empty to use the target " +
                                        "user's platform when known, otherwise every relation-capable account.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                                param(
                                    "useCurrentPostAuthor",
                                    "In a post insight session, set true to target the current post's author.",
                                    ToolParameterType.Boolean,
                                ),
                            ),
                    )
                        to buildToolDescriptor(ListRelationActionsTool.NAME, "desc", ListRelationActionsTool.Args.serializer().descriptor)
                ),
                "ExecuteRelationActionTool" to (
                    ToolDescriptor(
                        name = "execute_relation_action",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param(
                                    "action",
                                    "Relation action: follow, unfollow, block, unblock, mute, or unmute.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "targetUserRef",
                                    "Exact user attachmentRef marker or ref from a previous tool result, such as " +
                                        "[[user:Mastodon:host:id]].",
                                    ToolParameterType.String,
                                ),
                                param("targetUserId", "Target user id. Prefer targetUserRef when available.", ToolParameterType.String),
                                param(
                                    "targetUserHost",
                                    "Target user host. Leave blank only when the target key has no host.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "accountId",
                                    "Account id to execute from. Leave blank only when account selection resolves to exactly " +
                                        "one account.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "accountHost",
                                    "Account host to execute from. Leave blank only when the account key has no host.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "platforms",
                                    "Platform names or aliases to narrow account selection. Leave empty to use the target " +
                                        "user's platform when known, otherwise every relation-capable account.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                                param(
                                    "requestFollow",
                                    "For follow on platforms with protected accounts, set true only when the user asked to " +
                                        "request follow.",
                                    ToolParameterType.Boolean,
                                ),
                                param(
                                    "useCurrentPostAuthor",
                                    "In a post insight session, set true to target the current post's author.",
                                    ToolParameterType.Boolean,
                                ),
                                param(
                                    "confirmed",
                                    "Set true only after the latest user message explicitly confirms the exact target user, " +
                                        "account, and action.",
                                    ToolParameterType.Boolean,
                                ),
                            ),
                    )
                        to
                        buildToolDescriptor(
                            ExecuteRelationActionTool.NAME,
                            "desc",
                            ExecuteRelationActionTool.Args.serializer().descriptor,
                        )
                ),
                "ListSubscriptionSourcesTool" to (
                    ToolDescriptor(
                        name = "list_subscription_sources",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param(
                                    "types",
                                    "Subscription type names or aliases to filter by. Leave empty to list every type.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                                param("query", "Optional title, URL, or host substring to filter sources.", ToolParameterType.String),
                            ),
                    )
                        to
                        buildToolDescriptor(
                            ListSubscriptionSourcesTool.NAME,
                            "desc",
                            ListSubscriptionSourcesTool.Args.serializer().descriptor,
                        )
                ),
                "DetectSubscriptionSourceTool" to (
                    ToolDescriptor(
                        name = "detect_subscription_source",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param("url", "URL, RSS feed URL, rsshub:// URL, or instance host to inspect.", ToolParameterType.String),
                            ),
                    )
                        to
                        buildToolDescriptor(
                            DetectSubscriptionSourceTool.NAME,
                            "desc",
                            DetectSubscriptionSourceTool.Args.serializer().descriptor,
                        )
                ),
                "LoadSubscriptionTimelineTool" to (
                    ToolDescriptor(
                        name = "load_subscription_timeline",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param(
                                    "sourceId",
                                    "Saved subscription source id from list_subscription_sources. Use this when available.",
                                    ToolParameterType.Integer,
                                ),
                                param(
                                    "type",
                                    "Subscription type, such as RSS, MASTODON_PUBLIC, MASTODON_LOCAL, or MASTODON_TRENDS.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "url",
                                    "RSS URL or platform instance host. Required when sourceId is blank.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "maxItems",
                                    "Maximum number of timeline items to return. Defaults to 20 and is capped at 50.",
                                    ToolParameterType.Integer,
                                ),
                            ),
                    )
                        to
                        buildToolDescriptor(
                            LoadSubscriptionTimelineTool.NAME,
                            "desc",
                            LoadSubscriptionTimelineTool.Args.serializer().descriptor,
                        )
                ),
                "SaveSubscriptionSourceTool" to (
                    ToolDescriptor(
                        name = "save_subscription_source",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param(
                                    "sourceId",
                                    "Existing subscription source id to update. Leave 0 to create a new source.",
                                    ToolParameterType.Integer,
                                ),
                                param(
                                    "type",
                                    "Subscription type, such as RSS, MASTODON_PUBLIC, MASTODON_LOCAL, or MASTODON_TRENDS. " +
                                        "Leave blank to detect.",
                                    ToolParameterType.String,
                                ),
                                param("url", "RSS URL or platform instance host to save.", ToolParameterType.String),
                                param(
                                    "title",
                                    "Optional display title. Leave blank to use detected or default title.",
                                    ToolParameterType.String,
                                ),
                                param("icon", "Optional icon URL. Leave blank to use detected icon.", ToolParameterType.String),
                                param(
                                    "displayMode",
                                    "RSS display mode: FULL_CONTENT, DESCRIPTION_ONLY, or OPEN_IN_BROWSER. Ignored for non-RSS types.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "confirmed",
                                    "Set false for the first save/update request to generate the app confirmation button. Set " +
                                        "true only after the latest user message explicitly confirms the exact subscription " +
                                        "source to save.",
                                    ToolParameterType.Boolean,
                                ),
                            ),
                    )
                        to
                        buildToolDescriptor(
                            SaveSubscriptionSourceTool.NAME,
                            "desc",
                            SaveSubscriptionSourceTool.Args.serializer().descriptor,
                        )
                ),
                "DeleteSubscriptionSourceTool" to (
                    ToolDescriptor(
                        name = "delete_subscription_source",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param(
                                    "sourceId",
                                    "Saved subscription source id from list_subscription_sources.",
                                    ToolParameterType.Integer,
                                ),
                                param(
                                    "type",
                                    "Subscription type to narrow URL/host matching when sourceId is blank.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "url",
                                    "RSS URL or platform instance host to delete when sourceId is blank.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "confirmed",
                                    "Set false for the first delete request to generate the app confirmation button. Set true " +
                                        "only after the latest user message explicitly confirms the exact subscription source to " +
                                        "delete.",
                                    ToolParameterType.Boolean,
                                ),
                            ),
                    )
                        to
                        buildToolDescriptor(
                            DeleteSubscriptionSourceTool.NAME,
                            "desc",
                            DeleteSubscriptionSourceTool.Args.serializer().descriptor,
                        )
                ),
                "LoadRssArticleTool" to (
                    ToolDescriptor(
                        name = "load_rss_article",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param(
                                    "articleRef",
                                    "rssArticleRef returned by load_subscription_timeline, such as [[rss:https://example.com/article]].",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "articleUrl",
                                    "Article URL from an RSS feed item. Prefer articleRef when available.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "maxTextLength",
                                    "Maximum text characters to return. Defaults to 4000 and is capped at 8000.",
                                    ToolParameterType.Integer,
                                ),
                            ),
                    )
                        to buildToolDescriptor(LoadRssArticleTool.NAME, "desc", LoadRssArticleTool.Args.serializer().descriptor)
                ),
                "ComposePostTool" to (
                    ToolDescriptor(
                        name = "compose_post",
                        description = "desc",
                        requiredParameters =
                            listOf(
                                param(
                                    "content",
                                    "Post text to send. Must be exactly the content the user wants published.",
                                    ToolParameterType.String,
                                ),
                            ),
                        optionalParameters =
                            listOf(
                                param("action", "Compose action: new, reply, or quote.", ToolParameterType.String),
                                param(
                                    "accountId",
                                    "Account id to send from. Prefer values from compose guidance. Leave blank only when " +
                                        "platform selection resolves to exactly one account.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "accountHost",
                                    "Account host to send from. Prefer values from compose guidance. Leave blank only when " +
                                        "the account key has no host.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "platforms",
                                    "Platform names or aliases to narrow account selection. Leave empty when the user did not " +
                                        "choose a platform; the tool will request a structured platform/account selection if " +
                                        "needed.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                                param(
                                    "visibility",
                                    "Visibility for the post: Public, Home, Followers, Specified, Channel, Friends, or SelfOnly.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "languages",
                                    "ISO 639-1 language codes for the post text. Leave empty to use en.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                                param("sensitive", "Whether the post should be marked sensitive.", ToolParameterType.Boolean),
                                param("spoilerText", "Content warning/spoiler text. Leave blank for none.", ToolParameterType.String),
                                param(
                                    "targetStatusId",
                                    "For reply or quote, status id of the target post. Prefer targetPostRef from tool results " +
                                        "when available.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "targetStatusHost",
                                    "For reply or quote, status host of the target post. Leave blank only when the target key " +
                                        "has no host.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "targetPostRef",
                                    "For reply or quote, exact post attachmentRef marker or ref from a previous tool result, " +
                                        "such as [[post:Mastodon:host:id]].",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "useCurrentStatus",
                                    "For reply or quote in a post insight session, set true to target the current post.",
                                    ToolParameterType.Boolean,
                                ),
                                param(
                                    "confirmed",
                                    "Set true only after the latest user message explicitly confirms the exact previously " +
                                        "restated account, action, target post, and content.",
                                    ToolParameterType.Boolean,
                                ),
                            ),
                    )
                        to buildToolDescriptor(ComposePostTool.NAME, "desc", ComposePostTool.Args.serializer().descriptor)
                ),
                "LoadNotificationsTool" to (
                    ToolDescriptor(
                        name = "load_notifications",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param(
                                    "filter",
                                    "Notification filter: All, Mention, Comment, or Like. Defaults to All.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "accountId",
                                    "Account id to load notifications from. Leave blank to load all matching " +
                                        "notification-capable accounts.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "accountHost",
                                    "Account host. Leave blank only when the account key has no host.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "platforms",
                                    "Platform names to load. Leave empty to load every notification-capable signed-in " +
                                        "platform. Use platform names or aliases supplied in the system instructions.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                                param(
                                    "maxItems",
                                    "Maximum number of notification timeline items per account. Defaults to 20 and is capped at 50.",
                                    ToolParameterType.Integer,
                                ),
                            ),
                    )
                        to buildToolDescriptor(LoadNotificationsTool.NAME, "desc", LoadNotificationsTool.Args.serializer().descriptor)
                ),
                "ListPluginsTool" to (
                    ToolDescriptor(
                        name = "list_plugins",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters = emptyList(),
                    )
                        to buildToolDescriptor("list_plugins", "desc", ListPluginsTool.Args.serializer().descriptor)
                ),
                "CreatePluginTool" to (
                    ToolDescriptor(
                        name = "create_plugin",
                        description = "desc",
                        requiredParameters =
                            listOf(
                                param(
                                    "requestKey",
                                    "Unique random request key, 16 to 128 letters, digits, underscores or hyphens. Reuse only " +
                                        "for a retry of this creation.",
                                    ToolParameterType.String,
                                ),
                            ),
                        optionalParameters = emptyList(),
                    )
                        to buildToolDescriptor("create_plugin", "desc", CreatePluginTool.Args.serializer().descriptor)
                ),
                "DeletePluginTool" to (
                    ToolDescriptor(
                        name = "delete_plugin",
                        description = "desc",
                        requiredParameters = listOf(param("pluginId", "", ToolParameterType.String)),
                        optionalParameters =
                            listOf(
                                param(
                                    "confirmed",
                                    "Use false to show the confirmation button; true requires the user to select it. A text " +
                                        "reply alone does not authorize deletion.",
                                    ToolParameterType.Boolean,
                                ),
                            ),
                    )
                        to buildToolDescriptor("delete_plugin", "desc", DeletePluginTool.Args.serializer().descriptor)
                ),
                "ReadPluginFilesTool" to (
                    ToolDescriptor(
                        name = "read_plugin_files",
                        description = "desc",
                        requiredParameters = listOf(param("pluginId", "", ToolParameterType.String)),
                        optionalParameters = emptyList(),
                    )
                        to buildToolDescriptor("read_plugin_files", "desc", ReadPluginFilesTool.Args.serializer().descriptor)
                ),
                "WritePluginFilesTool" to (
                    ToolDescriptor(
                        name = "write_plugin_files",
                        description = "desc",
                        requiredParameters =
                            listOf(
                                param("pluginId", "", ToolParameterType.String),
                                param("expectedRevision", "", ToolParameterType.Integer),
                                param(
                                    "files",
                                    "Complete relative UTF-8 file set: manifest.json, plugin.js for background capabilities, " +
                                        "locales/*.json and settings HTML/JS/CSS/JSON.",
                                    ToolParameterType.List(
                                        ToolParameterType.Object(
                                            properties =
                                                listOf(
                                                    param("path", "", ToolParameterType.String),
                                                    param("content", "", ToolParameterType.String),
                                                ),
                                            requiredProperties = listOf("path", "content"),
                                            additionalProperties = false,
                                            additionalPropertiesType = null,
                                        ),
                                    ),
                                ),
                            ),
                        optionalParameters =
                            listOf(
                                param(
                                    "iconUrl",
                                    "Public HTTPS icon URL from the website head; omit to preserve the existing icon without " +
                                        "downloading it again.",
                                    nullable(ToolParameterType.String),
                                ),
                            ),
                    )
                        to buildToolDescriptor("write_plugin_files", "desc", WritePluginFilesTool.Args.serializer().descriptor)
                ),
                "ReadPluginSdkTool" to (
                    ToolDescriptor(
                        name = "read_plugin_sdk",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param("path", "", ToolParameterType.String),
                                param("startLine", "", ToolParameterType.Integer),
                                param("lineCount", "", ToolParameterType.Integer),
                            ),
                    )
                        to buildToolDescriptor("read_plugin_sdk", "desc", ReadPluginSdkTool.Args.serializer().descriptor)
                ),
                "ReadPluginDocumentationTool" to (
                    ToolDescriptor(
                        name = "read_plugin_documentation",
                        description = "desc",
                        requiredParameters = listOf(param("url", "", ToolParameterType.String)),
                        optionalParameters = emptyList(),
                    )
                        to
                        buildToolDescriptor(
                            "read_plugin_documentation",
                            "desc",
                            ReadPluginDocumentationTool.Args.serializer().descriptor,
                        )
                ),
                "LoadStatusContextTool" to (
                    ToolDescriptor(
                        name = "load_status_context",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param("reason", "Why the current post needs conversation context.", nullable(ToolParameterType.String)),
                            ),
                    )
                        to buildToolDescriptor(LoadStatusContextTool.NAME, "desc", LoadStatusContextTool.Args.serializer().descriptor)
                ),
                "LoadPostContextTool" to (
                    ToolDescriptor(
                        name = "load_post_context",
                        description = "desc",
                        requiredParameters = listOf(param("statusId", "Status id from a previous tool result.", ToolParameterType.String)),
                        optionalParameters =
                            listOf(
                                param(
                                    "statusHost",
                                    "Status host from a previous tool result. Leave empty only when the platform uses empty-host keys.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "platforms",
                                    "Platform names to load from. Leave empty to try every signed-in platform. Use platform " +
                                        "names or aliases supplied in the system instructions.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                            ),
                    )
                        to buildToolDescriptor(LoadPostContextTool.NAME, "desc", LoadPostContextTool.Args.serializer().descriptor)
                ),
                "LoadHomeTimelineTool" to (
                    ToolDescriptor(
                        name = "load_home_timeline",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param(
                                    "platforms",
                                    "Platform names to load. Leave empty to load every signed-in platform. Use platform names " +
                                        "or aliases supplied in the system instructions.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                            ),
                    )
                        to buildToolDescriptor(LoadHomeTimelineTool.NAME, "desc", LoadHomeTimelineTool.Args.serializer().descriptor)
                ),
                "LoadUserTimelineTool" to (
                    ToolDescriptor(
                        name = "load_user_timeline",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param("userId", "User id from a profile or post result.", ToolParameterType.String),
                                param(
                                    "userHost",
                                    "User host from a profile or post result. Leave empty only when the platform uses empty-host keys.",
                                    ToolParameterType.String,
                                ),
                                param("mediaOnly", "Whether to load only media posts.", ToolParameterType.Boolean),
                                param(
                                    "platforms",
                                    "Platform names to load from. Leave empty to try every signed-in platform. Use platform " +
                                        "names or aliases supplied in the system instructions.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                            ),
                    )
                        to buildToolDescriptor(LoadUserTimelineTool.NAME, "desc", LoadUserTimelineTool.Args.serializer().descriptor)
                ),
                "LoadDiscoverStatusesTool" to (
                    ToolDescriptor(
                        name = "load_discover_posts",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param(
                                    "platforms",
                                    "Platform names to load. Leave empty to load every signed-in platform. Use platform names " +
                                        "or aliases supplied in the system instructions.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                            ),
                    )
                        to buildToolDescriptor(LoadDiscoverStatusesTool.NAME, "desc", LoadDiscoverStatusesTool.Args.serializer().descriptor)
                ),
                "SearchPostsTool" to (
                    ToolDescriptor(
                        name = "search_posts",
                        description = "desc",
                        requiredParameters =
                            listOf(
                                param("query", "Search query. Keep it concise and use terms from the post.", ToolParameterType.String),
                            ),
                        optionalParameters =
                            listOf(
                                param(
                                    "platforms",
                                    "Platform names to search. Leave empty to search all signed-in platforms. Use the " +
                                        "platform names or aliases supplied in the system instructions.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                            ),
                    )
                        to buildToolDescriptor(SearchPostsTool.NAME, "desc", SearchPostsTool.Args.serializer().descriptor)
                ),
                "SearchUsersTool" to (
                    ToolDescriptor(
                        name = "search_users",
                        description = "desc",
                        requiredParameters =
                            listOf(
                                param(
                                    "query",
                                    "Search query. Keep it concise and use terms from the post or account.",
                                    ToolParameterType.String,
                                ),
                            ),
                        optionalParameters =
                            listOf(
                                param(
                                    "platforms",
                                    "Platform names to search. Leave empty to search all signed-in platforms. Use the " +
                                        "platform names or aliases supplied in the system instructions.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                            ),
                    )
                        to buildToolDescriptor(SearchUsersTool.NAME, "desc", SearchUsersTool.Args.serializer().descriptor)
                ),
                "LoadUserProfileTool" to (
                    ToolDescriptor(
                        name = "load_user_profile",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param(
                                    "userId",
                                    "User id from a userKey, accountKey, profile, post author, or mention.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "userHost",
                                    "User host from the userKey. This is used for disambiguation in result metadata.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "platforms",
                                    "Platform names to load from. Leave empty to try every signed-in platform with " +
                                        "UserLoader. Use platform names or aliases supplied in the system instructions.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                            ),
                    )
                        to buildToolDescriptor(LoadUserProfileTool.NAME, "desc", LoadUserProfileTool.Args.serializer().descriptor)
                ),
                "LoadDiscoverUsersTool" to (
                    ToolDescriptor(
                        name = "load_discover_users",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param(
                                    "platforms",
                                    "Platform names to load. Leave empty to load every signed-in platform. Use platform names " +
                                        "or aliases supplied in the system instructions.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                            ),
                    )
                        to buildToolDescriptor(LoadDiscoverUsersTool.NAME, "desc", LoadDiscoverUsersTool.Args.serializer().descriptor)
                ),
                "LoadDiscoverHashtagsTool" to (
                    ToolDescriptor(
                        name = "load_discover_hashtags",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param(
                                    "platforms",
                                    "Platform names to load. Leave empty to load every signed-in platform. Use platform names " +
                                        "or aliases supplied in the system instructions.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                            ),
                    )
                        to buildToolDescriptor(LoadDiscoverHashtagsTool.NAME, "desc", LoadDiscoverHashtagsTool.Args.serializer().descriptor)
                ),
                "LoadFollowingTool" to (
                    ToolDescriptor(
                        name = "load_following",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param("userId", "User id from a profile or post result.", ToolParameterType.String),
                                param(
                                    "userHost",
                                    "User host from a profile or post result. Leave empty only when the platform uses empty-host keys.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "platforms",
                                    "Platform names to load from. Leave empty to try every signed-in platform. Use platform " +
                                        "names or aliases supplied in the system instructions.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                            ),
                    )
                        to buildToolDescriptor(LoadFollowingTool.NAME, "desc", LoadFollowingTool.Args.serializer().descriptor)
                ),
                "LoadFollowersTool" to (
                    ToolDescriptor(
                        name = "load_followers",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param("userId", "User id from a profile or post result.", ToolParameterType.String),
                                param(
                                    "userHost",
                                    "User host from a profile or post result. Leave empty only when the platform uses empty-host keys.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "platforms",
                                    "Platform names to load from. Leave empty to try every signed-in platform. Use platform " +
                                        "names or aliases supplied in the system instructions.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                            ),
                    )
                        to buildToolDescriptor(LoadFollowersTool.NAME, "desc", LoadFollowersTool.Args.serializer().descriptor)
                ),
                "LoadProfileTabsTool" to (
                    ToolDescriptor(
                        name = "load_profile_tabs",
                        description = "desc",
                        requiredParameters = emptyList(),
                        optionalParameters =
                            listOf(
                                param("userId", "User id from a profile or post result.", ToolParameterType.String),
                                param(
                                    "userHost",
                                    "User host from a profile or post result. Leave empty only when the platform uses empty-host keys.",
                                    ToolParameterType.String,
                                ),
                                param(
                                    "tabIndex",
                                    "One-based profile tab index to load. Leave null to list tabs or select by tabName.",
                                    nullable(ToolParameterType.Integer),
                                ),
                                param(
                                    "tabName",
                                    "Profile tab name to load, such as Posts, Media, or PostsWithReplies.",
                                    nullable(ToolParameterType.String),
                                ),
                                param(
                                    "platforms",
                                    "Platform names to load from. Leave empty to try every signed-in platform. Use platform " +
                                        "names or aliases supplied in the system instructions.",
                                    ToolParameterType.List(ToolParameterType.String),
                                ),
                            ),
                    )
                        to buildToolDescriptor(LoadProfileTabsTool.NAME, "desc", LoadProfileTabsTool.Args.serializer().descriptor)
                ),
            )
        assertEquals(48, cases.size)
        cases.forEach { (toolName, pair) ->
            val (expected, actual) = pair
            assertEquals(expected, actual, "ToolDescriptor mismatch for $toolName")
        }
    }

    private fun param(
        name: String,
        description: String,
        type: ToolParameterType,
    ): ToolParameterDescriptor =
        ToolParameterDescriptor(
            name = name,
            description = description,
            type = type,
        )

    private fun nullable(type: ToolParameterType): ToolParameterType =
        ToolParameterType.AnyOf(
            arrayOf(
                ToolParameterDescriptor(name = "", description = "", type = ToolParameterType.Null),
                ToolParameterDescriptor(name = "", description = "", type = type),
            ),
        )
}
