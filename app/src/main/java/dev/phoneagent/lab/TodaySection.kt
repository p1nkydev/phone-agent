package dev.phoneagent.lab

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Dashboard entry point; the Today feature owns its details and replaces this foundation body. */
@Composable
internal fun TodaySection(detailKey: String?, navigate: (AgentRoute) -> Unit) {
    AgentSectionStatus(AgentSectionState.Unavailable(
        if (detailKey == null) "Щоденні справи та огляд ще не підключені."
        else "Цей розділ ще недоступний."
    ))
    if (detailKey == null) Panel {
        OutlinedButton(onClick = { navigate(AgentRoute(AgentPage.HOUSE)) }, modifier = Modifier.fillMaxWidth()) {
            Text("Відкрити дім")
        }
        OutlinedButton(onClick = { navigate(AgentRoute(AgentPage.CALLS)) }, modifier = Modifier.fillMaxWidth()) {
            Text("Відкрити дзвінки")
        }
    }
}
