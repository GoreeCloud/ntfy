import QtQuick
import QtQuick.Controls
import QtQuick.Layouts
import GoreeCloud.Notify

ApplicationWindow {
    id: root
    visible: true
    width: 1100
    height: 760
    minimumWidth: 420
    minimumHeight: 520
    title: "NTFY"
    color: GoreeTokens.canvas

    property bool compact: width < 820
    property bool connected: false
    property string credential: authMode.currentIndex === 0
        ? notify.basicCredential(usernameInput.text, passwordInput.text)
        : (/^[!-~]{1,256}$/.test(tokenInput.text) ? tokenInput.text : "")
    function clearCredentials() { usernameInput.clear(); passwordInput.clear(); tokenInput.clear() }

    property bool keepInTray: false
    property string profileAction: ""
    property string profileStatus: ""
    Connections {
        target: profiles
        function onResult(message) { root.profileStatus = message }
        function onLoaded(server, token, topics) {
            if (!root.connected) {
                serverInput.text = server
                root.clearCredentials()
                var parts = notify.basicParts(token)
                authMode.currentIndex = parts.length === 2 ? 0 : 1
                if (parts.length === 2) { usernameInput.text = parts[0]; passwordInput.text = parts[1] }
                else tokenInput.text = token
                topicInput.text = topics
            }
        }
    }
    Dialog {
        id: profileConfirm
        modal: true
        title: root.profileAction === "save" ? "Save keyring profile?" :
            root.profileAction === "load" ? "Load keyring profile?" : "Forget keyring profile?"
        standardButtons: Dialog.Ok | Dialog.Cancel
        Label {
            width: 320
            wrapMode: Text.Wrap
            text: root.profileAction === "save" ? "Replace the local keyring profile with these connection fields." :
                root.profileAction === "load" ? "Replace connection fields without connecting." :
                "Remove the local keyring profile. This does not change the password or revoke a token."
        }
        onAccepted: {
            if (root.profileAction === "save") profiles.save(serverInput.text, root.credential, topicInput.text)
            else if (root.profileAction === "load") profiles.load()
            else { root.clearCredentials(); profiles.forget() }
        }
    }
    Dialog {
        id: topicManager
        modal: true
        title: "Manage subscriptions"
        width: Math.min(420, root.width - 32)
        standardButtons: Dialog.Ok | Dialog.Cancel
        onNamesChanged: { var button = standardButton(Dialog.Ok); if (button) button.enabled = names.length > 0 }
        property var names: []
        onOpened: { names = notify.topics(topicInput.text); newTopicName.clear() }
        onAccepted: { if (!root.connected && !profiles.busy && names.length > 0) topicInput.text = names.join(",") }
        ColumnLayout {
            width: parent.width
            Label {
                text: "Edit local subscriptions. This does not create server permissions."
                wrapMode: Text.Wrap
                Layout.fillWidth: true
            }
            Repeater {
                model: topicManager.names
                delegate: RowLayout {
                    required property string modelData
                    Layout.fillWidth: true
                    Label { text: "#" + modelData; textFormat: Text.PlainText; Layout.fillWidth: true; elide: Text.ElideRight }
                    Button {
                        text: "Remove"
                        enabled: topicManager.names.length > 1
                        onClicked: {
                            var name = modelData
                            topicManager.names = topicManager.names.filter(function(v) { return v !== name })
                        }
                    }
                }
            }
            TextField {
                id: newTopicName
                Layout.fillWidth: true
                placeholderText: "New topic name"
                Accessible.name: "New subscription topic"
                maximumLength: 65
            }
            Button {
                text: "Add subscription"
                enabled: /^[A-Za-z0-9_-]{1,64}$/.test(newTopicName.text.trim()) &&
                    topicManager.names.length < notify.topicLimit && topicManager.names.indexOf(newTopicName.text.trim()) < 0
                onClicked: {
                    topicManager.names = topicManager.names.concat([newTopicName.text.trim()])
                    newTopicName.clear()
                }
            }
        }
    }

    property string selectedPublishTopic: ""
    property string publishStatus: ""
    Dialog {
        id: accountTopicsDialog
        title: "Synced account topics"
        modal: true
        anchors.centerIn: parent
        width: Math.min(root.width - 32, 480)
        standardButtons: Dialog.Close
        property string removal: ""
        ColumnLayout {
            width: parent.width
            Label { Layout.fillWidth: true; wrapMode: Text.Wrap; text: notify.accountStatus }
            ScrollView {
                Layout.fillWidth: true
                Layout.preferredHeight: 220
                clip: true
                ColumnLayout {
                    width: accountTopicsDialog.availableWidth
                    Repeater {
                        model: notify.accountTopics
                        RowLayout {
                            required property string modelData
                            Layout.fillWidth: true
                            Label { Layout.fillWidth: true; text: "#" + modelData; textFormat: Text.PlainText; elide: Text.ElideRight }
                            Button { text: "Remove"; enabled: notify.accountSynced; onClicked: { accountTopicsDialog.removal = modelData; removeAccountDialog.open() } }
                        }
                    }
                }
            }
            RowLayout {
                Layout.fillWidth: true
                TextField { id: newAccountTopic; Layout.fillWidth: true; maximumLength: 65; placeholderText: "Topic name" }
                Button { text: "Add & sync"; enabled: notify.accountSynced && notify.topics(newAccountTopic.text).length === 1 && notify.topics(newAccountTopic.text)[0] === newAccountTopic.text; onClicked: { notify.addAccountTopic(newAccountTopic.text); newAccountTopic.clear() } }
            }
            Button { text: "Sync now"; onClicked: notify.syncTopics() }
        }
    }
    Dialog {
        id: removeAccountDialog
        title: "Remove account subscription?"
        modal: true
        anchors.centerIn: parent
        standardButtons: Dialog.Yes | Dialog.Cancel
        Label { text: "Remove this subscription across devices? Messages and permissions remain unchanged."; wrapMode: Text.Wrap; width: 300 }
        onAccepted: notify.removeAccountTopic(accountTopicsDialog.removal)
    }
    property var subscribedTopics: notify.accountSynced ? notify.accountTopics : notify.topics(topicInput.text)
    property var filteredMessages: notify.filterMessages(searchInput.text, minimumPriority.currentIndex + 1, notify.messages, topicFilter.currentIndex > 0 ? topicFilter.currentText : "", inboxMode.currentText)
    onConnectedChanged: if (!connected) { notify.desktopAlertsEnabled = false; notify.alertMinimum = 1; for (var i = 0; i < root.subscribedTopics.length; ++i) notify.setMuted(root.subscribedTopics[i], false); searchInput.clear(); inboxMode.currentIndex = 0; minimumPriority.currentIndex = 0; topicFilter.currentIndex = 0; publishTarget.currentIndex = -1; selectedPublishTopic = ""; noticeTitle.clear(); noticeBody.clear(); noticeTags.clear(); noticePriority.currentIndex = 2; publishStatus = "" }

    onClosing: function(close) {
        if (keepInTray && trayAvailable && connected) {
            close.accepted = false
            hide()
        }
    }

    Connections {
        target: notify
        function onPublishSucceeded() { noticeTitle.clear(); noticeBody.clear(); noticeTags.clear() }
    }
    onVisibleChanged: {
        if (!visible && connected && !(keepInTray && trayAvailable)) {
            connected = false
            notify.stop()
            notify.apiToken = ""
            root.clearCredentials()
        }
    }

    ColumnLayout {
        anchors.fill: parent
        anchors.margins: 24
        spacing: 20

        RowLayout {
            Layout.fillWidth: true
            spacing: 14
            Rectangle {
                width: 52; height: 52; radius: 18
                color: GoreeTokens.brand
                Label { anchors.centerIn: parent; text: "N"; color: GoreeTokens.brandForeground; font.pixelSize: 26; font.bold: true }
            }
            Column {
                spacing: 2
                Label { text: "NTFY"; font.pixelSize: 25; font.bold: true; color: GoreeTokens.text }
                Label { text: "Private, self-hosted notifications"; color: GoreeTokens.softText }
            }
            Item { Layout.fillWidth: true }
            Button { text: "Reconnect"; enabled: root.connected; onClicked: notify.refresh() }
        }

        Rectangle {
            Layout.fillWidth: true
            implicitHeight: settings.implicitHeight + 32
            color: GoreeTokens.surface
            radius: 18
            border.color: GoreeTokens.outline
            ColumnLayout {
                id: settings
                anchors.left: parent.left
                anchors.right: parent.right
                anchors.top: parent.top
                anchors.margins: 16
                spacing: 12
                Label { text: "Connection"; font.bold: true; font.pixelSize: 18; color: GoreeTokens.text }
                RowLayout {
                    Layout.fillWidth: true
                    spacing: 12
                    ColumnLayout {
                        Layout.fillWidth: true
                        Label { text: "Server URL"; color: GoreeTokens.softText }
                        TextField {
                            Layout.fillWidth: true
                            id: serverInput
                            text: "https://ntfy.goreecloud.com"
                            enabled: !root.connected && !profiles.busy
                            Accessible.name: "Server URL"
                            maximumLength: 2049

                            placeholderText: "https://notify.example.com"
                        }
                    }
                    ColumnLayout {
                        Layout.fillWidth: true
                        Label { text: "Authentication"; color: GoreeTokens.softText }
                        ComboBox {
                            id: authMode
                            Layout.fillWidth: true
                            model: ["Username & password", "Access token"]
                            enabled: !root.connected && !profiles.busy
                            Accessible.name: "Authentication method"
                            onActivated: root.clearCredentials()
                        }
                        TextField {
                            id: usernameInput
                            visible: authMode.currentIndex === 0
                            Layout.fillWidth: true
                            enabled: !root.connected && !profiles.busy
                            placeholderText: "Username"
                            Accessible.name: "Username"
                            maximumLength: 129
                        }
                        TextField {
                            id: passwordInput
                            visible: authMode.currentIndex === 0
                            Layout.fillWidth: true
                            enabled: !root.connected && !profiles.busy
                            echoMode: TextInput.Password
                            placeholderText: "Password"
                            Accessible.name: "Password"
                            maximumLength: 257
                        }
                        TextField {
                            id: tokenInput
                            visible: authMode.currentIndex === 1
                            Layout.fillWidth: true
                            enabled: !root.connected && !profiles.busy
                            echoMode: TextInput.Password
                            Accessible.name: "Access token"
                            placeholderText: "Private API token"
                            maximumLength: 257
                        }
                    }
                    ColumnLayout {
                        Layout.preferredWidth: 170
                        Label { text: "Topics (up to " + notify.topicLimit + ")"; color: GoreeTokens.softText }
                        TextField {
                            Layout.fillWidth: true
                            id: topicInput
                            text: "general"
                            enabled: !root.connected && !profiles.busy
                            Accessible.name: "Comma-separated topics"
                            maximumLength: 601

                        }
                        Button {
                            Layout.fillWidth: true
                            text: root.connected ? "Account topics" : "Manage local topics"
                            enabled: !profiles.busy
                            onClicked: { if (root.connected) accountTopicsDialog.open(); else topicManager.open() }
                        }
                    }
                }
                RowLayout {
                    Layout.fillWidth: true
                    Button {
                        text: root.connected ? "Sign out" : "Sign in"
                        enabled: !profiles.busy && (root.connected || notify.validConnection(serverInput.text, root.credential, topicInput.text))
                        onClicked: {
                            if (root.connected) { root.connected = false; notify.stop(); notify.apiToken = ""; root.clearCredentials() }
                            else { notify.serverUrl = serverInput.text; notify.topic = topicInput.text; notify.apiToken = root.credential; root.connected = true; notify.refresh() }
                        }
                    }
                    Switch {
                        id: desktopAlerts
                        text: "Desktop alerts (generic previews)"
                        checked: notify.desktopAlertsEnabled
                        Accessible.name: "Enable generic desktop notifications"
                        onToggled: notify.desktopAlertsEnabled = checked
                    }
                    Item { Layout.fillWidth: true }
                }
                RowLayout {
                    Layout.fillWidth: true
                    Label { text: "Optional desktop keyring"; color: GoreeTokens.softText }
                    Button { text: "Save"; enabled: !root.connected && !profiles.busy && notify.validConnection(serverInput.text, root.credential, topicInput.text); onClicked: { root.profileAction = "save"; profileConfirm.open() } }
                    Button { text: "Load"; enabled: !root.connected && !profiles.busy; onClicked: { root.profileAction = "load"; profileConfirm.open() } }
                    Button { text: "Forget"; enabled: !root.connected && !profiles.busy; onClicked: { root.profileAction = "forget"; profileConfirm.open() } }
                }
                Label {
                    Layout.fillWidth: true
                    wrapMode: Text.Wrap
                    text: root.profileStatus === "" ? "Off unless saved explicitly. Requires an available desktop Secret Service; no plaintext fallback." : root.profileStatus
                    color: GoreeTokens.softText
                }
                RowLayout {
                    visible: notify.desktopAlertsEnabled
                    Label { text: "Alert minimum priority"; color: GoreeTokens.softText }
                    ComboBox {
                        model: ["Minimum", "Low", "Default", "High", "Urgent"]
                        currentIndex: notify.alertMinimum - 1
                        onActivated: notify.alertMinimum = currentIndex + 1
                        Accessible.name: "Alert minimum priority"
                    }
                }
                Flow {
                    Layout.fillWidth: true
                    visible: root.connected && notify.desktopAlertsEnabled
                    spacing: 8
                    Repeater {
                        model: root.subscribedTopics
                        delegate: CheckBox {
                            required property string modelData
                            text: "Mute #" + modelData
                            checked: notify.mutedTopics.indexOf(modelData) >= 0
                            onToggled: notify.setMuted(modelData, checked)
                            Accessible.name: text
                        }
                    }
                }
                Switch {
                    text: "Keep receiving in system tray when closed"
                    visible: trayAvailable
                    checked: root.keepInTray
                    enabled: !root.connected
                    onToggled: root.keepInTray = checked
                    Accessible.name: "Enable session-only tray subscription"
                }
                Label {
                    text: "Optional while this app is running · no message content in OS notifications"
                    color: GoreeTokens.softText
                    wrapMode: Text.Wrap
                    Layout.fillWidth: true
                }
                Label {
                    text: notify.status + (root.connected ? " · " + notify.accountStatus : "")
                    color: GoreeTokens.softText
                    wrapMode: Text.Wrap
                    Layout.fillWidth: true
                    Accessible.role: Accessible.StaticText
                }
            }
        }

        SplitView {
            Layout.fillWidth: true
            Layout.fillHeight: true
            orientation: root.compact ? Qt.Vertical : Qt.Horizontal

            Rectangle {
                SplitView.preferredWidth: 420
                SplitView.preferredHeight: 320
                SplitView.minimumWidth: 280
                color: GoreeTokens.surface
                radius: 18
                border.color: GoreeTokens.outline
                ColumnLayout {
                    anchors.fill: parent
                    anchors.margins: 20
                    spacing: 12
                    Label { text: "New notification"; font.pixelSize: 21; font.bold: true; color: GoreeTokens.text }
                    ComboBox {
                        id: publishTarget
                        Layout.fillWidth: true
                        model: notify.liveTopics
                        currentIndex: -1
                        displayText: root.selectedPublishTopic === "" ? "Choose publish topic" : root.selectedPublishTopic
                        onActivated: root.selectedPublishTopic = currentText
                        enabled: root.connected && notify.liveTopics.length > 0 && !notify.publishing
                        Accessible.name: "Publish topic"
                    }
                    Label { text: "Title (optional)"; color: GoreeTokens.softText }
                    TextField { id: noticeTitle; enabled: root.connected && notify.liveTopics.length > 0 && !notify.publishing; Layout.fillWidth: true; maximumLength: 161; placeholderText: "Service update"; Accessible.name: "Notification title" }
                    Label { text: "Message"; color: GoreeTokens.softText }
                    TextArea {
                        id: noticeBody
                        enabled: root.connected && notify.liveTopics.length > 0 && !notify.publishing
                        Layout.fillWidth: true
                        Layout.fillHeight: true
                        wrapMode: TextArea.Wrap
                        onTextChanged: if (text.length > 4097) text = text.substring(0, 4097)
                        placeholderText: "What should your devices know?"
                        Accessible.name: "Notification message"
                    }
                    TextField {
                        id: noticeTags
                        Layout.fillWidth: true
                        enabled: root.connected && notify.liveTopics.length > 0 && !notify.publishing
                        maximumLength: 264
                        placeholderText: "Tags (optional, comma-separated)"
                        Accessible.name: "Notification tags"
                    }
                    Label { visible: !notify.validTags(noticeTags.text); text: "Use up to 8 unique tags"; color: GoreeTokens.text; wrapMode: Text.Wrap; Layout.fillWidth: true }
                    Label { text: "Priority"; color: GoreeTokens.softText }
                    ComboBox {
                        id: noticePriority
                        enabled: root.connected && notify.liveTopics.length > 0 && !notify.publishing
                        Layout.fillWidth: true
                        model: ["Minimum", "Low", "Default", "High", "Urgent"]
                        currentIndex: 2
                        Accessible.name: "Notification priority"
                    }
                    Label { visible: noticeTitle.text.length > 160 || noticeBody.text.length > 4096; text: "Shorten title or message before sending"; color: GoreeTokens.text; wrapMode: Text.Wrap; Layout.fillWidth: true }
                    Button {
                        Layout.fillWidth: true
                        text: notify.publishing ? "Publishing…" : "Publish notification"
                        enabled: notify.validTags(noticeTags.text) && noticeTitle.text.length <= 160 && noticeBody.text.length <= 4096 && noticeBody.text.trim().length > 0 && root.connected && notify.liveTopics.length > 0 && !notify.publishing && notify.liveTopics.indexOf(root.selectedPublishTopic) >= 0
                        onClicked: {
                            notify.publish(root.selectedPublishTopic, noticeTitle.text, noticeBody.text, noticePriority.currentIndex + 1, noticeTags.text)

                        }
                    }
                }
            }
            Rectangle {
                SplitView.fillWidth: true
                SplitView.fillHeight: true
                color: GoreeTokens.surface
                radius: 18
                border.color: GoreeTokens.outline
                ColumnLayout {
                    anchors.fill: parent
                    anchors.margins: 20
                    spacing: 12
                    RowLayout {
                        Layout.fillWidth: true
                        Label { text: "Inbox"; font.pixelSize: 21; font.bold: true; color: GoreeTokens.text }
                        Item { Layout.fillWidth: true }
                        Label { text: root.filteredMessages.length + " of " + notify.messages.length; color: GoreeTokens.softText }
                    }
                    RowLayout {
                        Layout.fillWidth: true
                        Label { text: notify.unreadCount + " unread · Session only"; color: GoreeTokens.softText; Layout.fillWidth: true; wrapMode: Text.Wrap }
                        Button { text: "Mark all read"; enabled: notify.unreadCount > 0; onClicked: notify.markAllRead() }
                    }
                    ComboBox {
                        id: inboxMode
                        Layout.fillWidth: true
                        model: ["All", "Unread", "Starred"]
                        Accessible.name: "Inbox view"
                    }
                    TextField {
                        id: searchInput
                        Layout.fillWidth: true
                        maximumLength: 160
                        placeholderText: "Search inbox"
                        Accessible.name: "Search inbox"
                    }
                    ComboBox {
                        id: topicFilter
                        Layout.fillWidth: true
                        model: {
                            var choices = ["All topics"]
                            for (var i = 0; i < root.subscribedTopics.length; ++i) choices.push(root.subscribedTopics[i])
                            return choices
                        }
                        Accessible.name: "Filter topic"
                    }
                    RowLayout {
                        Layout.fillWidth: true
                        Label { text: "Minimum priority"; color: GoreeTokens.softText }
                        ComboBox {
                            id: minimumPriority
                            Layout.fillWidth: true
                            model: ["All", "Low", "Default", "High", "Urgent"]
                            Accessible.name: "Minimum priority"
                        }
                        Button { text: "Clear"; onClicked: { searchInput.clear(); inboxMode.currentIndex = 0; minimumPriority.currentIndex = 0; topicFilter.currentIndex = 0 } }
                    }
                    Label {
                        visible: root.filteredMessages.length === 0
                        Layout.fillWidth: true
                        Layout.fillHeight: true
                        text: notify.messages.length === 0 ? "Connect to a topic or publish a message to get started." : "No messages match these filters."
                        color: GoreeTokens.softText
                        horizontalAlignment: Text.AlignHCenter
                        verticalAlignment: Text.AlignVCenter
                        wrapMode: Text.Wrap
                    }
                    ListView {
                        visible: root.filteredMessages.length > 0
                        Layout.fillWidth: true
                        Layout.fillHeight: true
                        clip: true
                        spacing: 12
                        model: root.filteredMessages
                        delegate: Rectangle {
                            required property var modelData
                            width: ListView.view.width
                            implicitHeight: details.implicitHeight + 24
                            radius: 12
                            color: GoreeTokens.tonal
                            ColumnLayout {
                                id: details
                                anchors.left: parent.left
                                anchors.right: parent.right
                                anchors.top: parent.top
                                anchors.margins: 12
                                Label { textFormat: Text.PlainText; text: "#" + modelData.topic + " · Priority " + modelData.priority; color: GoreeTokens.softText }
                                Label { textFormat: Text.PlainText; visible: !!modelData.title; text: modelData.title || ""; font.bold: true; color: GoreeTokens.text; wrapMode: Text.Wrap; Layout.fillWidth: true }
                                Label { textFormat: Text.PlainText; text: modelData.body; color: GoreeTokens.text; wrapMode: Text.Wrap; Layout.fillWidth: true }
                                Label { visible: modelData.tags && modelData.tags.length > 0; textFormat: Text.PlainText; text: modelData.tags ? modelData.tags.join(" · ") : ""; color: GoreeTokens.softText; wrapMode: Text.Wrap; Layout.fillWidth: true }
                                RowLayout {
                                    Button { text: modelData.read ? "Mark unread" : "Mark read"; onClicked: notify.toggleMark(modelData.topic, modelData.id, false) }
                                    Button { text: modelData.starred ? "Unstar" : "Star"; onClicked: notify.toggleMark(modelData.topic, modelData.id, true) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
