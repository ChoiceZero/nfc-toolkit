package dev.nfctoolkit.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Contactless
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Contactless
import androidx.compose.material.icons.outlined.DeveloperBoard
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private fun Tab.icon(selected: Boolean): ImageVector = when (this) {
    Tab.Read -> if (selected) Icons.Filled.Contactless else Icons.Outlined.Contactless
    Tab.Write -> if (selected) Icons.Filled.EditNote else Icons.Outlined.EditNote
    Tab.Tools -> if (selected) Icons.Filled.Build else Icons.Outlined.Build
    Tab.Advanced -> if (selected) Icons.Filled.DeveloperBoard else Icons.Outlined.DeveloperBoard
    Tab.History -> if (selected) Icons.Filled.History else Icons.Outlined.History
}

/**
 * Floating Material 3 pill navigation bar: a rounded, elevated capsule above the system bar.
 * The selected destination grows into a tonal pill with its label; the others show their icon.
 */
@Composable
fun PillNavigationBar(selected: Tab, onSelect: (Tab) -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(
        modifier.fillMaxWidth().navigationBarsPadding().padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        // Narrow screens (or large fonts) don't have room for the selected label next to every icon.
        val showLabel = maxWidth >= 330.dp
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 3.dp,
            shadowElevation = 6.dp,
        ) {
            Row(
                Modifier.height(64.dp).padding(horizontal = 6.dp).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Tab.entries.forEach { tab ->
                    PillItem(tab, tab == selected, showLabel) { onSelect(tab) }
                }
            }
        }
    }
}

@Composable
private fun RowScope.PillItem(tab: Tab, selected: Boolean, showLabel: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val container by animateColorAsState(if (selected) cs.secondaryContainer else Color.Transparent, label = "pill")
    val content by animateColorAsState(if (selected) cs.onSecondaryContainer else cs.onSurfaceVariant, label = "pillContent")
    Row(
        // Unselected items keep a fixed size; the selected pill takes what is left, so the bar never overflows.
        (if (selected) Modifier.weight(1f, fill = false) else Modifier)
            .height(48.dp)
            .widthIn(min = 48.dp)
            .clip(CircleShape)
            .background(container)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = if (selected && showLabel) 16.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(tab.icon(selected), contentDescription = if (selected && showLabel) null else tab.label, tint = content)
        AnimatedVisibility(
            visible = selected && showLabel,
            enter = fadeIn() + expandHorizontally(spring(stiffness = Spring.StiffnessMediumLow)),
            exit = fadeOut() + shrinkHorizontally(spring(stiffness = Spring.StiffnessMediumLow)),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(8.dp))
                Text(tab.label, style = MaterialTheme.typography.labelLarge, color = content, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
            }
        }
    }
}
