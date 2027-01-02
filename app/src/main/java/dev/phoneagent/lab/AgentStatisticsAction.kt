package dev.phoneagent.lab

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
internal fun StatisticsIconButton(description: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled,
        modifier = Modifier.semantics { contentDescription = description }) {
        val ink = LocalContentColor.current
        Canvas(Modifier.size(24.dp)) {
            val w = size.width / 24f
            listOf(10f, 17f, 7f).forEachIndexed { index, height ->
                drawRoundRect(ink, Offset((3f + 6.5f * index) * w, (21f - height) * w),
                    Size(4.5f * w, height * w), CornerRadius(w, w))
            }
        }
    }
}
