package lt.oranges.orangtask.tasks

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/** Text in a field that takes changes from other devices until something is typed here. */
internal class TypedText(private var saved: String, text: String = saved) {
    var text by mutableStateOf(text)

    fun follow(now: String) {
        if (now == saved) return
        if (text.trim() == saved.trim()) text = now
        saved = now
    }

    companion object {
        val Saver = listSaver<TypedText, String>({ listOf(it.saved, it.text) }, { TypedText(it[0], it[1]) })
    }
}

@Composable
internal fun rememberTypedText(saved: String, vararg keys: Any?): TypedText =
    rememberSaveable(*keys, saver = TypedText.Saver) { TypedText(saved) }.apply { follow(saved) }
