package dev.phoneagent.lab

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

@Composable
internal fun AgentNavigationBar(
    selected: AgentPage,
    onSelect: (AgentPage) -> Unit,
    modifier: Modifier = Modifier,
    windowInsets: WindowInsets = WindowInsets.navigationBars.only(WindowInsetsSides.Bottom),
) {
    val palette = MaterialTheme.colorScheme
    NavigationBar(
        modifier = modifier.background(
            Brush.verticalGradient(listOf(palette.surface, lerp(palette.surface, palette.primaryContainer, .30f))),
            RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ),
        windowInsets = windowInsets,
        tonalElevation = 0.dp,
        containerColor = Color.Transparent,
    ) {
        AgentNavigation.topLevelPages.forEach { page ->
            NavigationBarItem(
                selected = selected == page,
                onClick = { onSelect(page) },
                modifier = Modifier.testTag("nav-" + page.name.lowercase()),
                icon = {
                    when (page) {
                        AgentPage.TODAY -> Icon(Icons.Default.DateRange, null)
                        AgentPage.PERSONAL -> Icon(Icons.Default.Person, null)
                        AgentPage.ASSETS -> Icon(Icons.Default.Home, null)
                        AgentPage.CALLS -> Icon(Icons.Default.Phone, null)
                        AgentPage.FINANCE -> Icon(painterResource(R.drawable.ic_agent_wallet), null)
                        else -> error("Not a top-level destination: " + page)
                    }
                },
                label = { Text(page.title, maxLines = 1) },
            )
        }
    }
}

@Composable
internal fun AgentSettingsAction(onNavigate: (AgentPage) -> Unit, enabled: Boolean = true) {
    IconButton(onClick = { onNavigate(AgentPage.SETTINGS) }, enabled = enabled,
        modifier = Modifier.testTag("nav-settings")) {
        Icon(Icons.Default.Settings, "Налаштування застосунку")
    }
}

@Composable
internal fun AssetsSelector(
    selected: AgentPage, onSelect: (AgentPage) -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(28.dp)).padding(4.dp)) {
            AgentNavigation.assetPages.forEach { section ->
                val chosen = selected == section
                Surface(onClick = { onSelect(section) },
                    modifier = Modifier.weight(1f).semantics { this.selected = chosen }
                        .testTag("assets-" + section.name.lowercase()),
                    shape = RoundedCornerShape(24.dp),
                    color = if (chosen) MaterialTheme.colorScheme.surface else Color.Transparent) {
                    Box(Modifier.then(if (chosen) Modifier.tonalWash() else Modifier).heightIn(min = 48.dp),
                        contentAlignment = Alignment.Center) {
                        Text(section.title, style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
        // Reserve both contextual action slots even on lights/vehicle to keep the selector stable.
        Row(Modifier.width(96.dp), horizontalArrangement = Arrangement.End, content = actions)
    }
}
