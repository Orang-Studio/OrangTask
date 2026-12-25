#pragma once

#include <QDateTime>
#include <QString>
#include <optional>

// finds spanish words for quick add and takes them out of the title
namespace QuickAddSpanish {

std::optional<QString> takePriority(QString &title);
std::optional<QString> takeRepeat(QString &title);
std::optional<QDateTime> takeDate(QString &title, const QDateTime &now, bool &hasDay);

}
