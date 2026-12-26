package dev.dimension.flare.ui.component.status

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.dimension.flare.data.model.TimelineDisplayMode
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.component.AvatarComponent
import dev.dimension.flare.ui.component.AvatarScaleRole
import dev.dimension.flare.ui.component.RichText
import dev.dimension.flare.ui.component.platform.PlatformText
import dev.dimension.flare.ui.component.platform.PlatformTextStyle
import dev.dimension.flare.ui.component.scaledAvatarSize
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.strings.ComposeUiString
import dev.dimension.flare.ui.strings.composeString
import dev.dimension.flare.ui.theme.PlatformContentColor
import dev.dimension.flare.ui.theme.PlatformTheme

@Composable
public fun UserCompat(
    user: UiProfile,
    modifier: Modifier = Modifier,
    onUserClick: (MicroBlogKey) -> Unit = {},
    avatarModifier: Modifier = Modifier,
    nameModifier: Modifier = Modifier,
    handleModifier: Modifier = Modifier,
    subtitle: String = user.handle.display,
    isPost: Boolean = false,
    leading: @Composable (RowScope.() -> Unit)? = {
        Box(avatarModifier, propagateMinConstraints = true) {
            AvatarComponent(
                data = user.avatar,
                size = scaledAvatarSize(AvatarScaleRole.Inline),
                contentDescription =
                    composeString(
                        ComposeUiString.profile_open_user,
                        user.handle.display,
                    ),
                modifier =
                    Modifier.clickable {
                        onUserClick.invoke(user.key)
                    },
            )
        }
    },
    trailing: @Composable RowScope.() -> Unit = {},
) {
    with(user) {
        Row(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.invoke(this)
            Row(
                modifier =
                    Modifier
                        .weight(1f)
                        .clickable {
                            onUserClick.invoke(user.key)
                        },
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                RichText(
                    text = name,
                    color = profileNameColor(isPost),
                    textStyle = profileNameTextStyle(isPost),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.alignByBaseline().then(nameModifier),
                )
                PlatformText(
                    text = subtitle,
                    style = profileHandleTextStyle(isPost),
                    color = if (isPost) StatusComponentDefaults.secondaryColor else PlatformTheme.colorScheme.caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.alignByBaseline().then(handleModifier),
                )
            }
            trailing.invoke(this)
        }
    }
}

@Composable
internal fun profileNameTextStyle(isPost: Boolean): TextStyle {
    val style = if (isPost) PlatformTheme.typography.postBody else PlatformTextStyle.current
    val weight =
        if (LocalEffectiveTimelineDisplayMode.current == TimelineDisplayMode.Gallery) {
            if (isPost) FontWeight.ExtraBold else style.fontWeight
        } else {
            FontWeight.Bold
        }
    return style.copy(fontWeight = weight)
}

@Composable
internal fun profileHandleTextStyle(isPost: Boolean): TextStyle =
    if (isPost) {
        val postBody = PlatformTheme.typography.postBody
        postBody.copy(
            fontSize = (postBody.fontSize.value - 2).sp,
            lineHeight = TextUnit.Unspecified,
        )
    } else {
        PlatformTheme.typography.caption
    }

@Composable
internal fun profileNameColor(isPost: Boolean): Color {
    if (isPost) return StatusComponentDefaults.contentColor
    return when (LocalEffectiveTimelineDisplayMode.current) {
        TimelineDisplayMode.Plain, TimelineDisplayMode.Card -> PlatformTheme.colorScheme.text
        else -> PlatformContentColor.current
    }
}
