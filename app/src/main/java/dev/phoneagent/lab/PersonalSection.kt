package dev.phoneagent.lab

import androidx.compose.runtime.Composable

/** Section-owned entry point. Implement feature detail routes here, not in the shared shell. */
@Composable
internal fun PersonalSection(detailKey: String?, navigate: (AgentRoute) -> Unit) {
    AgentSectionStatus(AgentSectionState.Unavailable(
        if (detailKey == null) "Щоденник, харчування, тренування та особисті цілі ще не підключені."
        else "Цей розділ ще недоступний."
    ))
}
