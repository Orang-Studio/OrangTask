package lt.oranges.orangtask.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import lt.oranges.orangtask.core.i18n.tr
import androidx.compose.ui.unit.dp
import lt.oranges.orangtask.R

val PRIORITIES = listOf("none", "low", "medium", "high")

fun priorityColor(priority: String): Color = when (priority) {
    "low" -> Color(0xFF3B82F6)
    "medium" -> Color(0xFFEAB308)
    "high" -> Color(0xFFEF4444)
    else -> Color(0xFF6B7280)
}

@Composable
fun priorityLabel(priority: String): String = when (priority) {
    "low" -> tr(R.string.priority_low)
    "medium" -> tr(R.string.priority_medium)
    "high" -> tr(R.string.priority_high)
    else -> tr(R.string.priority_none)
}

@Composable
fun PriorityDot(priority: String, modifier: Modifier = Modifier) {
    if (priority == "none" || priority.isEmpty()) return
    androidx.compose.foundation.layout.Box(
        modifier = modifier
            .size(8.dp)
            .background(priorityColor(priority), CircleShape),
    )
}

val LIST_COLORS = listOf(
    "#f97316", "#ef4444", "#eab308", "#22c55e",
    "#3b82f6", "#8b5cf6", "#ec4899", "#6b7280",
)

@Composable
fun colorName(hex: String): String = when (hex) {
    "#f97316" -> tr(R.string.color_orange)
    "#ef4444" -> tr(R.string.color_red)
    "#eab308" -> tr(R.string.color_yellow)
    "#22c55e" -> tr(R.string.color_green)
    "#3b82f6" -> tr(R.string.color_blue)
    "#8b5cf6" -> tr(R.string.color_purple)
    "#ec4899" -> tr(R.string.color_pink)
    "#6b7280" -> tr(R.string.color_gray)
    else -> "${tr(R.string.color_label)} $hex"
}

fun parseHexColor(hex: String?, fallback: Color): Color =
    hex?.let { runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull() } ?: fallback

@Composable
fun listColor(hex: String?): Color = parseHexColor(hex, MaterialTheme.colorScheme.onSurfaceVariant)
