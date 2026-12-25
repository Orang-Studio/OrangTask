package lt.oranges.orangtask.tasks

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

internal class SpanishDate(val title: String, val due: ZonedDateTime, val hasDay: Boolean)

private const val DAY = "lunes|martes|miercoles|jueves|viernes|sabado|domingo"
private const val DAY_REPEAT = "(?:lunes|martes|miercoles|jueves|viernes|sabados?|domingos?)"
private const val MONTH =
    "enero|febrero|marzo|abril|mayo|junio|julio|agosto|septiembre|octubre|noviembre|diciembre"
private val DAYS = DAY.split('|')
private val MONTHS = MONTH.split('|')
private val DAY_CODES = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")

private const val ACCENTED = "áéíóúüñÁÉÍÓÚÜÑ"
private const val PLAIN = "aeiouunAEIOUUN"

// same length as the input so positions stay valid
private fun fold(text: String) = String(CharArray(text.length) { i ->
    val at = ACCENTED.indexOf(text[i])
    if (at < 0) text[i] else PLAIN[at]
})

private fun rx(pattern: String) =
    Regex("""(?:^|(?<=\s))$pattern(?=$|[\s.,;:!?])""", RegexOption.IGNORE_CASE)

private val PRIORITIES = listOf(
    rx("""(?:(?:con\s+)?(?:prioridad\s+alta|alta\s+prioridad)|urgente|!alta)""") to "high",
    rx("""(?:(?:con\s+)?(?:prioridad\s+media|media\s+prioridad)|!media)""") to "medium",
    rx("""(?:(?:con\s+)?(?:prioridad\s+baja|baja\s+prioridad)|!baja)""") to "low",
)

private val REPEATS = listOf(
    rx("""(?:(?:de\s+)?lunes\s+a\s+viernes|entre\s+semana|(?:cada\s+dia|todos\s+los\s+dias)\s+(?:habil(?:es)?|laborables?))""") to
        "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR",
    rx("""(?:cada\s+(?:dia|manana|tarde|noche)|todos\s+los\s+dias|todas\s+las\s+(?:mananas|tardes|noches)|diariamente|a\s+diario)""") to
        "FREQ=DAILY",
    rx("""(?:cada\s+semana|todas\s+las\s+semanas|semanalmente)""") to "FREQ=WEEKLY",
    rx("""(?:(?:el\s+)?ultimo\s+dia\s+de\s+(?:cada\s+mes|todos\s+los\s+meses)|(?:cada\s+ultimo\s+dia|todos\s+los\s+ultimos\s+dias)\s+del\s+mes)""") to "FREQ=MONTHLY;BYMONTHDAY=-1",
    rx("""(?:cada\s+mes|todos\s+los\s+meses|mensualmente)""") to "FREQ=MONTHLY",
    rx("""(?:cada\s+ano|todos\s+los\s+anos|anualmente)""") to "FREQ=YEARLY",
)
private val DAY_REPEATS =
    rx("""(?:todos\s+los|cada|los)\s+($DAY_REPEAT(?:(?:\s*,\s*|\s+y\s+)(?:los\s+)?$DAY_REPEAT)*)""")

internal fun spanishPriority(text: String): Pair<IntRange, String>? =
    PRIORITIES.firstNotNullOfOrNull { (regex, level) -> regex.find(fold(text))?.let { it.range to level } }

internal fun spanishRepeat(text: String): Pair<IntRange, String>? {
    val folded = fold(text)
    REPEATS.forEach { (regex, rule) -> regex.find(folded)?.let { return it.range to rule } }
    val match = DAY_REPEATS.find(folded) ?: return null
    val days = DAY_CODES.filterIndexed { i, _ -> match.groupValues[1].contains(DAYS[i], ignoreCase = true) }
    return match.range to "FREQ=WEEKLY;BYDAY=" + days.joinToString(",")
}

private const val PERIOD = """(?:de|por|a)\s+la\s+(manana|tarde|noche|madrugada)|del\s+(mediodia)"""
private const val TAIL = """(?:\s*(?:hs|h|horas?))?(?:\s*([ap])\.?\s?m\.?|\s+(?:$PERIOD))?"""
private val CLOCK =
    rx("""a\s+las?\s+(\d{1,2})(?:[:.](\d{2})|\s+(y\s+media|y\s+cuarto|menos\s+cuarto))?$TAIL""")
private val CLOCK_WITH_PERIOD =
    rx("""(\d{1,2})(?::(\d{2}))?()(?=\s*hs\b|\s+(?:de\s+la\s+(?:manana|tarde|noche|madrugada)|del\s+mediodia)\b)$TAIL""")
private val BARE_CLOCK = rx("""(\d{1,2})(?=:\d|\s*[ap]\.?\s?m\b)(?::(\d{2}))?()$TAIL""")
private val PART_OF_DAY = rx(
    """(?:(?:a|por|en)\s+la|(?:(?:para|de)\s+)?(esta)|al(?=\s+mediodia)|a(?=\s+medianoche))""" +
        """\s+(manana|tarde|noche|mediodia|medianoche)(?!\s+del?\b)""",
)
private val PART_HOURS = mapOf("manana" to 9, "mediodia" to 12, "tarde" to 15, "noche" to 20, "medianoche" to 0)

private fun clockOf(m: MatchResult, part: String?): LocalTime? {
    val (hourText, minuteText, fraction, ap, ofThe, noon) = m.destructured
    var hour = hourText.toInt()
    val minute = minuteText.toIntOrNull() ?: 0
    if (hour > 23 || minute > 59) return null
    val period = ofThe.ifEmpty { noon }.ifEmpty { null }
        ?: when (ap.lowercase()) {
            "a" -> "manana"
            "p" -> "tarde"
            else -> part
        }
    when (period?.lowercase()) {
        "manana", "madrugada" -> if (hour == 12) hour = 0
        "tarde" -> if (hour < 12) hour += 12
        "mediodia" -> if (hour < 4) hour += 12
        "noche" -> if (hour == 12) hour = 0 else if (hour in 6..11) hour += 12
    }
    val time = LocalTime.of(hour, minute)
    return when {
        fraction.isEmpty() -> time
        fraction.endsWith("media", ignoreCase = true) -> time.plusMinutes(30)
        fraction.startsWith("menos", ignoreCase = true) -> time.minusMinutes(15)
        else -> time.plusMinutes(15)
    }
}

private const val PREP = """(?:(?:para|antes(?:\s+de)?|hasta|de)\s+)?(?:(?:el|del|este)\s+)?"""

private fun count(text: String) = text.toLongOrNull() ?: 1

private class SpanishRule(pattern: String, val resolve: (MatchResult, LocalDate) -> LocalDate?) {
    val regex = rx(pattern)
}

private val RULES = listOf(
    SpanishRule("""${PREP}hoy(?:\s+mismo)?""") { _, today -> today },
    SpanishRule("""${PREP}pasado\s+manana""") { _, today -> today.plusDays(2) },
    // "la mañana" is the morning, not tomorrow
    SpanishRule("""(?:((?:la|una|esa|otra)\s+)|$PREP)manana(?:\s+mismo)?""") { m, today ->
        if (m.groupValues[1].isEmpty()) today.plusDays(1) else null
    },
    SpanishRule("""(?:(?:para|de|en)\s+)?(?:la\s+)?(?:proxima\s+semana|semana\s+(?:que\s+viene|proxima))""") { _, today ->
        today.plusWeeks(1)
    },
    SpanishRule("""$PREP(?:proximo\s+mes|mes\s+(?:que\s+viene|proximo))""") { _, today -> today.plusMonths(1) },
    SpanishRule("""(?:en|dentro\s+de)\s+(\d{1,4}|una?)\s*(dias?|semanas?|mes(?:es)?)""") { m, today ->
        val n = count(m.groupValues[1])
        when (m.groupValues[2].first().lowercaseChar()) {
            'd' -> today.plusDays(n)
            's' -> today.plusWeeks(n)
            else -> today.plusMonths(n)
        }
    },
    SpanishRule(
        """(?:(santo\s+)|$PREP)(proximo\s+)?($DAY)(\s+(?:que\s+viene|proximo))?""" +
            """(?!\s+(?:santo|negro|pasado(?!\s+manana))\b)""",
    ) { m, today ->
        val (saint, next, name, coming) = m.destructured
        val diff = (DAYS.indexOf(name.lowercase()) + DayOfWeek.MONDAY.value - today.dayOfWeek.value + 7) % 7
        when {
            saint.isNotEmpty() -> null
            diff == 0 && (next + coming).isNotEmpty() -> today.plusWeeks(1)
            else -> today.plusDays(diff.toLong())
        }
    },
    SpanishRule(
        """$PREP(?:(?:$DAY),?\s+)?(\d{1,2}(?:ro|º|°)?|primero)\s+(?:de\s+)?($MONTH|setiembre)""" +
            """(?:,?\s+(?:del?\s+)?(\d{4}))?""",
    ) { m, today ->
        val day = m.groupValues[1].takeWhile(Char::isDigit).toIntOrNull() ?: 1
        val name = m.groupValues[2].lowercase()
        val month = if (name == "setiembre") 9 else MONTHS.indexOf(name) + 1
        val year = m.groupValues[3].toIntOrNull()
        runCatching { LocalDate.of(year ?: today.year, month, day) }.getOrNull()
            ?.let { if (year == null && it < today) it.plusYears(1) else it }
    },
)

private val SOON = rx("""(?:en|dentro\s+de)\s+(\d{1,4}|una?|media)\s*(minutos?|min|horas?|hs|h)""")

private fun tidy(text: String) = text.replace(Regex("""\s{2,}"""), " ").trim { it.isWhitespace() || it == ',' }

internal fun spanishDate(input: String, now: ZonedDateTime): SpanishDate? {
    SOON.find(fold(input))?.let { m ->
        val (n, unit) = m.destructured
        val hours = unit.startsWith("h", ignoreCase = true)
        val minutes = when {
            n.startsWith("m", ignoreCase = true) -> if (hours) 30 else 1
            else -> count(n) * if (hours) 60 else 1
        }
        return SpanishDate(tidy(input.removeRange(m.range)), now.plusMinutes(minutes), true)
    }

    var title = input
    val part = PART_OF_DAY.find(fold(title))
    if (part != null) title = title.removeRange(part.range)
    val partName = part?.groupValues?.get(2)?.lowercase()

    var clock: LocalTime? = null
    fun takeClock(regex: Regex) {
        if (clock != null) return
        val m = regex.find(fold(title)) ?: return
        clock = clockOf(m, partName) ?: return
        title = title.removeRange(m.range)
    }
    takeClock(CLOCK)
    takeClock(CLOCK_WITH_PERIOD)

    val folded = fold(title)
    val today = now.toLocalDate()
    val (range, date) = RULES
        .mapNotNull { rule ->
            val m = rule.regex.find(folded) ?: return@mapNotNull null
            rule.resolve(m, today)?.let { m.range to it }
        }
        .minWithOrNull(compareBy({ it.first.first }, { -it.first.last }))
        ?: (null to null)
    if (range != null) {
        title = title.removeRange(range)
        takeClock(BARE_CLOCK)
    }
    if (clock == null && partName != null) clock = LocalTime.of(PART_HOURS.getValue(partName), 0)
    if (date == null && clock == null) return null

    var due = (date ?: today).atTime(clock ?: LocalTime.of(23, 59)).atZone(now.zone)
    val hasDay = date != null || !part?.groupValues?.get(1).isNullOrEmpty()
    if (!hasDay && due <= now) due = due.plusDays(1)
    return SpanishDate(tidy(title), due, hasDay)
}
