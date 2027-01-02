package dev.phoneagent.lab

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight

/** Shared presentation only. Sections own their data/StateFlow and decide which state is accurate. */
internal sealed interface AgentSectionState {
    data object Loading : AgentSectionState
    data class Empty(val description: String) : AgentSectionState
    data class Unavailable(val description: String) : AgentSectionState
    data class Offline(val description: String) : AgentSectionState
    data class Error(val description: String) : AgentSectionState
}

@Composable
internal fun AgentSectionStatus(state: AgentSectionState, onRetry: (() -> Unit)? = null) {
    val (title, description) = when (state) {
        AgentSectionState.Loading -> "Завантаження…" to "Отримую дані."
        is AgentSectionState.Empty -> "Поки що немає записів" to state.description
        is AgentSectionState.Unavailable -> "Дані не підключено" to state.description
        is AgentSectionState.Offline -> "Немає підключення" to state.description
        is AgentSectionState.Error -> "Не вдалося завантажити" to state.description
    }
    Panel {
        Text(title, modifier = Modifier.testTag("section-status"), style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold)
        Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium)
        if (state == AgentSectionState.Loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if ((state is AgentSectionState.Error || state is AgentSectionState.Offline) && onRetry != null) {
            OutlinedButton(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
                Text("Спробувати ще раз")
            }
        }
    }
}
