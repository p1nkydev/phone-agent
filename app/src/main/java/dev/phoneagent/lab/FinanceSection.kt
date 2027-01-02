package dev.phoneagent.lab

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

internal const val UTILITY_DETAIL = "utilities"

internal fun AgentRoute.isUtilityRoute() = page == AgentPage.FINANCE && detailKey == UTILITY_DETAIL

/** Finance-owned route; legacy utility data and storage remain unchanged. */
@Composable
internal fun FinanceSection(detailKey: String?, navigate: (AgentRoute) -> Unit,
                            utilityContent: @Composable () -> Unit = {}) {
    if (detailKey == UTILITY_DETAIL) {
        utilityContent()
        return
    }
    if (detailKey == null) {
        Panel {
            Text("Комуналка", style = MaterialTheme.typography.titleLarge)
            Text("Покази лічильників, тарифи, історія та статус оплати.",
                style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = { navigate(AgentRoute(AgentPage.FINANCE, UTILITY_DETAIL, "Комуналка")) },
                modifier = Modifier.fillMaxWidth().testTag("finance-utilities")) {
                Text("Відкрити рахунки")
            }
        }
    }
    AgentSectionStatus(AgentSectionState.Unavailable(
        if (detailKey == null) "Інші рахунки, витрати та фінансові цілі ще не підключені."
        else "Цей розділ ще недоступний."
    ))
}

@Composable
internal fun UtilityToolbar(onStats: () -> Unit, onAdd: () -> Unit) {
    StatisticsIconButton("Статистика · Комуналка", onClick = onStats)
    IconButton(onClick = onAdd) { Icon(Icons.Default.Add, "Додати послугу") }
}
