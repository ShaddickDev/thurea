import QtQuick
import QtQuick.Controls
import QtQuick.Layouts
import Quickshell
import Quickshell.Io
import Quickshell.Wayland
import qs.Commons
import qs.Commons as Commons
import qs.Ui

// Omarea: Thurea, made for Omarchy. In the bar: whether this computer is protected, the verse of
// the day, the family, phone setup by QR code, and Thurea's settings. Everything comes from the
// `thurea` command (Thurea's Rust agent, /usr/bin/thurea), so the plugin itself holds no logic and
// no secrets. Its colours, fonts and motion are Omarchy's (qs.Commons), so it follows every theme
// switch on its own. Service.qml (the same plugin) sends the notifications.
//
// IPC (also what SUPER + CTRL + U and the Omarchy menu use, through `omarea`):
//   omarchy-shell thurea.omarea toggle | open | close | setupPhone | keepPhone | settings |
//                               family | downloads | reapply | refresh | status
Panel {
  id: root
  moduleName: "thurea.omarea"
  ipcTarget: "thurea.omarea"
  manageIpc: false

  Commons.Translations { id: strings; directory: Qt.resolvedUrl("i18n") }

  readonly property string thureaBin: "thurea"
  readonly property color foreground: bar ? bar.foreground : Commons.Color.foreground
  readonly property color urgent: bar ? bar.urgent : Commons.Color.urgent
  readonly property color dim: Qt.darker(foreground, 1.55)
  readonly property string fontFamily: bar ? bar.fontFamily : Style.font.family

  // From `thurea desktop-status`, `thurea verse --json` and `thurea prefs --json`.
  property var status: ({ state: "unknown", line: "", checks: {} })
  property var verse: ({ ref: "", text: "", translation: "NIV", notice: "" })
  property var prefs: ({ verses: true, animation: true })
  // From `thurea update-status`: the last update check ({checked, note, latest}). Omarea updates
  // with Thurea: GitHub is checked every 15 minutes, and Settings → Check now checks at once.
  property var update: ({})
  property bool updateChecking: false
  function updateLine() {
    if (updateChecking) return strings.t("update.checking")
    var u = update || {}
    if (!u.checked) return strings.t("update.never")
    var mins = Math.max(0, Math.round((Date.now() / 1000 - u.checked) / 60))
    var when = mins < 1 ? strings.t("update.justNow") : mins < 60 ? strings.t("update.minutes").arg(mins) : strings.t("update.hours").arg(Math.round(mins / 60))
    return (u.note || "") + " · " + when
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

          // ── Hero: the logo draws itself as the panel opens ──
          RowLayout {
            visible: !root.settingsOpen
            width: parent.width
            spacing: Style.space(14)
            ThureaMark {
              id: heroMark
              Layout.preferredWidth: Style.space(56)
              Layout.preferredHeight: Style.space(56)
              warning: !root.isProtected && root.status.state !== "unknown"
            }
            ColumnLayout {
              Layout.fillWidth: true
              spacing: Style.space(2)
              // The hierarchy of Thurea's window: whether this computer is protected is the
              // title; the app's name and version are the small line under it.
              PlainText {
                Layout.fillWidth: true
                text: root.isProtected ? strings.t("status.protected") : (root.status.line || strings.t("status.checking"))
                color: root.isProtected ? root.foreground : root.urgent
                font.pixelSize: Style.font.title
                font.bold: true
                wrapMode: Text.WordWrap
              }
              PlainText {
                Layout.fillWidth: true
                text: root.status.version ? "Omarea · " + strings.t("status.version").arg(root.status.version) : "Omarea"
                color: root.dim
                font.pixelSize: Style.font.caption
                wrapMode: Text.WordWrap
              }
            }
            PanelActionButton {
              Layout.alignment: Qt.AlignTop
              iconText: "\u{f0493}"
              tooltipText: strings.t("section.settings")
              foreground: root.foreground
              fontFamily: root.fontFamily
              onClicked: root.settingsOpen = true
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
          BorderSurface {
            visible: !root.settingsOpen && root.prefs.verses !== false && root.verse.text !== ""
            width: parent.width
            implicitHeight: verseCol.implicitHeight + Style.space(24)
            radius: Style.cornerRadius
            color: Style.hoverFillFor(root.foreground, Commons.Color.accent)
            borderSpec: Border.controlSpec("normal", root.foreground, Commons.Color.accent)
            Column {
              id: verseCol
              anchors.left: parent.left; anchors.right: parent.right; anchors.verticalCenter: parent.verticalCenter
              anchors.leftMargin: Style.space(14); anchors.rightMargin: Style.space(14)
              spacing: Style.space(8)
              PlainText { text: strings.t("verse.heading"); color: Commons.Color.accent; font.pixelSize: Style.font.caption; font.bold: true; font.letterSpacing: 1.2 }
              PlainText {
                width: parent.width
                text: "“" + root.verse.text + "”"
                font.pixelSize: Style.font.subtitle
                font.italic: true
                wrapMode: Text.WordWrap
                lineHeight: 1.25
              }
              PlainText {
                width: parent.width
                text: root.verse.ref + " · " + (root.verse.translation || "NIV")
                color: root.dim
                font.pixelSize: Style.font.caption
                horizontalAlignment: Text.AlignRight
              }
            }
          }

          // ── Not installed: how to get Thurea (the plugin alone does nothing) ──
          BorderSurface {
            visible: !root.settingsOpen && !root.installed
            width: parent.width
            implicitHeight: installCol.implicitHeight + Style.space(24)
            radius: Style.cornerRadius
            color: Style.hoverFillFor(root.foreground, Commons.Color.accent)
            borderSpec: Border.controlSpec("normal", root.foreground, Commons.Color.accent)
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
                fontFamily: root.fontFamily
                onClicked: { openProc.command = ["xdg-open", "https://github.com/ShaddickDev/thurea#install"]; openProc.running = true }
              }
            }
          }

          // ── Family: requests waiting and each child's day (parents only) ──
          BorderSurface {
            visible: !root.settingsOpen && root.family.parent === true
            width: parent.width
            implicitHeight: familyCol.implicitHeight + Style.space(24)
            radius: Style.cornerRadius
            color: familyMouse.containsMouse ? Style.hoverFillFor(root.foreground, Commons.Color.accent) : "transparent"
            borderSpec: Border.controlSpec("normal", root.foreground, Commons.Color.accent)
            MouseArea {
              id: familyMouse
              anchors.fill: parent
              hoverEnabled: true
              cursorShape: Qt.PointingHandCursor
              onClicked: root.openFamily("")
            }
            Column {
              id: familyCol
              anchors.left: parent.left; anchors.right: parent.right; anchors.verticalCenter: parent.verticalCenter
              anchors.leftMargin: Style.space(14); anchors.rightMargin: Style.space(14)
              spacing: Style.space(6)
              PlainText { text: strings.t("family.heading"); color: Commons.Color.accent; font.pixelSize: Style.font.caption; font.bold: true; font.letterSpacing: 1.2 }
              PlainText {
                width: parent.width
                text: root.familyWaiting > 0 ? strings.t("family.waiting").arg(root.familyWaiting) : strings.t("family.nothing")
                color: root.familyWaiting > 0 ? root.urgent : root.foreground
                font.bold: root.familyWaiting > 0
                wrapMode: Text.WordWrap
              }
              Repeater {
                model: root.familyKids
                PlainText {
                  required property var modelData
                  width: familyCol.width
                  text: modelData.allowed > 0
                    ? strings.t("family.todayOf").arg(modelData.name).arg(root.duration(modelData.used)).arg(root.duration(modelData.allowed))
                    : strings.t("family.today").arg(modelData.name).arg(root.duration(modelData.used))
                  color: root.dim
                  font.pixelSize: Style.font.bodySmall
                  wrapMode: Text.WordWrap
                }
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
              foreground: root.foreground
              fontFamily: root.fontFamily
              onClicked: { root.close(); phone.show() }
            }
            Button {
              text: strings.t("action.family")
              iconText: "\u{f0c0}"
              bordered: true
              foreground: root.foreground
              fontFamily: root.fontFamily
              onClicked: root.openFamily("")
            }
            Button {
              text: strings.t("action.reapply")
              iconText: "\u{f0450}"
              bordered: true
              foreground: root.foreground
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
            fontFamily: root.fontFamily
            onClicked: root.setPref("animation", !checked)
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

    readonly property color text: Commons.Color.popups.text
    readonly property color dim: Qt.darker(Commons.Color.popups.text, 1.5)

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
          width: Style.space(400)
          height: card.implicitHeight + pad * 2
          radius: Style.cornerRadius
          color: Commons.Color.popups.background
          borderSpec: Border.surfaceSpec("popups", "border", Commons.Color.popups.border, Math.max(1, Style.space(2)))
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
              ThureaMark { id: phoneMark; Layout.preferredWidth: Style.space(36); Layout.preferredHeight: Style.space(36) }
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
                  fontFamily: root.fontFamily
                  onClicked: if (phone.mode !== modelData.id) { phone.mode = modelData.id; phone.start() }
                }
              }
            }

            // ── The code, dressed up: rounded modules on a white card, round-cornered finder eyes
            //    in Thurea blue. The "Keep my phone" code also has the logo in a clear centre: it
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
                  border.color: "#1d4a94"
                  antialiasing: true
                  Rectangle {
                    anchors.centerIn: parent
                    width: keepQr.u * 3; height: width
                    radius: keepQr.u * 0.9
                    color: "#1d4a94"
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
              color: Commons.Color.urgent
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
                color: Commons.Color.accent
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
                    Layout.preferredWidth: Style.space(22); Layout.preferredHeight: Style.space(22)
                    Layout.alignment: Qt.AlignTop
                    radius: width / 2
                    color: "transparent"
                    border.width: 1
                    border.color: Commons.Color.accent
                    CardText {
                      anchors.centerIn: parent
                      width: implicitWidth
                      text: String(index + 1)
                      color: Commons.Color.accent
                      font.pixelSize: Style.font.caption
                      font.bold: true
                    }
                  }
                  CardText { text: modelData; font.pixelSize: Style.font.bodySmall; lineHeight: 1.15 }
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
