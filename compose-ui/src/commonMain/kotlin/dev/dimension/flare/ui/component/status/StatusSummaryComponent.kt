package dev.dimension.flare.ui.component.status

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.model.ClickContext
import dev.dimension.flare.ui.model.UiTimelineV2

/** The compact media-viewer header, without post content or attachments. */
@Composable
public fun StatusSummaryComponent(
    item: UiTimelineV2.Post,
    modifier: Modifier = Modifier,
    nameModifier: Modifier = Modifier,
    handleModifier: Modifier = Modifier,
    avatarModifier: Modifier = Modifier,
    actionsModifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    val appearance = LocalTimelineAppearance.current
    Column(modifier) {
        item.user?.let { user ->
            UserCompat(
                user = user,
                isPost = true,
                subtitle = item.authorSubtitle,
                nameModifier = nameModifier,
                handleModifier = handleModifier,
                avatarModifier = avatarModifier,
                onUserClick = {
                    user.onClicked.invoke(ClickContext(launcher = uriHandler::openUri))
                },
            ) {}
        }
        if (item.hasVisiblePostActions(appearance = appearance, isDetail = false)) {
            StatusActions(
                items = item.actions,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(top = if (item.user != null) StatusComponentDefaults.actionsSpacing else 0.dp)
                        .expandHorizontally(leading = 4.dp, trailing = 4.dp)
                        .then(actionsModifier),
            )
        }
    }
}
