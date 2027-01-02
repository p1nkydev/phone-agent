package dev.phoneagent.lab

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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
                        AgentPage.HOUSE -> Icon(Icons.Default.Home, null)
                        AgentPage.AUTO -> Icon(painterResource(R.drawable.ic_agent_auto), null)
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
internal fun AgentMoreMenu(onNavigate: (AgentPage) -> Unit, enabled: Boolean = true) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled, modifier = Modifier.testTag("nav-more")) {
            Icon(Icons.Default.MoreVert, "Ще")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(AgentPage.CALLS.title) },
                leadingIcon = { Icon(Icons.Default.Phone, null) },
                modifier = Modifier.testTag("nav-calls"),
                onClick = { expanded = false; onNavigate(AgentPage.CALLS) }
            )
            DropdownMenuItem(
                text = { Text(AgentPage.SETTINGS.title) },
                leadingIcon = { Icon(Icons.Default.Settings, null) },
                modifier = Modifier.testTag("nav-settings"),
                onClick = { expanded = false; onNavigate(AgentPage.SETTINGS) }
            )
        }
    }
}
