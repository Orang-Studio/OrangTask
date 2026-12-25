#include "core/I18n.h"

#include <QTest>

class TestI18n : public QObject
{
    Q_OBJECT

private slots:
    void pluralCategories_data()
    {
        QTest::addColumn<QString>("lang");
        QTest::addColumn<int>("n");
        QTest::addColumn<QString>("category");
        QTest::newRow("en 0") << "en" << 0 << "other";
        QTest::newRow("en 1") << "en" << 1 << "one";
        QTest::newRow("en 2") << "en" << 2 << "other";
        QTest::newRow("lt 1") << "lt" << 1 << "one";
        QTest::newRow("lt 21") << "lt" << 21 << "one";
        QTest::newRow("lt 11") << "lt" << 11 << "other";
        QTest::newRow("lt 2") << "lt" << 2 << "few";
        QTest::newRow("lt 9") << "lt" << 9 << "few";
        QTest::newRow("lt 12") << "lt" << 12 << "other";
        QTest::newRow("lt 22") << "lt" << 22 << "few";
        QTest::newRow("lt 10") << "lt" << 10 << "other";
        QTest::newRow("lt 0") << "lt" << 0 << "other";
        QTest::newRow("lt 111") << "lt" << 111 << "other";
        QTest::newRow("lv 0") << "lv" << 0 << "zero";
        QTest::newRow("lv 1") << "lv" << 1 << "one";
        QTest::newRow("lv 2") << "lv" << 2 << "other";
        QTest::newRow("lv 11") << "lv" << 11 << "zero";
        QTest::newRow("lv 21") << "lv" << 21 << "one";
        QTest::newRow("lv 30") << "lv" << 30 << "zero";
        QTest::newRow("pl 1") << "pl" << 1 << "one";
        QTest::newRow("pl 3") << "pl" << 3 << "few";
        QTest::newRow("pl 5") << "pl" << 5 << "many";
        QTest::newRow("pl 12") << "pl" << 12 << "many";
        QTest::newRow("pl 21") << "pl" << 21 << "many";
        QTest::newRow("pl 22") << "pl" << 22 << "few";
        QTest::newRow("ru 1") << "ru" << 1 << "one";
        QTest::newRow("ru 11") << "ru" << 11 << "many";
        QTest::newRow("ru 21") << "ru" << 21 << "one";
        QTest::newRow("ru 24") << "ru" << 24 << "few";
        QTest::newRow("uk 0") << "uk" << 0 << "many";
        QTest::newRow("uk 2") << "uk" << 2 << "few";
        QTest::newRow("uk 101") << "uk" << 101 << "one";
        QTest::newRow("zh 1") << "zh" << 1 << "other";
        QTest::newRow("it 1") << "it" << 1 << "one";
    }
    void pluralCategories()
    {
        QFETCH(QString, lang);
        QFETCH(int, n);
        QTEST(I18n::pluralCategory(lang, n), "category");
    }

    void englishPlurals()
    {
        I18n i;
        i.setPreference(QStringLiteral("en"));
        QCOMPARE(i.language(), QStringLiteral("en"));
        QCOMPARE(i.tc(QStringLiteral("desktop.time.minutesAgo"), 1), QStringLiteral("1 minute ago"));
        QCOMPARE(i.tc(QStringLiteral("desktop.time.minutesAgo"), 5), QStringLiteral("5 minutes ago"));
        // english has no few form so it falls back to other
        QCOMPARE(i.tc(QStringLiteral("desktop.time.minutesAgo"), 3), QStringLiteral("3 minutes ago"));
    }

    void lithuanianUsesFew()
    {
        I18n i;
        i.setPreference(QStringLiteral("lt"));
        QCOMPARE(i.tc(QStringLiteral("desktop.time.minutesAgo"), 1), QStringLiteral("prieš 1 minutę"));
        QCOMPARE(i.tc(QStringLiteral("desktop.time.minutesAgo"), 3), QStringLiteral("prieš 3 minutes"));
        QCOMPARE(i.tc(QStringLiteral("desktop.time.minutesAgo"), 10), QStringLiteral("prieš 10 minučių"));
        QCOMPARE(i.tc(QStringLiteral("desktop.time.minutesAgo"), 21), QStringLiteral("prieš 21 minutę"));
    }

    void desktopKeysOverlayWebCatalog()
    {
        I18n i;
        i.setPreference(QStringLiteral("en"));
        QVERIFY(i.t(QStringLiteral("common.settings")) != QStringLiteral("common.settings"));
        QVERIFY(i.t(QStringLiteral("desktop.shortcuts.quit")) != QStringLiteral("desktop.shortcuts.quit"));
        QCOMPARE(i.t(QStringLiteral("no.such.key")), QStringLiteral("no.such.key"));
    }

    void interpolation()
    {
        I18n i;
        i.setPreference(QStringLiteral("en"));
        const QString s = i.t(QStringLiteral("desktop.sync.failed"), {{QStringLiteral("error"), QStringLiteral("boom")}});
        QVERIFY(s.contains(QStringLiteral("boom")));
        QVERIFY(!s.contains(QStringLiteral("{error}")));
    }

    void catalogsHaveSameDesktopKeys()
    {
        I18n i;
        QCOMPARE(i.languages().size(), 9);
        QCOMPARE(i.endonym(QStringLiteral("zh")), QStringLiteral("简体中文"));
        for (const QString &lang : i.languages()) {
            i.setPreference(lang);
            QCOMPARE(i.language(), lang);
            for (const char *key : {"desktop.tray.dueToday_other", "desktop.settings.corner.auto",
                                    "desktop.settings.theme.system", "desktop.quickAdd.hint"})
                QVERIFY2(i.t(QLatin1String(key)) != QLatin1String(key), key);
        }
    }
};

QTEST_GUILESS_MAIN(TestI18n)
#include "tst_i18n.moc"
