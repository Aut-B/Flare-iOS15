package dev.dimension.flare.ui.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentWithReceiverOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastForEach
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.Cat
import compose.icons.fontawesomeicons.solid.CircleCheck
import compose.icons.fontawesomeicons.solid.Globe
import compose.icons.fontawesomeicons.solid.LocationDot
import compose.icons.fontawesomeicons.solid.Lock
import compose.icons.fontawesomeicons.solid.Robot
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsAvailability
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.component.platform.PlatformErrorButton
import dev.dimension.flare.ui.component.platform.PlatformFilledTonalButton
import dev.dimension.flare.ui.component.platform.PlatformOutlinedButton
import dev.dimension.flare.ui.component.platform.PlatformText
import dev.dimension.flare.ui.component.platform.PlatformTextStyle
import dev.dimension.flare.ui.component.platform.isBigScreen
import dev.dimension.flare.ui.component.status.StatusComponentDefaults
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiRelation
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.onSuccess
import dev.dimension.flare.ui.model.takeSuccess
import dev.dimension.flare.ui.presenter.profile.FollowButtonState
import dev.dimension.flare.ui.presenter.profile.ProfileState
import dev.dimension.flare.ui.route.DeeplinkRoute
import dev.dimension.flare.ui.route.toUri
import dev.dimension.flare.ui.strings.ComposeUiString
import dev.dimension.flare.ui.strings.composeString
import dev.dimension.flare.ui.theme.PlatformContentColor
import dev.dimension.flare.ui.theme.PlatformTheme
import dev.dimension.flare.ui.theme.profileName
import dev.dimension.flare.ui.theme.screenHorizontalPadding

@Composable
public fun ProfileHeader(
    state: ProfileState,
    onAvatarClick: () -> Unit,
    onBannerClick: () -> Unit,
    menu: @Composable RowScope.() -> Unit,
    onFollowListClick: (userKey: MicroBlogKey) -> Unit,
    onFansListClick: (userKey: MicroBlogKey) -> Unit,
    modifier: Modifier = Modifier,
    onEditAccountClick: () -> Unit = {},
) {
    val isBigScreen: Boolean = isBigScreen()
    ProfileHeader(
        state,
        modifier = modifier,
        menu = menu,
        isBigScreen = isBigScreen,
        onAvatarClick = onAvatarClick,
        onBannerClick = onBannerClick,
        onFollowListClick = onFollowListClick,
        onFansListClick = onFansListClick,
        onEditAccountClick = onEditAccountClick,
    )
}

@Composable
public fun ProfileHeader(
    state: ProfileState,
    onAvatarClick: () -> Unit,
    onBannerClick: () -> Unit,
    menu: @Composable RowScope.() -> Unit,
    onFollowListClick: (userKey: MicroBlogKey) -> Unit,
    onFansListClick: (userKey: MicroBlogKey) -> Unit,
    modifier: Modifier = Modifier,
    isBigScreen: Boolean = false,
    useCard: Boolean = !isBigScreen(),
    cardBelowBanner: Boolean = false,
    showTranslateButton: Boolean = true,
    onEditAccountClick: () -> Unit = {},
) {
    // Keep an open menu attached when the loaded header replaces its placeholder.
    val currentMenu by rememberUpdatedState(menu)
    val headerMenu =
        remember {
            movableContentWithReceiverOf<RowScope> {
                CompositionLocalProvider(PlatformContentColor provides PlatformTheme.colorScheme.onCard) { currentMenu() }
            }
        }
    when (val userState = state.userState) {
        is UiState.Loading -> {
            ProfileHeaderLoading(
                modifier = modifier,
                withStatusBarHeight = true,
                menu = headerMenu,
                cardBelowBanner = cardBelowBanner,
            )
        }

        is UiState.Error -> {
            ProfileHeaderError()
        }

        is UiState.Success -> {
            ProfileHeaderSuccess(
                modifier = modifier,
                user = userState.data,
                relationState = state.relationState,
                followButtonState = state.followButtonState,
                myAccountKey = state.myAccountKey,
                onFollowClick = state::follow,
                onUnfollowClick = state::unfollow,
                isMe = state.isMe,
                accountSettingsAvailability = state.accountSettingsAvailability,
                menu = headerMenu,
                expandMatrices = isBigScreen,
                useCard = useCard,
                cardBelowBanner = cardBelowBanner,
                showTranslateButton = showTranslateButton,
                onAvatarClick = onAvatarClick,
                onBannerClick = onBannerClick,
                onFollowListClick = onFollowListClick,
                onFansListClick = onFansListClick,
                onEditAccountClick = onEditAccountClick,
            )
        }
    }
}

@Composable
private fun ProfileHeaderSuccess(
    user: UiProfile,
    relationState: UiState<UiRelation>,
    followButtonState: UiState<FollowButtonState>,
    myAccountKey: UiState<MicroBlogKey>,
    onFollowClick: (userKey: MicroBlogKey) -> Unit,
    onUnfollowClick: (userKey: MicroBlogKey) -> Unit,
    onAvatarClick: () -> Unit,
    onBannerClick: () -> Unit,
    isMe: UiState<Boolean>,
    accountSettingsAvailability: AccountSettingsAvailability,
    menu: @Composable RowScope.() -> Unit,
    onFollowListClick: (userKey: MicroBlogKey) -> Unit,
    onFansListClick: (userKey: MicroBlogKey) -> Unit,
    onEditAccountClick: () -> Unit,
    useCard: Boolean,
    cardBelowBanner: Boolean,
    modifier: Modifier = Modifier,
    expandMatrices: Boolean = false,
    showTranslateButton: Boolean = true,
) {
    val uriLauncher = LocalUriHandler.current
    CommonProfileHeader(
        modifier = modifier,
        banner = user.banner,
        avatar = user.avatar,
        displayName = user.name,
        userKey = user.key,
        handle = user.handle,
        useCard = useCard,
        cardBelowBanner = cardBelowBanner,
        headerTrailing = {
            isMe.onSuccess {
                if (!it) {
                    when (followButtonState) {
                        is UiState.Error -> {}

                        is UiState.Loading -> {
                            PlatformFilledTonalButton(
                                onClick = {
                                    // No-op
                                },
                                modifier =
                                    Modifier.placeholder(
                                        true,
//                                    shape = ButtonDefaults.filledTonalShape,
                                    ),
                            ) {
                                PlatformText(text = composeString(ComposeUiString.profile_header_button_follow))
                            }
                        }

                        is UiState.Success -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                AnimatedContent(
                                    targetState = followButtonState.data,
                                    transitionSpec = {
                                        (fadeIn() + scaleIn(initialScale = 0.92f)) togetherWith
                                            (fadeOut() + scaleOut(targetScale = 0.92f))
                                    },
                                    label = "profile_follow_button",
                                ) { buttonState ->
                                    when (buttonState) {
                                        FollowButtonState.Blocked -> {
                                            PlatformErrorButton(
                                                onClick = {
                                                    uriLauncher.openUri(
                                                        DeeplinkRoute
                                                            .UnblockUser(
                                                                accountKey = myAccountKey.takeSuccess(),
                                                                userKey = user.key,
                                                            ).toUri(),
                                                    )
                                                },
                                            ) {
                                                PlatformText(text = composeString(ComposeUiString.profile_header_button_blocked))
                                            }
                                        }

                                        FollowButtonState.Following -> {
                                            PlatformOutlinedButton(
                                                onClick = {
                                                    onUnfollowClick.invoke(user.key)
                                                },
                                            ) {
                                                PlatformText(text = composeString(ComposeUiString.profile_header_button_following))
                                            }
                                        }

                                        FollowButtonState.Requested -> {
                                            PlatformOutlinedButton(
                                                onClick = {
                                                    onUnfollowClick.invoke(user.key)
                                                },
                                            ) {
                                                PlatformText(text = composeString(ComposeUiString.profile_header_button_requested))
                                            }
                                        }

                                        FollowButtonState.RequestFollow -> {
                                            PlatformFilledTonalButton(
                                                onClick = {
                                                    onFollowClick.invoke(user.key)
                                                },
                                            ) {
                                                PlatformText(text = composeString(ComposeUiString.profile_header_button_request_follow))
                                            }
                                        }

                                        FollowButtonState.Follow -> {
                                            PlatformFilledTonalButton(
                                                onClick = {
                                                    onFollowClick.invoke(user.key)
                                                },
                                            ) {
                                                PlatformText(text = composeString(ComposeUiString.profile_header_button_follow))
                                            }
                                        }
                                    }
                                }
                                if (relationState.takeSuccess()?.isFans == true) {
                                    PlatformText(
                                        text = composeString(ComposeUiString.profile_header_button_is_fans),
                                        textAlign = TextAlign.Center,
                                        style = PlatformTheme.typography.caption,
                                    )
                                }
                            }
                        }
                    }
                } else if (accountSettingsAvailability.isAvailable) {
                    PlatformOutlinedButton(
                        onClick = onEditAccountClick,
                    ) {
                        val labelRes =
                            if (accountSettingsAvailability.canEditProfile) {
                                ComposeUiString.account_edit_profile
                            } else {
                                ComposeUiString.account_settings_title
                            }
                        PlatformText(text = composeString(labelRes))
                    }
                }
            }
            menu.invoke(this)
        },
        onAvatarClick = {
            user.avatar?.let {
                uriLauncher.openUri(
                    DeeplinkRoute.Media
                        .Image(
                            uri = it.url,
                            previewUrl = null,
                            customHeaders = it.customHeaders,
                            proxy = it.proxy,
                        ).toUri(),
                )
            }
        },
        onBannerClick = {
            user.banner?.let {
                uriLauncher.openUri(
                    DeeplinkRoute.Media
                        .Image(
                            uri = it.url,
                            previewUrl = null,
                            customHeaders = it.customHeaders,
                            proxy = it.proxy,
                        ).toUri(),
                )
            }
        },
        handleTrailing = {
            ProfileMarksAndTranslation(user)
        },
        content = {
            val showOriginal = LocalTimelineAppearance.current.aiConfig.showOriginalWithTranslation
            val descriptions = user.visibleDescriptions(showOriginal).filter { !it.isEmpty }
            val translationBar = user.translationBar?.takeIf { showTranslateButton }
            if (translationBar != null || descriptions.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    translationBar?.let { bar ->
                        TranslationBar(state = bar)
                    }
                    if (descriptions.isNotEmpty()) {
                        val isBilingual = descriptions.size > 1
                        SelectionContainer {
                            Column(
                                verticalArrangement =
                                    Arrangement.spacedBy(
                                        if (isBilingual) BilingualTextDefaults.Spacing else 8.dp,
                                    ),
                            ) {
                                descriptions.forEachIndexed { index, text ->
                                    val isOriginalInBilingual = isBilingual && index == 0
                                    RichText(
                                        text = text,
                                        color =
                                            if (isOriginalInBilingual) {
                                                StatusComponentDefaults.secondaryColor
                                            } else {
                                                PlatformContentColor.current
                                            },
                                        textStyle =
                                            if (isOriginalInBilingual) {
                                                PlatformTextStyle.current.asBilingualOriginal()
                                            } else {
                                                PlatformTextStyle.current
                                            },
                                    )
                                    if (isOriginalInBilingual) {
                                        BilingualDivider()
                                    }
                                }
                            }
                        }
                    }
                }
            }
            ProfileBottomContent(user.bottomContent)
            MatricesDisplay(
                data = user.matrices,
                expanded = expandMatrices,
                onClicked = {
                    when (it) {
                        1 -> onFollowListClick.invoke(user.key)
                        2 -> onFansListClick.invoke(user.key)
                    }
                },
            )
        },
    )
}

@Composable
internal fun RowScope.ProfileMarksAndTranslation(user: UiProfile) {
    user.mark.fastForEach {
        when (it) {
            UiProfile.Mark.Verified -> {
                FAIcon(
                    imageVector = FontAwesomeIcons.Solid.CircleCheck,
                    contentDescription = composeString(ComposeUiString.profile_mark_verified),
                    modifier =
                        Modifier
                            .size(12.dp),
                    tint = Color.Blue,
                )
            }

            UiProfile.Mark.Cat -> {
                FAIcon(
                    imageVector = FontAwesomeIcons.Solid.Cat,
                    contentDescription = composeString(ComposeUiString.profile_mark_cat),
                    tint = PlatformTheme.colorScheme.caption,
                    modifier =
                        Modifier
                            .size(12.dp),
                )
            }

            UiProfile.Mark.Bot -> {
                FAIcon(
                    imageVector = FontAwesomeIcons.Solid.Robot,
                    contentDescription = composeString(ComposeUiString.profile_mark_bot),
                    tint = PlatformTheme.colorScheme.caption,
                    modifier =
                        Modifier
                            .size(12.dp),
                )
            }

            UiProfile.Mark.Locked -> {
                FAIcon(
                    imageVector = FontAwesomeIcons.Solid.Lock,
                    contentDescription = composeString(ComposeUiString.profile_mark_locked),
                    tint = PlatformTheme.colorScheme.caption,
                    modifier =
                        Modifier
                            .size(12.dp),
                )
            }
        }
    }
}

@Composable
internal fun ProfileBottomContent(bottomContent: UiProfile.BottomContent?) {
    when (bottomContent) {
        is UiProfile.BottomContent.Fields -> {
            UserFields(
                fields = bottomContent.fields,
                modifier =
                    Modifier
                        .background(PlatformTheme.colorScheme.cardAlt)
                        .ignoreHorizontalParentPadding(screenHorizontalPadding)
                        .padding(vertical = 8.dp)
                        .fillMaxWidth(),
            )
        }

        is UiProfile.BottomContent.Iconify -> {
            bottomContent.items.forEach { (key, value) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val (icon, iconDescriptionResource) =
                        when (key) {
                            UiProfile.BottomContent.Iconify.Icon.Location -> {
                                FontAwesomeIcons.Solid.LocationDot to ComposeUiString.profile_field_location
                            }

                            UiProfile.BottomContent.Iconify.Icon.Url -> {
                                FontAwesomeIcons.Solid.Globe to ComposeUiString.profile_field_website
                            }

                            UiProfile.BottomContent.Iconify.Icon.Verify -> {
                                FontAwesomeIcons.Solid.CircleCheck to ComposeUiString.profile_field_verified_link
                            }
                        }
                    FAIcon(icon, contentDescription = composeString(iconDescriptionResource))
                    RichText(text = value)
                }
            }
        }

        null -> {}
    }
}

@Composable
private fun ProfileHeaderError() {
}

@Composable
public fun ProfileHeaderLoading(
    withStatusBarHeight: Boolean,
    modifier: Modifier = Modifier,
    menu: @Composable RowScope.() -> Unit = {},
    cardBelowBanner: Boolean = false,
) {
    val statusBarHeight =
        with(LocalDensity.current) {
            WindowInsets.statusBars.getTop(this).toDp()
        }
    val actualBannerHeight =
        remember(
            statusBarHeight,
            withStatusBarHeight,
        ) {
            ProfileHeaderConstants.BANNER_HEIGHT.dp + if (withStatusBarHeight) statusBarHeight else 0.dp
        }
    Box(
        modifier =
            modifier
//                .background(MaterialTheme.colorScheme.surfaceColorAtElevation(3.dp))
                .padding(bottom = if (cardBelowBanner) 0.dp else 8.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(actualBannerHeight)
                    .placeholder(true),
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
                    Box(
                        modifier =
                            Modifier
                                .size(ProfileHeaderConstants.AVATAR_SIZE.dp)
                                .clip(CircleShape)
                                .placeholder(true),
                    )
                }
                Column(
                    modifier =
                        Modifier
                            .weight(1f)
                            .padding(top = actualBannerHeight),
                ) {
                    PlatformText(
                        text = "Loading user",
                        style = PlatformTheme.typography.profileName,
                        modifier = Modifier.placeholder(true),
                    )
                    PlatformText(
                        text = "Loading",
                        style = PlatformTheme.typography.caption,
                        modifier = Modifier.placeholder(true),
                    )
                }
                Row(modifier = Modifier.padding(top = actualBannerHeight), content = menu)
            }
            PlatformText(
                text = "Lorem Ipsum is simply dummy text",
                modifier =
                    Modifier
                        .placeholder(true)
                        .padding(horizontal = screenHorizontalPadding),
            )
        }
    }
}
