import QtQuick
import QtQuick.Controls.Basic
import QtQuick.Layouts
import OrangTask
import OrangTask.Core

Popup {
    id: root
    property string value: ""
    signal picked(string date)

    readonly property var loc: { I18n.revision; return Qt.locale(I18n.language) }
    property int month: new Date().getMonth()
    property int year: new Date().getFullYear()

    // MonthGrid only follows the locale, so the days are laid out here
    readonly property var days: {
        const lead = (new Date(year, month, 1).getDay() - Views.firstDayOfWeek + 7) % 7
        return Array.from({ length: 42 }, (_, i) => new Date(year, month, 1 - lead + i))
    }

    function iso(d) {
        const pad = (n) => (n < 10 ? "0" : "") + n
        return d.getFullYear() + "-" + pad(d.getMonth() + 1) + "-" + pad(d.getDate())
    }
    function shift(delta) {
        let m = month + delta
        year += Math.floor(m / 12)
        month = ((m % 12) + 12) % 12
    }

    onAboutToShow: {
        const d = value ? new Date(value + "T00:00:00") : new Date()
        month = d.getMonth()
        year = d.getFullYear()
    }

    padding: 12
    focus: true
    closePolicy: Popup.CloseOnEscape | Popup.CloseOnPressOutside
    background: Rectangle {
        color: Theme.surfaceRaised
        border.width: 1
        border.color: Theme.border
        radius: 4
    }

    contentItem: ColumnLayout {
        spacing: 8
        RowLayout {
            Layout.fillWidth: true
            IconButton { iconName: "chevron-left"; iconSize: 16; onClicked: root.shift(-1) }
            Text {
                Layout.fillWidth: true
                horizontalAlignment: Text.AlignHCenter
                text: root.loc.name.startsWith("zh") ? root.year + "年" + (root.month + 1) + "月"
                      : root.loc.standaloneMonthName(root.month, Locale.LongFormat) + " " + root.year
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontSm
                font.weight: Font.DemiBold
                font.capitalization: Font.Capitalize
                color: Theme.text
            }
            IconButton { iconName: "chevron-right"; iconSize: 16; onClicked: root.shift(1) }
        }
        GridLayout {
            Layout.fillWidth: true
            columns: 7
            columnSpacing: 2
            rowSpacing: 2
            Repeater {
                model: 7
                delegate: Text {
                    required property int index
                    Layout.fillWidth: true
                    Layout.bottomMargin: 6
                    text: root.loc.standaloneDayName((Views.firstDayOfWeek + index) % 7, Locale.ShortFormat)
                    horizontalAlignment: Text.AlignHCenter
                    font.family: Theme.fontFamily
                    font.pixelSize: 11
                    font.weight: Font.DemiBold
                    font.capitalization: Font.AllUppercase
                    color: Theme.textFaint
                }
            }
            Repeater {
                model: root.days
                delegate: AbstractButton {
                    id: day
                    required property var modelData
                    readonly property string dayIso: root.iso(modelData)
                    readonly property bool chosen: dayIso === root.value
                    readonly property bool today: dayIso === root.iso(new Date())
                    Layout.fillWidth: true
                    implicitWidth: 34
                    implicitHeight: 32
                    hoverEnabled: true
                    opacity: modelData.getMonth() === root.month ? 1 : 0.35
                    onClicked: {
                        root.picked(dayIso)
                        root.close()
                    }
                    background: Rectangle {
                        radius: 2
                        color: day.chosen ? Theme.accent : day.hovered ? Theme.hover : "transparent"
                        border.width: day.today && !day.chosen ? 1 : 0
                        border.color: Theme.accent
                    }
                    contentItem: Text {
                        text: day.modelData.getDate()
                        horizontalAlignment: Text.AlignHCenter
                        verticalAlignment: Text.AlignVCenter
                        font.family: Theme.fontFamily
                        font.pixelSize: Theme.fontSm
                        font.weight: day.chosen || day.today ? Font.DemiBold : Font.Normal
                        color: day.chosen ? "#ffffff" : Theme.text
                    }
                }
            }
        }
    }
}
