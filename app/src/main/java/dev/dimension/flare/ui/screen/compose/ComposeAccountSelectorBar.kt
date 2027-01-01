package dev.dimension.flare.ui.screen.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.Plus
import dev.dimension.flare.R
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.component.AvatarComponent
import dev.dimension.flare.ui.component.FAIcon
import dev.dimension.flare.ui.component.FlareDropdownMenu
import dev.dimension.flare.ui.component.TabIcon
import dev.dimension.flare.ui.model.UiProfile

internal object ComposeAccountPickerTags {
    const val SELECTOR_BAR = "compose_account_selector_bar"
    const val ADD_BUTTON = "compose_account_add_button"

    fun avatarTag(key: MicroBlogKey): String = "compose_account_avatar_$key"

    fun rowTag(key: MicroBlogKey): String = "compose_account_row_$key"

    fun checkboxTag(key: MicroBlogKey): String = "compose_account_checkbox_$key"
}

private fun UiProfile.avatarInitial(): String =
    handle.normalizedRaw
        .firstOrNull()
        ?.uppercaseChar()
        ?.toString()
        ?: handle.display
            .removePrefix("@")
            .firstOrNull()
            ?.uppercaseChar()
            ?.toString()
        ?: "?"

@Composable
internal fun ComposeAccountBadgeAvatar(
    user: UiProfile,
    size: Dp,
    modifier: Modifier = Modifier,
    badgeBackgroundColor: Color = MaterialTheme.colorScheme.surfaceContainerLowest,
) {
    val fallbackInitial = remember(user.handle.normalizedRaw, user.handle.display) { user.avatarInitial() }
    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.BottomEnd,
    ) {
        Box(
            modifier =
                Modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            if (user.avatar != null) {
                AvatarComponent(user.avatar, size = size)
            } else {
                Text(
                    text = fallbackInitial,
                    style = MaterialTheme.typography.titleSmallEmphasized,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        Box(
            modifier =
                Modifier
                    .size(size * 0.42f)
                    .background(badgeBackgroundColor, CircleShape)
                    .padding(2.dp),
            contentAlignment = Alignment.Center,
        ) {
            TabIcon(
                icon = user.platformIcon,
                contentDescription = null,
                size = size * 0.24f,
            )
        }
    }
}

@Composable
private fun ComposeAddAccountCircle(modifier: Modifier = Modifier) {
    Box(
        modifier =
            modifier
                .testTag(ComposeAccountPickerTags.ADD_BUTTON)
                .size(32.dp)
                .clip(CircleShape)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        FAIcon(
            imageVector = FontAwesomeIcons.Solid.Plus,
            contentDescription = null,
            height = 12.dp,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ComposeAccountSelectorBar(
    accounts: List<UiProfile>,
    selectedProfiles: List<UiProfile>,
    expanded: Boolean,
    canSwitchAccounts: Boolean,
    badgeBackgroundColor: Color,
    onExpandedChange: (Boolean) -> Unit,
    onToggleAccount: (MicroBlogKey) -> Unit,
    modifier: Modifier = Modifier,
) {
    val selectorDescription =
        if (selectedProfiles.isEmpty()) {
            stringResource(id = R.string.compose_select_accounts)
        } else {
            stringResource(
                id = R.string.compose_select_accounts_current,
                selectedProfiles.joinToString { it.handle.display },
            )
        }

    val triggerModifier =
        Modifier
            .testTag(ComposeAccountPickerTags.SELECTOR_BAR)
            .let { base ->
                if (canSwitchAccounts) {
                    base
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(
                            role = Role.Button,
                            onClick = { onExpandedChange(true) },
                        ).semantics {
                            contentDescription = selectorDescription
                        }.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                } else {
                    base
                }
            }.padding(vertical = 2.dp)
    val decorativeTextModifier = if (canSwitchAccounts) Modifier.clearAndSetSemantics {} else Modifier

    Box(modifier = modifier) {
        Box(
            modifier = triggerModifier,
            contentAlignment = Alignment.CenterStart,
        ) {
            when (selectedProfiles.size) {
                0 -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ComposeAddAccountCircle()
                        Text(
                            text = stringResource(id = R.string.compose_select_accounts),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = decorativeTextModifier,
                        )
                    }
                }

                1 -> {
                    val user = selectedProfiles.first()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        ComposeAccountBadgeAvatar(
                            user = user,
                            size = 32.dp,
                            badgeBackgroundColor = badgeBackgroundColor,
                            modifier = Modifier.testTag(ComposeAccountPickerTags.avatarTag(user.key)),
                        )
                        Text(
                            text = user.handle.display,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false).then(decorativeTextModifier),
                        )
                        if (canSwitchAccounts) {
                            ComposeAddAccountCircle()
                        }
                    }
                }

                else -> {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        selectedProfiles.forEach { user ->
                            ComposeAccountBadgeAvatar(
                                user = user,
                                size = 32.dp,
                                badgeBackgroundColor = badgeBackgroundColor,
                                modifier = Modifier.testTag(ComposeAccountPickerTags.avatarTag(user.key)),
                            )
                        }
                        if (canSwitchAccounts) {
                            ComposeAddAccountCircle()
                        }
                    }
                }
            }
        }

        if (canSwitchAccounts) {
            FlareDropdownMenu(
                expanded = expanded,
                onDismissRequest = { onExpandedChange(false) },
                properties = PopupProperties(focusable = false),
            ) {
                accounts.forEach { user ->
                    val isSelected = selectedProfiles.any { it.key == user.key }
                    DropdownMenuItem(
                        modifier =
                            Modifier
                                .testTag(ComposeAccountPickerTags.rowTag(user.key))
                                .semantics {
                                    role = Role.Checkbox
                                    toggleableState = ToggleableState(isSelected)
                                },
                        text = {
                            Column {
                                Text(
                                    text = user.handle.display,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = user.key.host,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
                        onClick = { onToggleAccount(user.key) },
                        leadingIcon = {
                            ComposeAccountBadgeAvatar(
                                user = user,
                                size = 28.dp,
                                badgeBackgroundColor = MaterialTheme.colorScheme.surfaceContainer,
                            )
                        },
                        trailingIcon = {
                            Checkbox(
                                checked = isSelected,
                                onCheckedChange = null,
                                modifier =
                                    Modifier
                                        .testTag(ComposeAccountPickerTags.checkboxTag(user.key))
                                        .clearAndSetSemantics {},
                            )
                        },
                    )
                }
            }
        }
    }
}
