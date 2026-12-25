package lt.oranges.orangtask.settings

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal const val MAX_IMPORT_BYTES = 64L * 1024 * 1024

/** The server needs at least one of these to import anything. */
internal fun isOrangTaskExport(text: String): Boolean {
    val data = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return false
    return listOf("lists", "tasks", "tags", "scratchpads")
        .any { key -> (data[key] as? JsonArray)?.any { it is JsonObject } == true }
}
