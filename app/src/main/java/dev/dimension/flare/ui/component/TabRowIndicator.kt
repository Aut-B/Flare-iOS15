package dev.dimension.flare.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabIndicatorScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.dimension.flare.ui.model.UiText

@Composable
internal fun PillTab(
    title: UiText,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val contentColor = LocalContentColor.current
    Tab(
        modifier = Modifier.clip(CircleShape),
        selected = selected,
        onClick = onClick,
        selectedContentColor = contentColor,
        unselectedContentColor = contentColor,
    ) {
        Text(text = title, modifier = Modifier.padding(8.dp))
    }
}

@Composable
internal fun TabIndicatorScope.TabRowIndicator(
    selectedIndex: Int,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .tabIndicatorOffset(selectedIndex)
            .fillMaxWidth()
            .fillMaxHeight()
            .background(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = CircleShape,
            ).zIndex(-1f),
    )
}
