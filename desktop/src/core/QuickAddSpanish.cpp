#include "QuickAddSpanish.h"

#include <QHash>
#include <QRegularExpression>
#include <QStringList>
#include <QTimeZone>

namespace {

const QString DAY = QStringLiteral("lunes|martes|miercoles|jueves|viernes|sabado|domingo");
const QString DAY_REPEAT = QStringLiteral("(?:lunes|martes|miercoles|jueves|viernes|sabados?|domingos?)");
const QString MONTH = QStringLiteral(
    "enero|febrero|marzo|abril|mayo|junio|julio|agosto|septiembre|octubre|noviembre|diciembre");
const QStringList DAYS = DAY.split(QLatin1Char('|'));
const QStringList MONTHS = MONTH.split(QLatin1Char('|'));

// same length as the input so positions stay valid
QString fold(QString text)
{
    static const QString accented = QStringLiteral("áéíóúüñÁÉÍÓÚÜÑ");
    static const QString plain = QStringLiteral("aeiouunAEIOUUN");
    for (QChar &c : text) {
        const qsizetype at = accented.indexOf(c);
        if (at >= 0)
            c = plain.at(at);
    }
    return text;
}

QRegularExpression rx(const QString &pattern)
{
    return QRegularExpression(QStringLiteral(R"((?:^|(?<=\s)))") + pattern + QStringLiteral(R"((?=$|[\s.,;:!?]))"),
                              QRegularExpression::CaseInsensitiveOption);
}

struct Pattern
{
    QRegularExpression regex;
    QString value;
};

void cut(QString &text, const QRegularExpressionMatch &m)
{
    text.remove(m.capturedStart(0), m.capturedLength(0));
}

std::optional<QString> take(QString &title, const QList<Pattern> &patterns)
{
    const QString folded = fold(title);
    for (const auto &p : patterns) {
        const auto m = p.regex.match(folded);
        if (!m.hasMatch())
            continue;
        cut(title, m);
        title = title.trimmed();
        return p.value;
    }
    return std::nullopt;
}

const QString PERIOD = QStringLiteral(R"((?:de|por|a)\s+la\s+(manana|tarde|noche|madrugada)|del\s+(mediodia))");
const QString TAIL = QStringLiteral(R"((?:\s*(?:hs|h|horas?))?(?:\s*([ap])\.?\s?m\.?|\s+(?:)") + PERIOD
    + QStringLiteral("))?");
const QString PREP = QStringLiteral(R"((?:(?:para|antes(?:\s+de)?|hasta|de)\s+)?(?:(?:el|del|este)\s+)?)");

std::optional<QTime> clockOf(const QRegularExpressionMatch &m, const QString &part)
{
    int hour = m.captured(1).toInt();
    const int minute = m.captured(2).toInt();
    if (hour > 23 || minute > 59)
        return std::nullopt;
    const QString fraction = m.captured(3).toLower();
    const QString ap = m.captured(4).toLower();
    QString period = (m.captured(5) + m.captured(6)).toLower();
    if (period.isEmpty())
        period = ap == QLatin1String("a") ? QStringLiteral("manana") : ap == QLatin1String("p") ? QStringLiteral("tarde") : part;

    if (period == QLatin1String("manana") || period == QLatin1String("madrugada")) {
        if (hour == 12)
            hour = 0;
    } else if (period == QLatin1String("tarde")) {
        if (hour < 12)
            hour += 12;
    } else if (period == QLatin1String("mediodia")) {
        if (hour < 4)
            hour += 12;
    } else if (period == QLatin1String("noche")) {
        if (hour == 12)
            hour = 0;
        else if (hour > 5 && hour < 12)
            hour += 12;
    }
    const QTime time(hour, minute);
    if (fraction.isEmpty())
        return time;
    if (fraction.startsWith(QLatin1String("menos")))
        return time.addSecs(-15 * 60);
    return time.addSecs((fraction.endsWith(QLatin1String("media")) ? 30 : 15) * 60);
}

// "una" is 1
int count(const QString &text)
{
    bool ok = false;
    const int n = text.toInt(&ok);
    return ok ? n : 1;
}

struct Rule
{
    QRegularExpression regex;
    QDate (*resolve)(const QRegularExpressionMatch &, const QDate &);
};

const QList<Rule> &rules()
{
    using Match = QRegularExpressionMatch;
    static const QList<Rule> list = {
        {rx(PREP + QStringLiteral(R"(hoy(?:\s+mismo)?)")), [](const Match &, const QDate &today) { return today; }},
        {rx(PREP + QStringLiteral(R"(pasado\s+manana)")), [](const Match &, const QDate &today) { return today.addDays(2); }},
        // "la mañana" is the morning, not tomorrow
        {rx(QStringLiteral(R"((?:((?:la|una|esa|otra)\s+)|)") + PREP + QStringLiteral(R"()manana(?:\s+mismo)?)")),
         [](const Match &m, const QDate &today) { return m.captured(1).isEmpty() ? today.addDays(1) : QDate(); }},
        {rx(QStringLiteral(R"((?:(?:para|de|en)\s+)?(?:la\s+)?(?:proxima\s+semana|semana\s+(?:que\s+viene|proxima)))")),
         [](const Match &, const QDate &today) { return today.addDays(7); }},
        {rx(PREP + QStringLiteral(R"((?:proximo\s+mes|mes\s+(?:que\s+viene|proximo)))")),
         [](const Match &, const QDate &today) { return today.addMonths(1); }},
        {rx(QStringLiteral(R"((?:en|dentro\s+de)\s+(\d{1,4}|una?)\s*(dias?|semanas?|mes(?:es)?))")),
         [](const Match &m, const QDate &today) {
             const int n = count(m.captured(1));
             const QChar unit = m.captured(2).at(0).toLower();
             if (unit == QLatin1Char('m'))
                 return today.addMonths(n);
             return today.addDays(unit == QLatin1Char('s') ? 7 * n : n);
         }},
        {rx(QStringLiteral(R"((?:(santo\s+)|)") + PREP + QStringLiteral(R"()(proximo\s+)?()") + DAY
            + QStringLiteral(R"()(\s+(?:que\s+viene|proximo))?(?!\s+(?:santo|negro|pasado(?!\s+manana))\b))")),
         [](const Match &m, const QDate &today) {
             if (!m.captured(1).isEmpty())
                 return QDate();
             int diff = (int(DAYS.indexOf(m.captured(3).toLower())) + 1 - today.dayOfWeek() + 7) % 7;
             if (diff == 0 && !(m.captured(2) + m.captured(4)).isEmpty())
                 diff = 7;
             return today.addDays(diff);
         }},
        {rx(PREP + QStringLiteral("(?:(?:") + DAY + QStringLiteral(R"(),?\s+)?(\d{1,2}(?:ro|º|°)?|primero)\s+(?:de\s+)?()")
            + MONTH + QStringLiteral(R"(|setiembre)(?:,?\s+(?:del?\s+)?(\d{4}))?)")),
         [](const Match &m, const QDate &today) {
             static const QRegularExpression notDigit(QStringLiteral("[^0-9]"));
             const int day = count(m.captured(1).remove(notDigit));
             const QString name = m.captured(2).toLower();
             const int month = name == QLatin1String("setiembre") ? 9 : int(MONTHS.indexOf(name)) + 1;
             const bool hasYear = !m.captured(3).isEmpty();
             const QDate date(hasYear ? m.captured(3).toInt() : today.year(), month, day);
             return !hasYear && date.isValid() && date < today ? date.addYears(1) : date;
         }},
    };
    return list;
}

QString tidy(const QString &text)
{
    static const QRegularExpression spaces(QStringLiteral(R"(\s{2,})"));
    static const QRegularExpression edges(QStringLiteral(R"(^[\s,]+|[\s,]+$)"));
    return QString(text).replace(spaces, QStringLiteral(" ")).remove(edges);
}

} // namespace

std::optional<QString> QuickAddSpanish::takePriority(QString &title)
{
    static const QList<Pattern> patterns = {
        {rx(QStringLiteral(R"((?:(?:con\s+)?(?:prioridad\s+alta|alta\s+prioridad)|urgente|!alta))")), QStringLiteral("high")},
        {rx(QStringLiteral(R"((?:(?:con\s+)?(?:prioridad\s+media|media\s+prioridad)|!media))")), QStringLiteral("medium")},
        {rx(QStringLiteral(R"((?:(?:con\s+)?(?:prioridad\s+baja|baja\s+prioridad)|!baja))")), QStringLiteral("low")},
    };
    return take(title, patterns);
}

std::optional<QString> QuickAddSpanish::takeRepeat(QString &title)
{
    static const QList<Pattern> patterns = {
        {rx(QStringLiteral(R"((?:(?:de\s+)?lunes\s+a\s+viernes|entre\s+semana|(?:cada\s+dia|todos\s+los\s+dias)\s+(?:habil(?:es)?|laborables?)))")),
         QStringLiteral("FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR")},
        {rx(QStringLiteral(R"((?:cada\s+(?:dia|manana|tarde|noche)|todos\s+los\s+dias|todas\s+las\s+(?:mananas|tardes|noches)|diariamente|a\s+diario))")),
         QStringLiteral("FREQ=DAILY")},
        {rx(QStringLiteral(R"((?:cada\s+semana|todas\s+las\s+semanas|semanalmente))")), QStringLiteral("FREQ=WEEKLY")},
        {rx(QStringLiteral(R"((?:(?:el\s+)?ultimo\s+dia\s+de\s+(?:cada\s+mes|todos\s+los\s+meses)|(?:cada\s+ultimo\s+dia|todos\s+los\s+ultimos\s+dias)\s+del\s+mes))")),
         QStringLiteral("FREQ=MONTHLY;BYMONTHDAY=-1")},
        {rx(QStringLiteral(R"((?:cada\s+mes|todos\s+los\s+meses|mensualmente))")), QStringLiteral("FREQ=MONTHLY")},
        {rx(QStringLiteral(R"((?:cada\s+ano|todos\s+los\s+anos|anualmente))")), QStringLiteral("FREQ=YEARLY")},
    };
    static const QRegularExpression days = rx(QStringLiteral(R"((?:todos\s+los|cada|los)\s+()") + DAY_REPEAT
        + QStringLiteral(R"((?:(?:\s*,\s*|\s+y\s+)(?:los\s+)?)") + DAY_REPEAT + QStringLiteral(")*)"));

    if (const auto rule = take(title, patterns))
        return rule;
    const auto m = days.match(fold(title));
    if (!m.hasMatch())
        return std::nullopt;
    static const char *const codes[] = {"MO", "TU", "WE", "TH", "FR", "SA", "SU"};
    QStringList named;
    for (int i = 0; i < 7; ++i) {
        if (m.captured(1).contains(DAYS.at(i), Qt::CaseInsensitive))
            named.append(QLatin1String(codes[i]));
    }
    cut(title, m);
    title = title.trimmed();
    return QStringLiteral("FREQ=WEEKLY;BYDAY=") + named.join(QLatin1Char(','));
}

std::optional<QDateTime> QuickAddSpanish::takeDate(QString &input, const QDateTime &now, bool &hasDay)
{
    static const QRegularExpression soon = rx(
        QStringLiteral(R"((?:en|dentro\s+de)\s+(\d{1,4}|una?|media)\s*(minutos?|min|horas?|hs|h))"));
    static const QRegularExpression fullClock = rx(
        QStringLiteral(R"(a\s+las?\s+(\d{1,2})(?:[:.](\d{2})|\s+(y\s+media|y\s+cuarto|menos\s+cuarto))?)") + TAIL);
    static const QRegularExpression clockWithPeriod = rx(
        QStringLiteral(R"((\d{1,2})(?::(\d{2}))?()(?=\s*hs\b|\s+(?:de\s+la\s+(?:manana|tarde|noche|madrugada)|del\s+mediodia)\b))") + TAIL);
    static const QRegularExpression bareClock = rx(
        QStringLiteral(R"((\d{1,2})(?=:\d|\s*[ap]\.?\s?m\b)(?::(\d{2}))?())") + TAIL);
    static const QRegularExpression partOfDay = rx(QStringLiteral(
        R"((?:(?:a|por|en)\s+la|(?:(?:para|de)\s+)?(esta)|al(?=\s+mediodia)|a(?=\s+medianoche))\s+(manana|tarde|noche|mediodia|medianoche)(?!\s+del?\b))"));
    static const QHash<QString, int> partHours = {
        {QStringLiteral("manana"), 9}, {QStringLiteral("mediodia"), 12}, {QStringLiteral("tarde"), 15},
        {QStringLiteral("noche"), 20}, {QStringLiteral("medianoche"), 0},
    };

    QString title = input;
    if (const auto m = soon.match(fold(title)); m.hasMatch()) {
        const bool hours = m.captured(2).startsWith(QLatin1Char('h'), Qt::CaseInsensitive);
        const int minutes = m.captured(1).startsWith(QLatin1Char('m'), Qt::CaseInsensitive)
            ? (hours ? 30 : 1) : count(m.captured(1)) * (hours ? 60 : 1);
        cut(title, m);
        input = tidy(title);
        hasDay = true;
        return now.addSecs(minutes * 60);
    }

    const auto part = partOfDay.match(fold(title));
    const QString partName = part.captured(2).toLower();
    if (part.hasMatch())
        cut(title, part);

    std::optional<QTime> clock;
    const auto takeClock = [&](const QRegularExpression &regex) {
        if (clock)
            return;
        const auto m = regex.match(fold(title));
        if (m.hasMatch() && (clock = clockOf(m, partName)))
            cut(title, m);
    };
    takeClock(fullClock);
    takeClock(clockWithPeriod);

    QDate date;
    QRegularExpressionMatch best;
    const QString folded = fold(title);
    for (const auto &rule : rules()) {
        const auto m = rule.regex.match(folded);
        const QDate found = m.hasMatch() ? rule.resolve(m, now.date()) : QDate();
        if (!found.isValid())
            continue;
        if (!date.isValid() || m.capturedStart(0) < best.capturedStart(0)
            || (m.capturedStart(0) == best.capturedStart(0) && m.capturedEnd(0) > best.capturedEnd(0))) {
            date = found;
            best = m;
        }
    }
    const bool hasDate = date.isValid();
    if (hasDate) {
        cut(title, best);
        takeClock(bareClock);
    }
    if (!clock && part.hasMatch())
        clock = QTime(partHours.value(partName), 0);
    if (!hasDate && !clock)
        return std::nullopt;

    QDateTime due(hasDate ? date : now.date(), clock.value_or(QTime(23, 59)), now.timeZone());
    hasDay = hasDate || !part.captured(1).isEmpty();
    if (!hasDay && due <= now)
        due = due.addDays(1);
    input = tidy(title);
    return due;
}
