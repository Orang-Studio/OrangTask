#include "core/QuickAddParser.h"

#include <QTest>

static const QDateTime NOW(QDate(2026, 9, 23), QTime(10, 0));

class TestQuickAddParser : public QObject
{
    Q_OBJECT

private slots:
    void plainTitle()
    {
        const auto p = QuickAddParser::parse(QStringLiteral("Buy milk"), NOW);
        QCOMPARE(p.title, QStringLiteral("Buy milk"));
        QVERIFY(!p.dueAt.isValid());
        QCOMPARE(p.priority, QStringLiteral("none"));
        QVERIFY(p.recurrenceRule.isEmpty());
    }

    void priority_data()
    {
        QTest::addColumn<QString>("input");
        QTest::addColumn<QString>("priority");
        QTest::addColumn<QString>("title");
        QTest::newRow("!high") << "report !high" << "high" << "report";
        QTest::newRow("p2") << "p2 call mom" << "medium" << "call mom";
        QTest::newRow("urgent") << "Urgent fix login" << "high" << "fix login";
        QTest::newRow("low priority") << "tidy desk low priority" << "low" << "tidy desk";
        QTest::newRow("not a word boundary") << "ship v2p1 build" << "none" << "ship v2p1 build";
    }
    void priority()
    {
        QFETCH(QString, input);
        const auto p = QuickAddParser::parse(input, NOW);
        QTEST(p.priority, "priority");
        QTEST(p.title, "title");
    }

    void dates_data()
    {
        QTest::addColumn<QString>("input");
        QTest::addColumn<QDateTime>("due");
        QTest::addColumn<QString>("title");
        QTest::newRow("today") << "pay rent today" << QDateTime(QDate(2026, 9, 23), QTime(23, 59)) << "pay rent";
        QTest::newRow("tomorrow 5pm") << "gym tomorrow 5pm" << QDateTime(QDate(2026, 9, 24), QTime(17, 0)) << "gym";
        QTest::newRow("tonight") << "movie tonight" << QDateTime(QDate(2026, 9, 23), QTime(20, 0)) << "movie";
        QTest::newRow("friday 3pm") << "report friday 3pm" << QDateTime(QDate(2026, 9, 25), QTime(15, 0)) << "report";
        QTest::newRow("same weekday is today") << "standup wed" << QDateTime(QDate(2026, 9, 23), QTime(23, 59)) << "standup";
        QTest::newRow("next wed") << "standup next wed" << QDateTime(QDate(2026, 9, 30), QTime(23, 59)) << "standup";
        QTest::newRow("on monday at 9:30") << "dentist on monday at 9:30" << QDateTime(QDate(2026, 9, 28), QTime(9, 30)) << "dentist";
        QTest::newRow("oct 3") << "party oct 3" << QDateTime(QDate(2026, 10, 3), QTime(23, 59)) << "party";
        QTest::newRow("3rd october") << "party 3rd october" << QDateTime(QDate(2026, 10, 3), QTime(23, 59)) << "party";
        QTest::newRow("past date rolls to next year") << "taxes jan 5" << QDateTime(QDate(2027, 1, 5), QTime(23, 59)) << "taxes";
        QTest::newRow("explicit year") << "renew mar 1, 2028" << QDateTime(QDate(2028, 3, 1), QTime(23, 59)) << "renew";
        QTest::newRow("in 3 days") << "follow up in 3 days" << QDateTime(QDate(2026, 9, 26), QTime(23, 59)) << "follow up";
        QTest::newRow("in 2 hours") << "call back in 2 hours" << QDateTime(QDate(2026, 9, 23), QTime(12, 0)) << "call back";
        QTest::newRow("standalone later time is today") << "lunch at noon" << QDateTime(QDate(2026, 9, 23), QTime(12, 0)) << "lunch";
        QTest::newRow("standalone earlier time is tomorrow") << "run 7am" << QDateTime(QDate(2026, 9, 24), QTime(7, 0)) << "run";
        QTest::newRow("12am is midnight") << "backup tomorrow 12am" << QDateTime(QDate(2026, 9, 24), QTime(0, 0)) << "backup";
    }
    void dates()
    {
        QFETCH(QString, input);
        const auto p = QuickAddParser::parse(input, NOW);
        QTEST(p.dueAt, "due");
        QTEST(p.title, "title");
    }

    void recurrence_data()
    {
        QTest::addColumn<QString>("input");
        QTest::addColumn<QString>("rule");
        QTest::addColumn<QString>("title");
        QTest::newRow("daily") << "water plants daily" << "FREQ=DAILY" << "water plants";
        QTest::newRow("every monday") << "review every monday" << "FREQ=WEEKLY;BYDAY=MO" << "review";
        QTest::newRow("weekdays") << "standup weekdays" << "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR" << "standup";
    }
    void recurrence()
    {
        QFETCH(QString, input);
        const auto p = QuickAddParser::parse(input, NOW);
        QTEST(p.recurrenceRule, "rule");
        QTEST(p.title, "title");
    }

    // the same examples run on web and android
    void spanish_data()
    {
        QTest::addColumn<QString>("title");
        QTest::addColumn<QString>("due");
        QTest::addColumn<QString>("priority");
        QTest::addColumn<QString>("rule");
        QTest::newRow("pagar alquiler mañana a las 9") << "pagar alquiler" << "2026-09-24 09:00" << "none" << "";
        QTest::newRow("informe viernes prioridad alta") << "informe" << "2026-09-25 23:59" << "high" << "";
        QTest::newRow("Pagar luz HOY") << "Pagar luz" << "2026-09-23 23:59" << "none" << "";
        QTest::newRow("llamar a Ana pasado mañana") << "llamar a Ana" << "2026-09-25 23:59" << "none" << "";
        QTest::newRow("médico el miércoles 9:30") << "médico" << "2026-09-23 09:30" << "none" << "";
        QTest::newRow("medico miercoles") << "medico" << "2026-09-23 23:59" << "none" << "";
        QTest::newRow("MÉDICO PRÓXIMO MIÉRCOLES") << "MÉDICO" << "2026-09-30 23:59" << "none" << "";
        QTest::newRow("compras sábado") << "compras" << "2026-09-26 23:59" << "none" << "";
        QTest::newRow("compras el sabado que viene") << "compras" << "2026-09-26 23:59" << "none" << "";
        QTest::newRow("entregar en 3 días") << "entregar" << "2026-09-26 23:59" << "none" << "";
        QTest::newRow("entregar en 3 dias") << "entregar" << "2026-09-26 23:59" << "none" << "";
        QTest::newRow("volver en una semana") << "volver" << "2026-09-30 23:59" << "none" << "";
        QTest::newRow("llamar en 2 horas") << "llamar" << "2026-09-23 12:00" << "none" << "";
        QTest::newRow("llamar en media hora") << "llamar" << "2026-09-23 10:30" << "none" << "";
        QTest::newRow("turno la semana que viene") << "turno" << "2026-09-30 23:59" << "none" << "";
        QTest::newRow("turno el mes que viene") << "turno" << "2026-10-23 23:59" << "none" << "";
        QTest::newRow("cena a las 9 de la noche") << "cena" << "2026-09-23 21:00" << "none" << "";
        QTest::newRow("cena mañana 9 de la noche") << "cena" << "2026-09-24 21:00" << "none" << "";
        QTest::newRow("cena esta noche a las 9") << "cena" << "2026-09-23 21:00" << "none" << "";
        QTest::newRow("cena esta noche") << "cena" << "2026-09-23 20:00" << "none" << "";
        QTest::newRow("correr mañana a la mañana") << "correr" << "2026-09-24 09:00" << "none" << "";
        QTest::newRow("correr mañana por la mañana") << "correr" << "2026-09-24 09:00" << "none" << "";
        QTest::newRow("correr a la mañana") << "correr" << "2026-09-24 09:00" << "none" << "";
        QTest::newRow("correr a las 7 de la mañana") << "correr" << "2026-09-24 07:00" << "none" << "";
        QTest::newRow("siesta el lunes a la tarde") << "siesta" << "2026-09-28 15:00" << "none" << "";
        QTest::newRow("reunión a las 15:30 el viernes") << "reunión" << "2026-09-25 15:30" << "none" << "";
        QTest::newRow("reunión mañana 21hs") << "reunión" << "2026-09-24 21:00" << "none" << "";
        QTest::newRow("reunión mañana 5pm") << "reunión" << "2026-09-24 17:00" << "none" << "";
        QTest::newRow("almuerzo a la 1 y media de la tarde") << "almuerzo" << "2026-09-23 13:30" << "none" << "";
        QTest::newRow("tren a las 9 menos cuarto") << "tren" << "2026-09-24 08:45" << "none" << "";
        QTest::newRow("fiesta el 15 de enero") << "fiesta" << "2027-01-15 23:59" << "none" << "";
        QTest::newRow("fiesta el lunes 5 de octubre a las 20") << "fiesta" << "2026-10-05 20:00" << "none" << "";
        QTest::newRow("renovar 1 de marzo de 2028") << "renovar" << "2028-03-01 23:59" << "none" << "";
        QTest::newRow("antes del viernes enviar factura") << "enviar factura" << "2026-09-25 23:59" << "none" << "";
        QTest::newRow("mañana, llamar al banco") << "llamar al banco" << "2026-09-24 23:59" << "none" << "";
        QTest::newRow("regar cada día") << "regar" << "" << "none" << "FREQ=DAILY";
        QTest::newRow("regar todos los días a las 9") << "regar" << "2026-09-24 09:00" << "none" << "FREQ=DAILY";
        QTest::newRow("regar cada mañana") << "regar" << "" << "none" << "FREQ=DAILY";
        QTest::newRow("gimnasio todos los lunes") << "gimnasio" << "" << "none" << "FREQ=WEEKLY;BYDAY=MO";
        QTest::newRow("gimnasio cada miércoles") << "gimnasio" << "" << "none" << "FREQ=WEEKLY;BYDAY=WE";
        QTest::newRow("gimnasio los lunes y jueves") << "gimnasio" << "" << "none" << "FREQ=WEEKLY;BYDAY=MO,TH";
        QTest::newRow("oficina de lunes a viernes") << "oficina" << "" << "none" << "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR";
        QTest::newRow("pagar alquiler cada mes") << "pagar alquiler" << "" << "none" << "FREQ=MONTHLY";
        QTest::newRow("seguro cada año") << "seguro" << "" << "none" << "FREQ=YEARLY";
        QTest::newRow("urgente llamar a mamá") << "llamar a mamá" << "" << "high" << "";
        QTest::newRow("ordenar prioridad media") << "ordenar" << "" << "medium" << "";
        QTest::newRow("ordenar baja prioridad") << "ordenar" << "" << "low" << "";
        QTest::newRow("Comprar pan") << "Comprar pan" << "" << "none" << "";
        QTest::newRow("Llamar a Mar") << "Llamar a Mar" << "" << "none" << "";
        QTest::newRow("Comprar 2 cosas") << "Comprar 2 cosas" << "" << "none" << "";
        QTest::newRow("Viaje de 3 días") << "Viaje de 3 días" << "" << "none" << "";
        QTest::newRow("Viaje a Santo Domingo") << "Viaje a Santo Domingo" << "" << "none" << "";
        QTest::newRow("Tomarse la mañana libre") << "Tomarse la mañana libre" << "" << "none" << "";
        QTest::newRow("Organizar viernes santo") << "Organizar viernes santo" << "" << "none" << "";
        QTest::newRow("Leer el diario") << "Leer el diario" << "" << "none" << "";
        QTest::newRow("Avenida Insurgentes 300") << "Avenida Insurgentes 300" << "" << "none" << "";
        QTest::newRow("Mayo y ketchup") << "Mayo y ketchup" << "" << "none" << "";
        QTest::newRow("Informe del jueves pasado") << "Informe del jueves pasado" << "" << "none" << "";
        QTest::newRow("Preparar informe semanal") << "Preparar informe semanal" << "" << "none" << "";
        QTest::newRow("Ir a la noche de los museos") << "Ir a la noche de los museos" << "" << "none" << "";
        QTest::newRow("gym tomorrow 5pm") << "gym" << "2026-09-24 17:00" << "none" << "";
        QTest::newRow("call Domingo tomorrow 9am") << "call Domingo" << "2026-09-24 09:00" << "none" << "";
        QTest::newRow("dentist on monday at 9:30") << "dentist" << "2026-09-28 09:30" << "none" << "";
    }
    void spanish()
    {
        const auto p = QuickAddParser::parse(QString::fromUtf8(QTest::currentDataTag()), NOW);
        QTEST(p.title, "title");
        QTEST(p.dueAt.toString(QStringLiteral("yyyy-MM-dd HH:mm")), "due");
        QTEST(p.priority, "priority");
        QTEST(p.recurrenceRule, "rule");
    }

    void everything()
    {
        const auto p = QuickAddParser::parse(QStringLiteral("Send invoice by fri 9am p1"), NOW);
        QCOMPARE(p.title, QStringLiteral("Send invoice"));
        QCOMPARE(p.priority, QStringLiteral("high"));
        QCOMPARE(p.dueAt, QDateTime(QDate(2026, 9, 25), QTime(9, 0)));
    }
};

QTEST_GUILESS_MAIN(TestQuickAddParser)
#include "tst_quickaddparser.moc"
