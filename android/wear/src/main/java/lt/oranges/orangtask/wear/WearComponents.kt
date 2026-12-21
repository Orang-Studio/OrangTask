package lt.oranges.orangtask.wear

import android.app.Activity
import android.app.RemoteInput
import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.*
import androidx.wear.input.RemoteInputIntentHelper
import lt.oranges.orangtask.R
import lt.oranges.orangtask.core.i18n.tr
import lt.oranges.orangtask.ui.components.rememberHaptics

@Composable
fun WearTheme(content: @Composable () -> Unit) {
    MaterialTheme(colors = Colors(
        primary = Color(0xFFF97316), onPrimary = Color.Black,
        secondary = Color(0xFFFB923C), onSecondary = Color.Black,
        background = Color.Black, onBackground = Color(0xFFF8FAFC),
        surface = Color(0xFF20242B), onSurface = Color(0xFFF8FAFC),
        onSurfaceVariant = Color(0xFFCBD5E1), error = Color(0xFFFB7185),
    ), content = content)
}

/** Every item can scroll into the wide middle of a round screen, including the ends. */
@Composable
fun WearPage(
    title: String,
    onBack: (() -> Unit)? = null,
    content: ScalingLazyListScope.() -> Unit,
) {
    val state = key(title) { rememberScalingLazyListState(initialCenterItemIndex = 0) }
    val config = LocalConfiguration.current
    val side = config.screenWidthDp.dp * if (config.isScreenRound) 0.08f else 0.04f
    val ends = config.screenHeightDp.dp * if (config.isScreenRound) 0.24f else 0.16f
    Scaffold(
        timeText = { TimeText(modifier = Modifier.scrollAway(state)) },
        positionIndicator = { PositionIndicator(scalingLazyListState = state) },
    ) {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = state,
            autoCentering = null,
            contentPadding = PaddingValues(horizontal = side, vertical = ends),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item {
                Text(title, style = MaterialTheme.typography.title3,
                    textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp))
            }
            content()
            if (onBack != null) item {
                WearAction(tr(R.string.wear_back), icon = Icons.AutoMirrored.Filled.ArrowBack, onClick = onBack)
            }
        }
    }
}

@Composable
fun WearAction(
    label: String,
    secondary: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val haptics = rememberHaptics()
    val context = LocalContext.current
    Chip(
        onClick = { if (WearHapticPreferences.enabled(context)) haptics.tap(); onClick() },
        enabled = enabled,
        label = { Text(label, maxLines = 3, overflow = TextOverflow.Ellipsis) },
        secondaryLabel = secondary?.let { text -> { Text(text, maxLines = 2, overflow = TextOverflow.Ellipsis) } },
        icon = icon?.let { vector -> { Icon(vector, contentDescription = null, modifier = Modifier.size(20.dp)) } },
        colors = ChipDefaults.secondaryChipColors(),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    )
}

@Composable
fun WearMessage(text: String) {
    Text(text, style = MaterialTheme.typography.body2, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp))
}

private data class TextRequest(val label: String, val initial: String, val onResult: (String) -> Unit)

/** Wear's input activity offers the installed keyboard and dictation without a phone. */
@Composable
fun rememberWearTextInput(): (String, String, (String) -> Unit) -> Unit {
    var request by remember { mutableStateOf<TextRequest?>(null) }
    var fallback by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val pending = request
        request = null
        if (result.resultCode == Activity.RESULT_OK) {
            val value = result.data?.let(RemoteInput::getResultsFromIntent)?.getCharSequence("text")
            if (value != null) pending?.onResult?.invoke(value.toString())
        }
    }
    if (fallback && request != null) {
        val pending = request!!
        var draft by remember(pending) { mutableStateOf(pending.initial) }
        Dialog(onDismissRequest = { fallback = false; request = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                WearPage(pending.label) {
                    item {
                        BasicTextField(value = draft, onValueChange = { draft = it }, maxLines = 4,
                            textStyle = MaterialTheme.typography.body1.copy(color = Color.White),
                            cursorBrush = SolidColor(MaterialTheme.colors.primary),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp, max = 100.dp)
                                .background(MaterialTheme.colors.surface).padding(12.dp))
                    }
                    item { WearAction(tr(R.string.wear_save)) {
                        fallback = false; request = null; pending.onResult(draft)
                    } }
                    item { WearAction(tr(R.string.cancel)) { fallback = false; request = null } }
                }
            }
        }
    }
    return { label, initial, onResult ->
        request = TextRequest(label, initial, onResult)
        if (initial.isNotEmpty()) {
            // RemoteInput cannot prefill editable text. Preserve existing note
            // source/title in an editor, rather than offering it as a reply chip.
            fallback = true
        } else {
            val input = RemoteInput.Builder("text").setLabel(label).build()
            val intent = RemoteInputIntentHelper.createActionRemoteInputIntent()
            RemoteInputIntentHelper.putRemoteInputsExtra(intent, listOf(input))
            try { launcher.launch(intent) } catch (_: ActivityNotFoundException) { fallback = true }
        }
    }
}
