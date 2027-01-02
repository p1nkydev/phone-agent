package dev.phoneagent.lab

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

// Design-preview only. No Activity, Koin, real data or device actions are involved.
@Preview(name = "360dp · Today", widthDp = 360, heightDp = 800, showBackground = true)
@Preview(name = "360dp · Today dark", widthDp = 360, heightDp = 800,
    uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Preview(name = "320dp · Narrow", widthDp = 320, heightDp = 640, showBackground = true)
@Composable
private fun TodayNavigationPreview() {
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    MaterialTheme(colorScheme = if (dark) AgentDark else AgentLight) {
        val palette = MaterialTheme.colorScheme
        Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
            lerp(palette.background, palette.primaryContainer, .76f), palette.background, palette.surface
        )))) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(AgentPage.TODAY.title, Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge)
                AgentSettingsAction({})
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                TodaySection(null, {})
            }
            AgentNavigationBar(AgentPage.TODAY, {}, windowInsets = WindowInsets(0, 0, 0, 0))
        }
    }
}

@Preview(name = "320dp · Finance", widthDp = 320, heightDp = 640, showBackground = true)
@Composable
private fun FinanceNavigationPreview() {
    MaterialTheme(colorScheme = AgentLight) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Text(AgentPage.FINANCE.title, Modifier.padding(20.dp), style = MaterialTheme.typography.headlineLarge)
            Column(Modifier.weight(1f).padding(horizontal = 20.dp)) { FinanceSection(null, {}) }
            AgentNavigationBar(AgentPage.FINANCE, {}, windowInsets = WindowInsets(0, 0, 0, 0))
        }
    }
}

@Preview(name = "320dp · Assets", widthDp = 320, heightDp = 640, showBackground = true)
@Composable
private fun AssetsNavigationPreview() {
    MaterialTheme(colorScheme = AgentLight) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(AgentPage.ASSETS.title, Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge)
                AgentSettingsAction({})
            }
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                AssetsSelector(AgentPage.AUTO, {})
            }
            Column(Modifier.weight(1f).padding(horizontal = 20.dp)) { AutoSection(null, {}) }
            AgentNavigationBar(AgentPage.ASSETS, {}, windowInsets = WindowInsets(0, 0, 0, 0))
        }
    }
}
