package lt.oranges.orangtask.settings

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.io.ByteArrayOutputStream
import java.io.InputStream

internal const val MAX_IMPORT_BYTES = 64L * 1024 * 1024

internal class ImportTooBig : Exception()

/** Counts while reading, since some file apps do not tell the size. */
internal fun readExport(input: InputStream, max: Long = MAX_IMPORT_BYTES): String {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        if (out.size() + n > max) throw ImportTooBig()
        out.write(buffer, 0, n)
    }
    return out.toByteArray().toString(Charsets.UTF_8).removePrefix("\uFEFF")
}

/** The server needs at least one of these to import anything. */
internal fun isOrangTaskExport(text: String): Boolean {
    val data = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return false
    return listOf("lists", "tasks", "tags", "scratchpads")
        .any { key -> (data[key] as? JsonArray)?.any { it is JsonObject } == true }
}
