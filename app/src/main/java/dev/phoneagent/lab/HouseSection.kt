package dev.phoneagent.lab

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.koin.android.ext.android.get

private val houseTabs = listOf("Прибирання", "Світло", "Підлога")
private val houseSettings = listOf(AgentPage.VACUUM_SETTINGS, AgentPage.LIGHT_SETTINGS, AgentPage.FLOOR_SETTINGS)

@Composable
internal fun HouseToolbar(
    pager: PagerState, rock: RockControl, activity: BridgeActivity,
    statsTab: Int, selectStats: (Int) -> Unit, onNavigate: (AgentPage) -> Unit,
) {
    val tab = pager.settledPage.coerceIn(houseTabs.indices)
    // Lights deliberately do not expose a statistics action.
    if (tab != 1) StatisticsIconButton("Статистика · " + houseTabs[tab], !pager.isScrollInProgress) {
        selectStats(tab)
    }
    if (statsTab == 0 || statsTab == 2) {
        HomeStatistics(statsTab, rock, remember { activity.get<LightControl>() }) { selectStats(-1) }
    }
    IconButton(onClick = { onNavigate(houseSettings[tab]) }, enabled = !pager.isScrollInProgress) {
        Icon(Icons.Default.Settings, "Налаштування · " + houseTabs[tab])
    }
}

@Composable
internal fun ColumnScope.HouseSection(
    detailKey: String?, pager: PagerState, rock: RockControl, activity: BridgeActivity,
    navigate: (AgentRoute) -> Unit,
) {
    if (detailKey != null) {
        AgentSectionStatus(AgentSectionState.Unavailable("Цей розділ ще недоступний."))
        return
    }
    val pagerScope = rememberCoroutineScope()
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(28.dp)).padding(4.dp)) {
        houseTabs.forEachIndexed { i, label ->
            val chosen = pager.currentPage == i
            Surface(onClick = { pagerScope.launch { pager.animateScrollToPage(i) } },
                modifier = Modifier.weight(1f).semantics { selected = chosen }, shape = RoundedCornerShape(24.dp),
                color = if (chosen) MaterialTheme.colorScheme.surface else Color.Transparent) {
                Box(Modifier.then(if (chosen) Modifier.tonalWash() else Modifier).heightIn(min = 48.dp),
                    contentAlignment = Alignment.Center) {
                    Text(label, style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
    }
    HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth(),
        pageSpacing = 16.dp, verticalAlignment = Alignment.Top) { section ->
        when (section) {
            2 -> FloorScreen(remember { activity.get<LightControl>() }) { navigate(AgentRoute(AgentPage.LIGHT_SETTINGS)) }
            1 -> LightScreen(remember { activity.get<LightControl>() }) { navigate(AgentRoute(AgentPage.LIGHT_SETTINGS)) }
            else -> House(rock, activity) { navigate(AgentRoute(AgentPage.VACUUM_SETTINGS)) }
        }
    }
}

@Composable private fun HomeStatistics(tab:Int,rock:RockControl,control:LightControl,close:()->Unit) {
    if(tab==0) {
        val robot by rock.ui.collectAsStateWithLifecycle()
        val monitor by rock.cloth.state.collectAsStateWithLifecycle()
        val starting by rock.cloth.starting.collectAsStateWithLifecycle()
        if(robot.paired) {
            RobotStatsDialog(rock,!robot.busy && monitor==null && !starting,close)
            return
        }
    } else {
        val lights by control.ui.collectAsStateWithLifecycle()
        if(lights.paired) {
            run {
                val floors by control.floors.collectAsStateWithLifecycle()
                ComfortStats(control.heat,floors,close)
            }
            return
        }
    }
    AlertDialog(onDismissRequest=close,title={Text("Статистика")},
        text={ Text("Підключи "+(if(tab==0) "Roborock" else "Smart Life")+" в налаштуваннях цієї вкладки.") },
        confirmButton={ TextButton(close) { Text("Закрити") } })
}
