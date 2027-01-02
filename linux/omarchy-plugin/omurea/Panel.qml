import QtQuick
import QtQuick.Controls
import QtQuick.Layouts
import Quickshell
import Quickshell.Io
import Quickshell.Wayland
import qs.Commons
import qs.Commons as Commons
import qs.Ui

// Omurea: Thurea, made for Omarchy. In the bar: whether this computer is protected, the verse of
// the day, the family, phone setup by QR code, and Thurea's settings. Everything comes from the
// `thurea` command (Thurea's Rust agent, /usr/bin/thurea), so the plugin itself holds no logic and
// no secrets. Its colours, fonts and motion are Omarchy's (qs.Commons), so it follows every theme
// switch on its own. Service.qml (the same plugin) sends the notifications.
//
// IPC (also what SUPER + CTRL + U and the Omarchy menu use, through `omurea`):
//   omarchy-shell thurea.omurea toggle | open | close | setupPhone | keepPhone | settings |
//                               family | downloads | reapply | refresh | status
Panel {
  id: root
  moduleName: "thurea.omurea"
  ipcTarget: "thurea.omurea"
  manageIpc: false

  Commons.Translations { id: strings; directory: Qt.resolvedUrl("i18n") }

  readonly property string thureaBin: "thurea"
  // Settings → Appearance (prefs "theme" and "accent", shared with the Thurea window, the Windows
  // tray and Android). System ("auto", the default) wears the Omarchy theme, as Omurea always has;
  // the others are Thurea's own palettes, the Thurea window's (control.html), for the panel only:
  // the bar icon keeps the bar's colours.
  readonly property var themes: ["auto", "light", "dark", "black", "expressive"]
  readonly property var accents: ["blue", "green", "purple", "rose", "amber"]
  readonly property string theme: themes.indexOf(prefs.theme) >= 0 ? prefs.theme : "auto"
  readonly property string accentName: accents.indexOf(prefs.accent) >= 0 ? prefs.accent : "blue"
  // [surface, text, muted, accent, bad, line]. Expressive's are control.html's tonal() OKLCH
  // tones, worked out to sRGB: [light, dark] for each colour.
  readonly property var looks: ({
    light: ["#ffffff", "#241b3a", "#5f5578", "#5b3fd6", "#a6253a", "#dfd8f0"],
    dark: ["#221c30", "#f3effc", "#b9aecd", "#b9a6ff", "#ff9daa", "#3d3450"],
    black: ["#110e19", "#f3effc", "#b9aecd", "#b9a6ff", "#ff9daa", "#2b243d"],
    blue: [["#fcfeff", "#10171f", "#424e5e", "#005aba", "#ba2b2e", "#cdd9e8"], ["#0e141c", "#e7ecf2", "#abb9cb", "#89c7ff", "#fb817a", "#26313f"]],
    green: [["#fcfefc", "#101911", "#425244", "#00761e", "#ba2b2e", "#cddccf"], ["#0e1610", "#e7ede8", "#abbdad", "#83dc97", "#fb817a", "#253528"]],
    purple: [["#fefdff", "#17141e", "#4f4a5b", "#6e3ead", "#ba2b2e", "#dad4e6"], ["#15121b", "#eceaf1", "#bab3c8", "#d1b0ff", "#fb817a", "#322d3d"]],
    rose: [["#fffcfd", "#1e1215", "#5c464b", "#a52051", "#ba2b2e", "#e7d1d5"], ["#1b1013", "#f2e8ea", "#c9b0b5", "#ff9fb9", "#fb817a", "#3e2a2e"]],
    amber: [["#fffdfb", "#1c140c", "#584a3b", "#974300", "#ba2b2e", "#e3d5c6"], ["#19120b", "#f0eae4", "#c4b4a3", "#fab45f", "#fb817a", "#3a2e20"]]
  })
  // Expressive is light or dark as the Omarchy theme is.
  readonly property bool omarchyDark: {
    var c = Commons.Color.popups.background
    return 0.2126 * c.r + 0.7152 * c.g + 0.0722 * c.b < 0.45
  }
  readonly property var look: theme === "auto" ? null
    : theme === "expressive" ? looks[accentName][omarchyDark ? 1 : 0] : looks[theme]
  readonly property color foreground: look ? look[1] : (bar ? bar.foreground : Commons.Color.foreground)
  readonly property color urgent: look ? look[4] : (bar ? bar.urgent : Commons.Color.urgent)
  readonly property color dim: look ? look[2] : Qt.darker(foreground, 1.55)
  readonly property color accent: look ? look[3] : Commons.Color.accent
  readonly property color surface: look ? look[0] : Commons.Color.popups.background
  readonly property color line: look ? look[5] : Commons.Color.popups.border
  // The solid tiles: green while protected, amber when something needs a look, lilac for the children's
  // questions, and a colour for each child ([tile, text, ring], as in the Thurea window). With
  // System they're all made from the Omarchy theme's own accent and urgent colours.
  readonly property bool darkLook: theme === "expressive" ? omarchyDark : theme !== "light"
  function mix(a, b, t) { return Qt.rgba(a.r + (b.r - a.r) * t, a.g + (b.g - a.g) * t, a.b + (b.b - a.b) * t, 1) }
  readonly property color safe: look ? (darkLook ? "#125c49" : "#0e6b54") : mix(surface, accent, 0.26)
  readonly property color safeInk: look ? (darkLook ? "#effcf6" : "#ffffff") : foreground
  readonly property color warnTile: look ? (darkLook ? "#40300f" : "#ffebc2") : mix(surface, urgent, 0.2)
  readonly property color warnMark: look ? (darkLook ? "#ffc868" : "#8a5200") : urgent
  readonly property color askTile: theme === "expressive" || !look ? mix(surface, accent, 0.2) : darkLook ? "#372d61" : "#dcd3fa"
  readonly property color plainTile: mix(surface, foreground, 0.06)
  readonly property real tileRadius: look ? Style.space(22) : Style.cornerRadius
  function kidLook(i) {
    if (!look) return [mix(surface, accent, 0.14), foreground, accent]
    var all = darkLook
      ? [["#4b390f", "#ffe9ae", "#ffcb52"], ["#173c58", "#d3ebff", "#7cc4f5"], ["#1b4328", "#cff5d9", "#78d794"], ["#57291b", "#ffddd0", "#ff9e7b"], ["#12444a", "#c9f3f4", "#66d0d8"], ["#4c2144", "#fbdbf4", "#ee97d8"]]
      : [["#ffdf85", "#463100", "#a06400"], ["#bce1fb", "#0b3350", "#0f6fae"], ["#c3ecce", "#123d20", "#24793f"], ["#ffd0bd", "#541f0b", "#b24a1e"], ["#bdeaea", "#083c40", "#14727a"], ["#f0d2ec", "#481540", "#973684"]]
    return all[i % all.length]
  }
  readonly property string fontFamily: bar ? bar.fontFamily : Style.font.family

  // From `thurea desktop-status`, `thurea verse --json` and `thurea prefs --json`.
  property var status: ({ state: "unknown", line: "", checks: {} })
  property var verse: ({ ref: "", text: "", translation: "NIV", notice: "" })
  property var prefs: ({ verses: true, animation: true })
  // From `thurea update-status`: the last update check ({checked, note, latest}). Omurea updates
  // with Thurea: GitHub is checked every 15 minutes, and Settings → Check now checks at once.
  property var update: ({})
  property bool updateChecking: false
  function updateLine() {
    if (updateChecking) return strings.t("update.checking")
    var u = update || {}
    if (!u.checked) return strings.t("update.never")
    var mins = Math.max(0, Math.round((Date.now() / 1000 - u.checked) / 60))
    var when = mins < 1 ? strings.t("update.justNow") : mins < 60 ? strings.t("update.minutes").arg(mins) : strings.t("update.hours").arg(Math.round(mins / 60))
    return (u.note || "") + " (" + when + ")"
  }
  // From `thurea family --json` (only shown to a parent of the family).
  property var family: ({})
  readonly property bool installed: status.line !== strings.t("status.notInstalled")
  readonly property var familyKids: {
    var out = []
    var kids = family && family.children ? family.children : {}
    for (var name in kids) {
      var t = kids[name].today || {}
      out.push({ name: name, used: t.used || 0, allowed: t.allowed || (kids[name].screen ? kids[name].screen.daily_minutes : 0) || 0 })
    }
    return out
  }
  readonly property int familyWaiting: family && family.parent === true && family.inbox ? family.inbox.length : 0
  function duration(m) { return m >= 60 ? Math.floor(m / 60) + " h " + ("0" + (m % 60)).slice(-2) + " min" : m + " min" }
  readonly property bool isProtected: status.state === "ok"
  property string actionText: ""
  // The panel shows Thurea (status, verse, actions) or, behind the gear, its settings.
  property bool settingsOpen: false

  function parseJson(text, fallback) {
    try { var v = JSON.parse(String(text || "")); return v && typeof v === "object" ? v : fallback } catch (e) { return fallback }
  }
  function refresh() {
    if (!statusProc.running) statusProc.running = true
    if (!verseProc.running) verseProc.running = true
    if (!prefsProc.running) prefsProc.running = true
    if (!familyProc.running) familyProc.running = true
    if (!updateProc.running) updateProc.running = true
  }
  function checkUpdates() {
    updateChecking = true
    updateNowProc.running = true
  }
  // A setting with named values (theme, accent).
  function setChoice(key, value) {
    var p = Object.assign({}, prefs); p[key] = value; prefs = p   // changes at once; the file follows
    setProc.command = [thureaBin, "prefs", "set", key, value]
    setProc.running = true
  }
  function setPref(key, on) {
    var p = Object.assign({}, prefs); p[key] = on; prefs = p      // flips at once; the file follows
    setProc.command = [thureaBin, "prefs", "set", key, on ? "on" : "off"]
    setProc.running = true
  }
  // The family control centre (`thurea control-center`), optionally on one of its pages.
  function openFamily(page) {
    root.close()
    openProc.command = page ? [root.thureaBin, "control-center", "--page", page] : [root.thureaBin, "control-center"]
    openProc.running = true
  }
  function reapply() {
    actionText = strings.t("action.reapplying")
    reapplyProc.running = true
  }

  implicitWidth: button.implicitWidth
  implicitHeight: button.implicitHeight

  onOpenedChanged: if (opened) {
    refresh()
    actionText = ""
    settingsOpen = false
    Qt.callLater(function() {
      if (panel.loadedContent) panel.loadedContent.forceActiveFocus()
      if (panel.loadedContent && root.prefs.animation !== false) panel.loadedContent.heroMark.play()
    })
  }

  Component.onCompleted: refresh()

  Timer {
    interval: 30000; running: true; repeat: true
    onTriggered: { if (!statusProc.running) statusProc.running = true; if (!familyProc.running) familyProc.running = true }
  }

  Process {
    id: statusProc
    command: [root.thureaBin, "desktop-status"]
    stdout: StdioCollector { waitForEnd: true; onStreamFinished: root.status = root.parseJson(text, { state: "unknown", line: strings.t("status.notInstalled"), checks: {} }) }
    onExited: function(code) { if (code !== 0) root.status = { state: "unknown", line: strings.t("status.notInstalled"), checks: {} } }
  }
  Process {
    id: verseProc
    command: [root.thureaBin, "verse", "--json"]
    stdout: StdioCollector { waitForEnd: true; onStreamFinished: root.verse = root.parseJson(text, root.verse) }
  }
  Process {
    id: prefsProc
    command: [root.thureaBin, "prefs", "--json"]
    stdout: StdioCollector { waitForEnd: true; onStreamFinished: root.prefs = root.parseJson(text, root.prefs) }
  }
  Process {
    id: familyProc
    command: [root.thureaBin, "family", "--json"]
    stdout: StdioCollector { waitForEnd: true; onStreamFinished: root.family = root.parseJson(text, {}) }
  }
  Process {
    id: updateProc
    command: [root.thureaBin, "update-status"]
    stdout: StdioCollector { waitForEnd: true; onStreamFinished: {
      var u = root.parseJson(text, {})
      if (root.updateChecking && u.checked !== (root.update || {}).checked) root.updateChecking = false
      root.update = u
    } }
  }
  // Any signed-in user may start the check (Thurea's polkit rule); the result lands in
  // /var/lib/thurea/update.json, read back every few seconds while it runs.
  Process {
    id: updateNowProc
    command: ["systemctl", "start", "--no-block", "thurea-update.service"]
    onExited: function(code) { if (code !== 0) { root.updateChecking = false; root.actionText = strings.t("update.failed") } else updatePoll.restart() }
  }
  Timer {
    id: updatePoll
    interval: 3000; repeat: true; running: false
    property int left: 20
    onRunningChanged: if (running) left = 20
    onTriggered: { if (!updateProc.running) updateProc.running = true; if (!root.updateChecking || --left <= 0) { stop(); root.updateChecking = false } }
  }
  Process { id: setProc }
  Process {
    id: reapplyProc
    command: ["pkexec", "systemctl", "start", "thurea.service"]
    onExited: function(code) {
      root.actionText = code === 0 ? strings.t("action.reapplied") : strings.t("action.reapplyFailed")
      statusProc.running = true
    }
  }
  Process { id: openProc }

  ShellIpc {
    target: root.ipcTarget
    function open(): void { root.open() }
    function close(): void { root.close() }
    function show(): void { root.open() }
    function hide(): void { root.close() }
    function toggle(): void { root.toggle() }
    function setupPhone(): void { phone.show("reset") }
    function keepPhone(): void { phone.show("keep") }
    function closePhone(): void { phone.hide() }
    function settings(): void { root.open(); root.settingsOpen = true }
    function family(): void { root.openFamily("") }
    function downloads(): void { root.openFamily("downloads") }
    function reapply(): void { root.open(); root.reapply() }
    function refresh(): void { root.refresh() }
    function status(): string { return root.isProtected ? strings.t("status.protected") : (root.status.line || "") }
  }

  BarIconButton {
    id: button
    anchors.fill: parent
    bar: root.bar
    iconComponent: Component {
      Item {
        implicitWidth: button.iconSize
        implicitHeight: button.iconSize
        ThureaMark {
          anchors.centerIn: parent
          width: button.iconSize * 1.05
          height: button.iconSize * 1.05
          tint: root.barForeground
          warning: !root.isProtected && root.status.state !== "unknown"
          opacity: root.status.state === "unknown" ? 0.55 : 1
        }
        // Family requests waiting: a dot in the theme's accent, like Omarchy's own indicators.
        Rectangle {
          visible: root.familyWaiting > 0
          width: Math.max(4, Math.round(button.iconSize * 0.34))
          height: width
          radius: width / 2
          color: Commons.Color.accent
          border.width: 1
          border.color: Commons.Color.bar.background
          anchors.right: parent.right
          anchors.top: parent.top
          anchors.rightMargin: -width / 4
          anchors.topMargin: -width / 4
        }
      }
    }
    onPressed: function(buttonCode) {
      if (buttonCode === Qt.MiddleButton) phone.show()
      else root.toggle()
    }
  }

  KeyboardPanel {
    id: panel
    anchorItem: button
    owner: root
    bar: root.bar
    open: root.opened
    focusTarget: panel.loadedContent
    borderSpec: Border.surfaceSpec("popups", "border", root.line, Math.max(1, Style.space(2)))
    contentWidth: panel.fittedContentWidth(Style.space(380))
    contentHeight: panel.fittedContentHeight(panel.loadedContentHeight, Style.space(640))

    content: PanelKeyCatcher {
      id: keys
      property alias heroMark: heroMark
      implicitHeight: column.implicitHeight
      anchors.fill: parent
      onCloseRequested: root.settingsOpen ? root.settingsOpen = false : root.close()
      onTabRequested: function(direction) { root.switchPanel(direction) }
      onTextKey: function(t) {
        if (t === "p" || t === "P") phone.show()
        else if (t === "r" || t === "R") root.reapply()
        else if (t === "s" || t === "S") root.settingsOpen = !root.settingsOpen
        else if (t === "f" || t === "F") root.openFamily("")
        else if (t === "d" || t === "D") root.openFamily("downloads")
      }

      // A theme of Thurea's own (not System): the card in its colour, over the shell's.
      Rectangle {
        visible: root.look !== null
        anchors.fill: parent
        anchors.margins: -panel.padding
        radius: Math.max(0, Style.cornerRadius - Border.top(panel.borderSpec))
        color: root.surface
      }

      Flickable {
        anchors.fill: parent
        contentWidth: width
        contentHeight: column.implicitHeight
        clip: true
        boundsBehavior: Flickable.StopAtBounds
        interactive: contentHeight > height
        ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }

        Column {
          id: column
          width: parent.width
          spacing: Style.space(12)

          // ── Status: whether this computer is protected stays first and visible ──
          Rectangle {
            visible: !root.settingsOpen
            width: parent.width
            implicitHeight: statusCol.implicitHeight + Style.space(32)
            id: statusTile
            readonly property bool warn: !root.isProtected && root.status.state !== "unknown"
            readonly property color ink: root.isProtected ? root.safeInk : root.foreground
            radius: root.tileRadius
            color: root.isProtected ? root.safe : warn ? root.warnTile : root.plainTile
          Column {
            id: statusCol
            anchors.left: parent.left; anchors.right: parent.right; anchors.verticalCenter: parent.verticalCenter
            anchors.leftMargin: Style.space(16); anchors.rightMargin: Style.space(16)
            spacing: Style.space(10)
          RowLayout {
            id: statusRow
            width: parent.width
            spacing: Style.space(14)
            ThureaMark {
              id: heroMark
              Layout.preferredWidth: Style.space(72)
              Layout.preferredHeight: Style.space(72)
              tint: root.isProtected ? (root.look ? root.safeInk : root.accent) : root.accent
              warning: statusTile.warn
              warningColor: root.warnMark
              markColor: statusTile.color
            }
            ColumnLayout {
              Layout.fillWidth: true
              spacing: Style.space(4)
              // The hierarchy of Thurea's window: whether this computer is protected is the
              // title; the app's name and version are the small line under it.
              PlainText {
                Layout.fillWidth: true
                text: root.isProtected ? strings.t("status.safe") : (root.status.line || strings.t("status.checking"))
                color: statusTile.ink
                font.pixelSize: Math.round(Style.font.heading * (root.isProtected ? 1.25 : 1))
                font.bold: true
                wrapMode: Text.WordWrap
              }
              PlainText {
                Layout.fillWidth: true
                text: root.isProtected ? strings.t("status.stays") : (root.status.version ? strings.t("status.version").arg(root.status.version) : "Omurea")
                color: statusTile.ink
                font.pixelSize: Style.font.bodySmall
                wrapMode: Text.WordWrap
              }
            }
            PanelActionButton {
              Layout.alignment: Qt.AlignTop
              iconText: "\u{f0493}"
              tooltipText: strings.t("section.settings")
              foreground: statusTile.ink
              fontFamily: root.fontFamily
              onClicked: root.settingsOpen = true
            }
          }
          }
          }

          // ── Settings header: back to Thurea ──
          RowLayout {
            visible: root.settingsOpen
            width: parent.width
            spacing: Style.space(8)
            PanelActionButton {
              iconText: "\u{f004d}"
              tooltipText: strings.t("settings.back")
              foreground: root.foreground
              fontFamily: root.fontFamily
              onClicked: root.settingsOpen = false
            }
            PlainText { Layout.fillWidth: true; text: strings.t("section.settings"); font.pixelSize: Style.font.title; font.bold: true }
          }

          // ── Verse of the day ──
          Rectangle {
            visible: !root.settingsOpen && root.prefs.verses !== false && root.verse.text !== ""
            width: parent.width
            implicitHeight: verseCol.implicitHeight + Style.space(28)
            radius: root.tileRadius
            color: root.plainTile
            Column {
              id: verseCol
              anchors.left: parent.left; anchors.right: parent.right; anchors.verticalCenter: parent.verticalCenter
              anchors.leftMargin: Style.space(16); anchors.rightMargin: Style.space(16)
              spacing: Style.space(6)
              PlainText {
                width: parent.width
                text: "“" + root.verse.text + "”"
                font.pixelSize: Style.font.subtitle
                wrapMode: Text.WordWrap
                lineHeight: 1.2
              }
              PlainText {
                width: parent.width
                text: root.verse.ref + ", " + (root.verse.translation || "NIV")
                color: root.dim
                font.pixelSize: Style.font.bodySmall
              }
            }
          }

          // ── Not installed: how to get Thurea (the plugin alone does nothing) ──
          BorderSurface {
            visible: !root.settingsOpen && !root.installed
            width: parent.width
            implicitHeight: installCol.implicitHeight + Style.space(24)
            radius: Style.cornerRadius
            color: Style.hoverFillFor(root.foreground, root.accent)
            borderSpec: Border.controlSpec("normal", root.foreground, root.accent)
            Column {
              id: installCol
              anchors.left: parent.left; anchors.right: parent.right; anchors.verticalCenter: parent.verticalCenter
              anchors.leftMargin: Style.space(14); anchors.rightMargin: Style.space(14)
              spacing: Style.space(6)
              PlainText { width: parent.width; text: strings.t("install.heading"); font.bold: true; wrapMode: Text.WordWrap }
              PlainText { width: parent.width; text: strings.t("install.how"); color: root.dim; font.pixelSize: Style.font.caption; wrapMode: Text.WordWrap }
              Button {
                text: strings.t("install.open")
                iconText: "\u{f0337}"
                bordered: true
                foreground: root.foreground
                accent: root.accent
                fontFamily: root.fontFamily
                onClicked: { openProc.command = ["xdg-open", "https://github.com/ShaddickDev/thurea#install"]; openProc.running = true }
              }
            }
          }

          // ── Family: a tile for each child, and the questions waiting (parents only) ──
          Flow {
            id: kidsFlow
            visible: !root.settingsOpen && root.family.parent === true && root.familyKids.length > 0
            width: parent.width
            spacing: Style.space(10)
            Repeater {
              model: root.familyKids
              Rectangle {
                id: kid
                required property var modelData
                required property int index
                readonly property var tone: root.kidLook(index)
                readonly property int spare: Math.max(0, modelData.allowed - modelData.used)
                readonly property int minutes: modelData.allowed > 0 ? spare : modelData.used
                width: index === root.familyKids.length - 1 && index % 2 === 0 ? kidsFlow.width : (kidsFlow.width - kidsFlow.spacing) / 2 - 0.5
                height: kidRow.implicitHeight + Style.space(24)
                radius: root.tileRadius
                color: tone[0]
                Row {
                  id: kidRow
                  anchors.left: parent.left; anchors.right: parent.right; anchors.verticalCenter: parent.verticalCenter
                  anchors.leftMargin: Style.space(12); anchors.rightMargin: Style.space(10)
                  spacing: Style.space(10)
                  Canvas {
                    id: ring
                    width: Style.space(48); height: width
                    anchors.verticalCenter: parent.verticalCenter
                    readonly property real share: kid.modelData.allowed > 0 ? kid.spare / kid.modelData.allowed : 0
                    readonly property color track: root.mix(Qt.color(kid.tone[0]), root.surface, 0.6)
                    readonly property color ink: kid.tone[2]
                    onShareChanged: requestPaint()
                    onTrackChanged: requestPaint()
                    onInkChanged: requestPaint()
                    onPaint: {
                      var c = getContext("2d"), w = width * 0.15, r = width / 2 - w / 2 - 1
                      c.reset()
                      c.lineWidth = w
                      c.lineCap = "round"
                      c.strokeStyle = track
                      c.beginPath(); c.arc(width / 2, height / 2, r, 0, 2 * Math.PI); c.stroke()
                      if (share <= 0) return
                      c.strokeStyle = ink
                      c.beginPath(); c.arc(width / 2, height / 2, r, -Math.PI / 2, -Math.PI / 2 + 2 * Math.PI * Math.min(0.9999, share)); c.stroke()
                    }
                  }
                  Column {
                    width: parent.width - ring.width - parent.spacing
                    anchors.verticalCenter: parent.verticalCenter
                    PlainText { width: parent.width; text: kid.modelData.name; color: kid.tone[1]; font.bold: true; elide: Text.ElideRight }
                    PlainText {
                      width: parent.width
                      text: (kid.modelData.allowed > 0 ? strings.t("family.left") : strings.t("family.used")).arg(root.duration(kid.minutes))
                      color: kid.tone[1]
                      font.pixelSize: Style.font.bodySmall
                      wrapMode: Text.WordWrap
                    }
                  }
                }
                MouseArea { anchors.fill: parent; cursorShape: Qt.PointingHandCursor; onClicked: root.openFamily("") }
              }
            }
          }
          Rectangle {
            visible: !root.settingsOpen && root.family.parent === true
            width: parent.width
            implicitHeight: askRow.implicitHeight + Style.space(28)
            radius: root.tileRadius
            color: root.familyWaiting > 0 ? root.askTile : root.plainTile
            RowLayout {
              id: askRow
              anchors.left: parent.left; anchors.right: parent.right; anchors.verticalCenter: parent.verticalCenter
              anchors.leftMargin: Style.space(16); anchors.rightMargin: Style.space(12)
              spacing: Style.space(10)
              PlainText {
                Layout.fillWidth: true
                text: root.familyWaiting === 0 ? strings.t("family.nothing") : root.familyWaiting === 1 ? strings.t("family.waitingOne") : strings.t("family.waiting").arg(root.familyWaiting)
                font.pixelSize: root.familyWaiting > 0 ? Style.font.subtitle : Style.font.body
                font.bold: root.familyWaiting > 0
                wrapMode: Text.WordWrap
              }
              Button {
                visible: root.familyWaiting > 0
                text: strings.t("family.answer")
                bordered: true
                selected: true
                foreground: root.foreground
                accent: root.accent
                fontFamily: root.fontFamily
                onClicked: root.openFamily("")
              }
            }
          }

          // ── Actions ──
          RowLayout {
            visible: !root.settingsOpen
            width: parent.width
            spacing: Style.space(8)
            Button {
              Layout.fillWidth: true
              text: strings.t("action.setupPhone")
              iconText: "\u{f011c}"
              bordered: true
              selected: true
              foreground: root.foreground
              accent: root.accent
              fontFamily: root.fontFamily
              onClicked: { root.close(); phone.show() }
            }
            Button {
              text: strings.t("action.family")
              iconText: "\u{f0c0}"
              bordered: true
              foreground: root.foreground
              accent: root.accent
              fontFamily: root.fontFamily
              onClicked: root.openFamily("")
            }
            Button {
              text: strings.t("action.reapply")
              iconText: "\u{f0450}"
              bordered: true
              foreground: root.foreground
              accent: root.accent
              fontFamily: root.fontFamily
              onClicked: root.reapply()
            }
          }
          PlainText { visible: !root.settingsOpen && root.actionText !== ""; width: parent.width; text: root.actionText; color: root.dim; font.pixelSize: Style.font.caption; wrapMode: Text.WordWrap }

          // ── Settings, behind the gear (shared with Thurea's other desktop apps:
          //    ~/.config/thurea/prefs.json) ──
          Toggle {
            visible: root.settingsOpen
            width: parent.width
            label: strings.t("settings.verses")
            description: strings.t("settings.versesHelp")
            checked: root.prefs.verses !== false
            foreground: root.foreground
            accent: root.accent
            fontFamily: root.fontFamily
            onClicked: root.setPref("verses", !checked)
          }
          Toggle {
            visible: root.settingsOpen
            width: parent.width
            label: strings.t("settings.animation")
            description: strings.t("settings.animationHelp")
            checked: root.prefs.animation !== false
            foreground: root.foreground
            accent: root.accent
            fontFamily: root.fontFamily
            onClicked: root.setPref("animation", !checked)
          }

          // Appearance: the theme drop-down (and Expressive's colour), with a small preview, as in
          // the Thurea window, the Windows tray and on Android.
          RowLayout {
            visible: root.settingsOpen
            width: parent.width
            spacing: Style.space(10)
            Rectangle {
              Layout.preferredWidth: Style.space(32)
              Layout.preferredHeight: Style.space(32)
              radius: Style.cornerRadius > 0 ? Style.space(8) : 0
              color: root.surface
              border.width: 1
              border.color: root.line
              Rectangle { x: parent.width * 0.18; y: parent.height * 0.5; width: parent.width * 0.38; height: parent.height * 0.32; radius: 2; color: root.dim; opacity: 0.45 }
              Rectangle { x: parent.width * 0.6; y: parent.height * 0.5; width: parent.width * 0.22; height: parent.height * 0.32; radius: 2; color: root.accent; opacity: 0.45 }
              Rectangle { x: parent.width * 0.6; y: parent.height * 0.16; width: parent.width * 0.22; height: width; radius: width / 2; color: root.accent }
            }
            ColumnLayout {
              Layout.fillWidth: true
              spacing: 2
              PlainText { text: strings.t("theme.title"); font.bold: true }
              PlainText { Layout.fillWidth: true; text: strings.t("theme.about." + root.theme); color: root.dim; font.pixelSize: Style.font.caption; wrapMode: Text.WordWrap }
            }
            Dropdown {
              id: themeDropdown
              Layout.preferredWidth: Style.space(150)
              showLabel: false
              options: root.themes.map(function(t) { return { value: t, label: strings.t("theme." + t) } })
              foreground: root.foreground
              background: root.surface
              accent: root.accent
              fontFamily: root.fontFamily
              onChanged: function(v) { root.setChoice("theme", v) }
              Binding { target: themeDropdown; property: "value"; value: root.theme }
            }
          }
          RowLayout {
            visible: root.settingsOpen && root.theme === "expressive"
            width: parent.width
            spacing: Style.space(10)
            ColumnLayout {
              Layout.fillWidth: true
              spacing: 2
              PlainText { text: strings.t("theme.colour"); font.bold: true }
              PlainText { Layout.fillWidth: true; text: strings.t("theme.colourAbout"); color: root.dim; font.pixelSize: Style.font.caption; wrapMode: Text.WordWrap }
            }
            Dropdown {
              id: accentDropdown
              Layout.preferredWidth: Style.space(150)
              showLabel: false
              options: root.accents.map(function(a) { return { value: a, label: strings.t("accent." + a) } })
              foreground: root.foreground
              background: root.surface
              accent: root.accent
              fontFamily: root.fontFamily
              onChanged: function(v) { root.setChoice("accent", v) }
              Binding { target: accentDropdown; property: "value"; value: root.accentName }
            }
          }

          // Updates: the same row as Android's and the Thurea window's Settings → Updates.
          RowLayout {
            visible: root.settingsOpen && root.installed
            width: parent.width
            spacing: Style.space(8)
            ColumnLayout {
              Layout.fillWidth: true
              spacing: 2
              PlainText { text: strings.t("update.title").arg(root.status.version || ""); font.bold: true }
              PlainText { Layout.fillWidth: true; text: root.updateLine(); color: root.dim; font.pixelSize: Style.font.caption; wrapMode: Text.WordWrap }
            }
            Button {
              text: strings.t("update.now")
              iconText: "\u{f06b0}"
              bordered: true
              enabled: !root.updateChecking
              foreground: root.foreground
              accent: root.accent
              fontFamily: root.fontFamily
              onClicked: root.checkUpdates()
            }
          }

          PlainText {
            visible: root.settingsOpen
            width: parent.width
            text: strings.t("credits.line")
            color: root.dim
            font.pixelSize: Style.font.caption
            wrapMode: Text.WordWrap
            MouseArea {
              anchors.fill: parent
              cursorShape: Qt.PointingHandCursor
              onClicked: { openProc.command = ["xdg-open", "/usr/share/thurea/CREDITS.md"]; openProc.running = true }
            }
          }
        }
      }
    }
  }

  // ── Phone setup: the QR code a new or factory-reset Android phone scans on its Welcome
  //    screen (tap it 6 times). `thurea setup-phone --tray` serves Thurea to the phone from this
  //    computer while the code is up, and stops when it closes. ──
  Item {
    id: phone

    property bool shown: false
    // "reset": a new or factory-reset phone scans the Welcome-screen code (setup-phone).
    // "keep": a phone in use, nothing erased; it pairs by Wireless debugging (adopt-phone).
    property string mode: "keep"
    property bool connected: false
    property bool done: false
    property bool withWifi: true
    property var rows: []
    property int size: 0
    // The rows without their quiet zone, for the styled "keep" code.
    property var code: []
    property string error: ""
    property string progress: ""
    property string wifiName: ""
    property bool household: false
    property bool expectedStop: false
    property var pending: []

    readonly property color text: root.foreground
    readonly property color dim: Qt.darker(root.foreground, 1.5)

    function show(m) {
      if (m === "keep" || m === "reset") mode = m
      shown = true
      start()
      Qt.callLater(function() { if (phone.shown) phoneKeys.forceActiveFocus() })
    }
    function hide() {
      shown = false
      if (qrProc.running) { expectedStop = true; qrProc.running = false }
      rows = []; size = 0; code = []; error = ""; progress = ""
    }
    function start() {
      if (qrProc.running) { expectedStop = true; qrProc.running = false; Qt.callLater(start); return }
      rows = []; pending = []; size = 0; code = []; error = ""; progress = strings.t("phone.preparing"); wifiName = ""
      connected = false; done = false
      expectedStop = false
      var cmd
      if (mode === "keep") cmd = [root.thureaBin, "adopt-phone", "--tray"]
      else {
        cmd = [root.thureaBin, "setup-phone", "--tray"]
        if (withWifi) cmd.push("--wifi-current")
      }
      qrProc.command = cmd
      qrProc.running = true
    }
    function line(l) {
      var f = String(l).split("\t")
      if (f[0] === "m" && f.length > 1 && /^[01]+$/.test(f[1])) pending.push(f[1])
      else if (f[0] === "ready") {
        if (pending.length > 0 && pending.length === pending[0].length) {
          rows = pending; size = pending.length
          var k = 0
          while (k < pending.length / 2 && pending[k].indexOf("1") < 0) k++
          code = pending.slice(k, pending.length - k).map(function(r) { return r.slice(k, r.length - k) })
        }
        else error = strings.t("phone.badCode")
        household = f[3] === "household"
        wifiName = f[4] || ""
        progress = strings.t(mode === "keep" ? "keep.waiting" : "phone.waiting")
      } else if (f[0] === "event") {
        var ev = { downloading: "phone.downloading", downloaded: "phone.downloaded", retry: "phone.retry",
                   joined: "phone.joined", finished: "phone.finished", expired: "phone.expired",
                   found: "keep.found", paired: "keep.paired", connected: "keep.connected", phone: "keep.phone",
                   installing: "keep.installing", installed: "keep.installed", signout: "keep.signout",
                   "signout-wait": "keep.signout", owner: "keep.owner", "owner-failed": "keep.ownerFailed",
                   signin: "keep.signin", "signin-samsung": "keep.signinSamsung", signedin: "keep.signedin",
                   "signin-later": "keep.signinLater", apps: "keep.apps", done: "keep.done" }[f[1]]
        if (["connected", "phone", "installing", "installed"].indexOf(f[1]) >= 0) connected = true
        if (f[1] === "done" || f[1] === "finished" || f[1] === "joined") done = true
        if (f[1] === "done" && f[2] === "updated") ev = "keep.updated"
        if (ev) progress = strings.t(ev).arg(f[2] || "")
      } else if (f[0] === "error") error = f.slice(1).join(" ")
    }

    Process {
      id: qrProc
      stdout: SplitParser { onRead: function(data) { if (!phone.expectedStop) phone.line(data) } }
      stderr: StdioCollector { waitForEnd: true; onStreamFinished: if (!phone.expectedStop && phone.error === "" && phone.size === 0 && String(text).trim() !== "") phone.error = String(text).trim().split("\n").pop() }
      onExited: function(code) { if (!phone.expectedStop && code !== 0 && phone.error === "") phone.error = strings.t("phone.failed") }
    }

    OverlayWindow {
      shown: phone.shown
      WlrLayershell.namespace: "thurea-phone-setup"

      Rectangle {
        anchors.fill: parent
        color: Qt.rgba(0, 0, 0, 0.72)
        MouseArea { anchors.fill: parent; onClicked: phone.hide() }
      }

      Item {
        id: phoneKeys
        anchors.fill: parent
        focus: true
        Keys.onEscapePressed: phone.hide()

        // A solid card in the theme's popup colours, so nothing behind shows through the text.
        BorderSurface {
          id: cardFrame
          readonly property int pad: Style.space(24)
          anchors.centerIn: parent
          width: Style.space(440)
          height: card.implicitHeight + pad * 2
          radius: root.tileRadius
          color: root.surface
          borderSpec: Border.surfaceSpec("popups", "border", root.line, Math.max(1, Style.space(2)))
          scale: Math.min(1, (phoneKeys.width - Style.space(32)) / Math.max(1, width), (phoneKeys.height - Style.space(32)) / Math.max(1, height))
          MouseArea { anchors.fill: parent; onClicked: {} }

          ColumnLayout {
            id: card
            anchors.left: parent.left; anchors.right: parent.right; anchors.top: parent.top
            anchors.margins: cardFrame.pad
            spacing: Style.space(16)

            // ── Title ──
            RowLayout {
              Layout.fillWidth: true
              spacing: Style.space(12)
              ThureaMark { id: phoneMark; Layout.preferredWidth: Style.space(48); Layout.preferredHeight: Style.space(48) }
              ColumnLayout {
                Layout.fillWidth: true
                spacing: Style.space(2)
                CardText { text: strings.t("phone.heading"); font.pixelSize: Style.font.heading; font.bold: true }
                CardText { text: strings.t(phone.mode === "keep" ? "keep.subheading" : "phone.subheading"); color: phone.dim; font.pixelSize: Style.font.caption }
              }
              PanelActionButton {
                Layout.alignment: Qt.AlignTop
                iconText: "\u{f0156}"
                tooltipText: strings.t("phone.close")
                foreground: phone.text
                fontFamily: root.fontFamily
                onClicked: phone.hide()
              }
            }
            Connections { target: phone; function onShownChanged() { if (phone.shown && root.prefs.animation !== false) phoneMark.play() } }

            // ── Which kind of setup ──
            RowLayout {
              Layout.fillWidth: true
              spacing: Style.space(8)
              Repeater {
                model: [{ id: "keep", label: strings.t("mode.keep") }, { id: "reset", label: strings.t("mode.reset") }]
                Button {
                  required property var modelData
                  Layout.fillWidth: true
                  text: modelData.label
                  selected: phone.mode === modelData.id
                  bordered: true
                  foreground: phone.text
                  accent: root.accent
                  fontFamily: root.fontFamily
                  onClicked: if (phone.mode !== modelData.id) { phone.mode = modelData.id; phone.start() }
                }
              }
            }

            // ── The code, dressed up: rounded modules on a white card, round-cornered finder eyes
            //    in Thurea violet. The "Keep my phone" code also has the logo in a clear centre: it
            //    has High error correction (30%) and the centre hides under 9% of it. The "Reset
            //    phone" code is dense, so nothing covers it. Same drawing as the tray page
            //    (qrStyled) and the Windows tray (QrArt). ──
            Rectangle {
              id: keepQr
              readonly property int n: phone.code.length
              readonly property int q: 3
              // The logo only goes on a High-correction code. The code says its own level: the
              // format bits beside the top-left eye (row 8, columns 0 and 1) read 00 only for High.
              // (An older `thurea` made the pairing code with Medium, which the logo could break.)
              readonly property bool logo: phone.mode === "keep" && n > 8 && phone.code[8].slice(0, 2) === "00"
              readonly property real u: n > 0 ? Style.space(phone.mode === "keep" ? 280 : 320) / (n + 2 * q) : 0
              readonly property int c: logo ? Math.round(n * 0.27) | 1 : 0
              readonly property int c0: (n - c) / 2
              function eye(x, y) { return (x < 7 && y < 7) || (x >= n - 7 && y < 7) || (x < 7 && y >= n - 7) }
              visible: n > 0 && phone.error === "" && !phone.connected
              width: (n + 2 * q) * u
              height: width
              // A layout sizes an item by its preferred size, not its width: without these the
              // card stayed small and a big code spilled out of it.
              Layout.preferredWidth: width
              Layout.preferredHeight: height
              color: "white"
              radius: u * 2.4
              Layout.alignment: Qt.AlignHCenter
              Repeater {
                model: keepQr.n * keepQr.n
                Rectangle {
                  required property int index
                  readonly property int mx: index % keepQr.n
                  readonly property int my: Math.floor(index / keepQr.n)
                  visible: (phone.code[my] || "").charAt(mx) === "1" && !keepQr.eye(mx, my)
                    && !(mx >= keepQr.c0 && mx < keepQr.c0 + keepQr.c && my >= keepQr.c0 && my < keepQr.c0 + keepQr.c)
                  x: (mx + keepQr.q + 0.06) * keepQr.u; y: (my + keepQr.q + 0.06) * keepQr.u
                  width: keepQr.u * 0.88; height: width
                  radius: keepQr.u * 0.3
                  color: "#14171c"
                  antialiasing: true
                }
              }
              Repeater {
                model: keepQr.n > 0 ? [[0, 0], [keepQr.n - 7, 0], [0, keepQr.n - 7]] : []
                Rectangle {
                  required property var modelData
                  x: (modelData[0] + keepQr.q) * keepQr.u; y: (modelData[1] + keepQr.q) * keepQr.u
                  width: keepQr.u * 7; height: width
                  radius: keepQr.u * 2.1
                  color: "transparent"
                  border.width: keepQr.u
                  border.color: "#4a32b8"
                  antialiasing: true
                  Rectangle {
                    anchors.centerIn: parent
                    width: keepQr.u * 3; height: width
                    radius: keepQr.u * 0.9
                    color: "#4a32b8"
                    antialiasing: true
                  }
                }
              }
              ThureaMark {
                visible: keepQr.logo
                width: (keepQr.c - 1.4) * keepQr.u; height: width
                x: (keepQr.q + keepQr.c0 + 0.7) * keepQr.u; y: x
              }
            }
            CardText {
              visible: phone.error !== ""
              text: phone.error
              color: root.urgent
              horizontalAlignment: Text.AlignHCenter
            }

            // ── Status ──
            RowLayout {
              Layout.fillWidth: true
              spacing: Style.space(10)
              Rectangle {
                id: dot
                Layout.preferredWidth: Style.space(8); Layout.preferredHeight: Style.space(8)
                radius: width / 2
                color: root.accent
                SequentialAnimation on opacity {
                  running: phone.shown && phone.error === "" && !phone.done
                  loops: Animation.Infinite
                  NumberAnimation { to: 0.3; duration: Style.duration(700); easing.type: Easing.InOutSine }
                  NumberAnimation { to: 1; duration: Style.duration(700); easing.type: Easing.InOutSine }
                }
              }
              CardText { text: phone.progress; font.bold: true }
            }

            PanelSeparator { foreground: phone.text; Layout.fillWidth: true }

            // ── Steps ──
            ColumnLayout {
              Layout.fillWidth: true
              spacing: Style.space(10)
              Repeater {
                model: phone.mode === "keep"
                  ? [strings.t("keep.step1"), strings.t("keep.step2"), strings.t("keep.step3")]
                  : [strings.t("phone.step1"), strings.t("phone.step2"), strings.t("phone.step3")]
                RowLayout {
                  required property var modelData
                  required property int index
                  Layout.fillWidth: true
                  spacing: Style.space(12)
                  Rectangle {
                    Layout.preferredWidth: Style.space(32); Layout.preferredHeight: Style.space(32)
                    Layout.alignment: Qt.AlignTop
                    radius: width / 2
                    color: root.accent
                    CardText {
                      anchors.centerIn: parent
                      width: implicitWidth
                      text: String(index + 1)
                      color: root.surface
                      font.pixelSize: Style.font.bodySmall
                      font.bold: true
                    }
                  }
                  CardText { text: modelData; font.pixelSize: Style.font.body; lineHeight: 1.3 }
                }
              }
            }

            // ── Wi-Fi in the code ──
            Toggle {
              visible: phone.mode === "reset"
              Layout.fillWidth: true
              label: phone.wifiName !== "" ? strings.t("phone.wifiLabel").arg(phone.wifiName) : strings.t("phone.wifiLabelNone")
              description: phone.withWifi
                ? (phone.wifiName !== "" ? strings.t("phone.wifiOnShort") : strings.t("phone.wifiNoneShort"))
                : strings.t("phone.wifiOffShort")
              checked: phone.withWifi
              foreground: phone.text
              accent: root.accent
              fontFamily: root.fontFamily
              onClicked: { phone.withWifi = !phone.withWifi; phone.start() }
            }

            CardText {
              text: phone.mode === "keep" ? strings.t("keep.note") : phone.household ? strings.t("phone.household") : strings.t("phone.standalone")
              color: phone.dim
              font.pixelSize: Style.font.caption
            }
          }
        }
      }
    }
  }

  component CardText: Text {
    textFormat: Text.PlainText
    color: phone.text
    font.family: root.fontFamily
    font.pixelSize: Style.font.body
    wrapMode: Text.WordWrap
    Layout.fillWidth: true
  }

  component PlainText: Text {
    textFormat: Text.PlainText
    color: root.foreground
    font.family: root.fontFamily
    font.pixelSize: Style.font.body
  }
}
