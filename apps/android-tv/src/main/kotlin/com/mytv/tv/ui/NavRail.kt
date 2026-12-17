package com.mytv.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvFocus
import com.mytv.ui.theme.MyTvLayout
import com.mytv.ui.theme.MyTvRadius
import com.mytv.ui.theme.MyTvSpacing

@Composable
fun NavRail(
    selected: NavSection,
    onSelect: (NavSection) -> Unit,
    modifier: Modifier = Modifier,
) {
    val firstRequester = remember { FocusRequester() }
    LaunchedEffect(selected) {
        // 直播页由 LivePage 自己持有焦点（上下换台/OK 开面板），导航栏不要抢。
        if (selected != NavSection.LIVE) {
            runCatching { firstRequester.requestFocus() }
        }
    }

    val railModifier =
        modifier
            .fillMaxHeight()
            .width(MyTvLayout.navRailWidth)
            .background(MyTvColors.surface)
            .padding(horizontal = MyTvSpacing.sm, vertical = MyTvSpacing.xl)

    Column(
        modifier = railModifier.semantics { contentDescription = "nav.rail" },
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "MYTV",
            style = MaterialTheme.typography.labelSmall,
            color = MyTvColors.primary,
            modifier = Modifier.padding(bottom = MyTvSpacing.md),
        )
        NavSection.entries.forEachIndexed { index, section ->
            NavItem(
                section = section,
                selected = section == selected,
                onSelect = { onSelect(section) },
                focusRequester = if (index == 0) firstRequester else null,
            )
        }
    }
}

@Composable
private fun NavItem(
    section: NavSection,
    selected: Boolean,
    onSelect: () -> Unit,
    focusRequester: FocusRequester?,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(MyTvRadius.md)
    val baseColor = if (selected) MyTvColors.surfaceElevated else Color.Transparent

    val ringModifier =
        if (focused) {
            Modifier
                .background(MyTvColors.surfaceElevated)
                .border(MyTvFocus.ringWidth, MyTvColors.focusRing, shape)
        } else {
            Modifier
        }
    val requesterModifier = if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier
    val itemModifier =
        Modifier
            .fillMaxWidth()
            .height(MyTvLayout.navItemHeight)
            .clip(shape)
            .background(baseColor)
            .then(ringModifier)
            .then(requesterModifier)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onSelect)
            .semantics { contentDescription = section.id }
            .uiNode(id = section.id, role = "NAV_ITEM", text = { section.title }, focused = focused)
            .padding(horizontal = MyTvSpacing.lg)

    Row(
        modifier = itemModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        val textColor = if (selected || focused) MyTvColors.onSurface else MyTvColors.onSurfaceMuted
        Text(
            text = section.title,
            style = MaterialTheme.typography.labelMedium,
            color = textColor,
        )
    }
}
