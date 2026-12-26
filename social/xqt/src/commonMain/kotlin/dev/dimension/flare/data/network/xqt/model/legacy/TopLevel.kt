package dev.dimension.flare.data.network.xqt.model.legacy

import dev.dimension.flare.data.network.xqt.model.CursorType
import dev.dimension.flare.data.network.xqt.model.TweetLegacy
import dev.dimension.flare.data.network.xqt.model.UserLegacy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal class TopLevel(
    val globalObjects: GlobalObjects? = null,
    val timeline: Timeline? = null,
) {
    @Serializable
    class Timeline(
        val id: String? = null,
        val instructions: List<Instruction>? = null,
    )

    @Serializable
    class Instruction(
        val addEntries: AddEntries? = null,
    )

    @Serializable
    class AddEntries(
        val entries: List<Entry>? = null,
    )

    @Serializable
    class Entry(
        @SerialName("entryId")
        val entryID: String? = null,
        val sortIndex: String? = null,
        val content: EntryContent? = null,
    )

    @Serializable
    class EntryContent(
        val operation: Operation? = null,
        val item: Item? = null,
        val timelineModule: TimelineModule? = null,
    )

    @Serializable
    class TimelineModule(
        val items: List<ItemElement>? = null,
        val displayType: String? = null,
    )

    @Serializable
    class ItemElement(
        @SerialName("entryId")
        val entryID: String? = null,
        val item: Item? = null,
    )

    @Serializable
    class Item(
        val content: ItemContent? = null,
        val clientEventInfo: ClientEventInfo? = null,
    )

    @Serializable
    class ClientEventInfo(
        val component: String? = null,
        val element: String? = null,
    )

    @Serializable
    class ItemContent(
        val tweet: ContentTweet? = null,
        val trend: Trend? = null,
        val notification: NotificationClass? = null,
    )

    @Serializable
    class NotificationClass(
        val id: String? = null,
        val url: NotificationURL? = null,
        val fromUsers: List<String>? = null,
        val targetTweets: List<String>? = null,
    )

    @Serializable
    class NotificationURL(
        val urlType: String? = null,
        val url: String? = null,
    )

    @Serializable
    class Trend(
        val name: String? = null,
        val description: String? = null,
        val metaDescription: String? = null,
        val rank: String? = null,
    )

    @Serializable
    class ContentTweet(
        val id: String? = null,
        val displayType: String? = null,
    )

    @Serializable
    class Operation(
        val cursor: Cursor? = null,
    )

    @Serializable
    class Cursor(
        val value: String? = null,
        val cursorType: CursorType? = null,
    )
}

@Serializable
internal class GlobalObjects(
    val users: Map<String, UserLegacy>? = null,
    val tweets: Map<String, TweetLegacy>? = null,
    val notifications: Map<String, Notification>? = null,
)

@Serializable
internal class Notification(
    val id: String? = null,
    val icon: Icon? = null,
    val message: Message? = null,
    val template: Template? = null,
)

@Serializable
internal class Icon(
    val id: String? = null,
)

@Serializable
internal class Message(
    val text: String? = null,
    val entities: List<Entity>? = null,
)

@Serializable
internal class Entity(
    val fromIndex: Long? = null,
    val toIndex: Long? = null,
    val ref: Ref? = null,
)

@Serializable
internal class Ref(
    val user: Icon? = null,
)

@Serializable
internal class Template(
    val aggregateUserActionsV1: AggregateUserActionsV1? = null,
)

@Serializable
internal class AggregateUserActionsV1(
    val targetObjects: List<TargetObject>? = null,
    val fromUsers: List<Ref>? = null,
)

@Serializable
internal class TargetObject(
    val tweet: Icon? = null,
)
