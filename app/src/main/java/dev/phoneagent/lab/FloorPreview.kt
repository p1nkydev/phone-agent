package dev.phoneagent.lab

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

// Layout preview only. Never map a thermostat to a room using a light name.
@Composable internal fun FloorPreview() {
    val type = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    Panel {
        Text("Тепла підлога",style=type.titleLarge,fontWeight=FontWeight.SemiBold)
        Text("Попередній вигляд · термостати ще не підключені",style=type.bodyMedium,color=colors.onSurfaceVariant)
        Text("Подача води   — °C   ·   вручну",style=type.labelLarge)
    }
    Text("Сценарії",style=type.titleMedium)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        listOf("Вдома","Ніч","Поза домом").forEach { label ->
            OutlinedButton({},Modifier.weight(1f),enabled=false,contentPadding=PaddingValues(4.dp)) {
                Text(label,style=type.labelMedium)
            }
        }
    }
    RoomGrid(listOf("Ванна","Вітальня","Кабінет","Коридор","Спальня")) { name ->
        Text(name,style=type.titleMedium,fontWeight=FontWeight.SemiBold)
        Text("— °C",style=type.headlineMedium,color=colors.primary)
        Text("Задана температура",style=type.labelSmall,color=colors.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
            IconButton({},enabled=false) { Text("−",style=type.titleLarge) }
            Text("—°",style=type.titleMedium)
            IconButton({},enabled=false) { Text("+",style=type.titleLarge) }
        }
    }
}
