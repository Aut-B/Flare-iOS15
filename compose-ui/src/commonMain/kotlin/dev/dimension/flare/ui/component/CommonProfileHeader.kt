package dev.dimension.flare.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.component.platform.PlatformText
import dev.dimension.flare.ui.component.platform.isBigScreen
import dev.dimension.flare.ui.model.UiHandle
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.render.UiRichText
import dev.dimension.flare.ui.strings.ComposeUiString
import dev.dimension.flare.ui.strings.composeString
import dev.dimension.flare.ui.theme.PlatformTheme
import dev.dimension.flare.ui.theme.profileName
import dev.dimension.flare.ui.theme.screenHorizontalPadding

@Composable
internal fun CommonProfileHeader(
    banner: UiMedia.Image?,
    avatar: UiMedia.Image?,
    displayName: UiRichText,
    userKey: MicroBlogKey,
    handle: UiHandle,
    modifier: Modifier = Modifier,
    useCard: Boolean = !isBigScreen(),
    includeStatusBarInset: Boolean = true,
    statusBarTopInset: Dp =
        if (includeStatusBarInset) {
            with(LocalDensity.current) {
                WindowInsets.statusBars.getTop(this).toDp()
            }
        } else {
            0.dp
        },
    onAvatarClick: (() -> Unit)? = null,
    onBannerClick: (() -> Unit)? = null,
    cardBelowBanner: Boolean = false,
    headerTrailing: @Composable RowScope.() -> Unit = {},
    handleTrailing: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit = {},
) {
    val profileName = displayName.raw.ifBlank { handle.display }
    val actualBannerHeight =
        remember(statusBarTopInset, includeStatusBarInset) {
            ProfileHeaderConstants.BANNER_HEIGHT.dp + if (includeStatusBarInset) statusBarTopInset else 0.dp
        }
    Box(
        modifier =
            modifier
//                .sharedBounds(
//                    rememberSharedContentState(key = "header-$userKey"),
//                    animatedVisibilityScope = this@AnimatedVisibilityScope,
//                    renderInOverlayDuringTransition = false,
//                    enter = EnterTransition.None,
//                    exit = ExitTransition.None,
//                    resizeMode =
//                        SharedTransitionScope.ResizeMode.ScaleToBounds(
//                            contentScale = ContentScale.FillWidth,
//                            alignment = Alignment.TopStart,
//                        ),
//                    placeHolderSize = SharedTransitionScope.PlaceHolderSize.animatedSize,
//                )
//                .background(MaterialTheme.colorScheme.surfaceColorAtElevation(3.dp))
                .padding(bottom = if (cardBelowBanner) 0.dp else 8.dp),
    ) {
        banner?.let {
            NetworkImage(
                model = it,
                contentDescription = composeString(ComposeUiString.profile_banner, profileName),
                modifier =
                    Modifier
//                        .sharedElement(
//                            rememberSharedContentState(key = "profile-banner-$userKey"),
//                            animatedVisibilityScope = this@AnimatedVisibilityScope,
//                        )
                        .clipToBounds()
                        .fillMaxWidth()
                        .height(actualBannerHeight)
                        .let {
                            if (onBannerClick != null) {
                                it.clickable {
                                    onBannerClick.invoke()
                                }
                            } else {
                                it
                            }
                        },
            )
        } ?: Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(actualBannerHeight)
                    .background(PlatformTheme.colorScheme.card),
        )
        if (cardBelowBanner) {
            ProfileHeaderBodyCard(bannerHeight = actualBannerHeight)
        }
        // avatar
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .profileHeaderBodyInset(cardBelowBanner),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(start = screenHorizontalPadding),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier =
                        Modifier
                            .padding(
                                top = (actualBannerHeight - ProfileHeaderConstants.AVATAR_SIZE.dp / 2),
                            ),
                ) {
                    AvatarComponent(
                        data = avatar,
                        size = ProfileHeaderConstants.AVATAR_SIZE.dp,
                        contentDescription = composeString(ComposeUiString.profile_picture, profileName),
//                        beforeModifier =
//                            Modifier
//                                .sharedElement(
//                                    rememberSharedContentState(key = "profile-avatar-$userKey"),
//                                    animatedVisibilityScope = this@AnimatedVisibilityScope,
//                                ),
                        modifier =
                            Modifier
                                .let {
                                    if (onAvatarClick != null) {
                                        it.clickable {
                                            onAvatarClick.invoke()
                                        }
                                    } else {
                                        it
                                    }
                                },
                    )
                }
                Spacer(
                    modifier =
                        Modifier
                            .weight(1f),
                )
                Row(
                    modifier =
                        Modifier
                            .padding(top = actualBannerHeight),
                ) {
                    headerTrailing()
                }
            }
            Column(
                modifier =
                    Modifier
                        .let {
                            if (useCard) {
                                it
                                    .padding(horizontal = screenHorizontalPadding)
                                    .padding(bottom = 8.dp)
                                    .listCard()
                                    .background(PlatformTheme.colorScheme.card)
                                    .fillMaxWidth()
                            } else {
                                it
                            }
                        }.padding(horizontal = screenHorizontalPadding, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SelectionContainer {
                    Column {
                        RichText(
                            text = displayName,
                            textStyle = PlatformTheme.typography.profileName,
//                        modifier =
//                            Modifier
//                                .sharedElement(
//                                    rememberSharedContentState(key = "profile-display-name-$userKey"),
//                                    animatedVisibilityScope = this@AnimatedVisibilityScope,
//                                ),
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PlatformText(
                                text = handle.display,
                                style = PlatformTheme.typography.caption,
//                            modifier =
//                                Modifier
//                                    .sharedElement(
//                                        rememberSharedContentState(key = "profile-handle-$userKey"),
//                                        animatedVisibilityScope = this@AnimatedVisibilityScope,
//                                    ),
                            )
                            handleTrailing.invoke(this)
                        }
                    }
                }
                content()
            }
        }
    }
}

internal object ProfileHeaderConstants {
    const val BANNER_HEIGHT = 150
    const val AVATAR_SIZE = 96

    // Matches the card timeline's horizontal inset so the body card lines up with post cards.
    val CARD_HORIZONTAL_INSET = 8.dp
}

/**
 * Draws a post-style card behind the profile body, starting at the bottom edge of the
 * full-width banner. It is a separate layer so the avatar can overlap both the banner
 * and the card without being clipped.
 */
@Composable
internal fun BoxScope.ProfileHeaderBodyCard(bannerHeight: Dp) {
    Box(
        modifier =
            Modifier
                .matchParentSize()
                .padding(top = bannerHeight)
                .padding(horizontal = ProfileHeaderConstants.CARD_HORIZONTAL_INSET)
                .clip(
                    // Square top edge so the card meets the banner without a corner gap.
                    PlatformTheme.shapes.listCardContainerShape.copy(
                        topStart = CornerSize(0.dp),
                        topEnd = CornerSize(0.dp),
                    ),
                ).background(PlatformTheme.colorScheme.card),
    )
}

/** Insets the profile body so it sits inside [ProfileHeaderBodyCard]. */
internal fun Modifier.profileHeaderBodyInset(cardBelowBanner: Boolean): Modifier =
    if (cardBelowBanner) {
        padding(horizontal = ProfileHeaderConstants.CARD_HORIZONTAL_INSET).padding(bottom = 8.dp)
    } else {
        this
    }
