package dev.phoneagent.lab

import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp

// Keep controls and text on a tonal surface in both color schemes.
@Composable internal fun Modifier.tonalWash(active:Boolean=false):Modifier {
    val palette=MaterialTheme.colorScheme
    val base=if(active) palette.primaryContainer else palette.surface
    val start=if(active) base else lerp(base,palette.primaryContainer,.24f)
    val end=lerp(base,palette.tertiaryContainer,if(active) .82f else .18f)
    return background(Brush.linearGradient(listOf(start,base,end)))
}
