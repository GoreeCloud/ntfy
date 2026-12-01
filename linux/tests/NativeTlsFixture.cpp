#include "NotifyClient.h"

#include <QCoreApplication>
#include <QFile>
#include <QSslCertificate>
#include <QSslConfiguration>
#include <QSslSocket>
#include <QTimer>
#include <QVariantMap>
#include <QSet>

int main(int argc, char **argv) {
    QCoreApplication app(argc, argv);
    const auto args = app.arguments();
    if (args.size() != 4) return 2;
    const bool basic = args.at(1) == "trusted-basic";
    const auto mode = basic ? QStringLiteral("trusted") : args.at(1);
    if (mode != "trusted" && mode != "untrusted" && mode != "wrong-host") return 2;
    const auto port = args.at(2);
    bool validPort = false;
    const int number = port.toInt(&validPort);
    if (!validPort || number < 1 || number > 65535) return 2;

    // Test-only executable. Add the ephemeral fixture CA only to this process.
    // No ignoreSslErrors, no production trust store changes.
    if (mode != "untrusted") {
        QFile pem(args.at(3));
        if (!pem.open(QIODevice::ReadOnly)) return 2;
        const auto certs = QSslCertificate::fromData(pem.readAll(), QSsl::Pem);
        if (certs.size() != 1) return 2;
        auto configuration = QSslConfiguration::defaultConfiguration();
        configuration.setCaCertificates(certs);
        configuration.setPeerVerifyMode(QSslSocket::VerifyPeer);
        QSslConfiguration::setDefaultConfiguration(configuration);
    }
    NotifyClient client;
    client.setServerUrl(QStringLiteral("https://") + (mode == "wrong-host" ? "localhost" : "127.0.0.1") + ":" + port);
    const auto credential = client.basicCredential("fixture", "synthetic password");
    if (credential != "Basic Zml4dHVyZTpzeW50aGV0aWMgcGFzc3dvcmQ=" ||
        client.basicParts(credential) != QStringList{"fixture", "synthetic password"} ||
        !client.basicCredential("invalid:user", "password").isEmpty() ||
        !client.basicCredential("fixture", QString(257, 'x')).isEmpty()) return 8;
    client.setApiToken(basic ? credential : QStringLiteral("synthetic-fixture-token"));
    client.setTopic("local-only");
    QStringList maximum;
    for (int i=0; i<client.topicLimit(); ++i) maximum.append(QStringLiteral("t%1").arg(i));
    if (client.topicLimit()!=16 || client.topics(maximum.join(",")).size()!=16 ||
        !client.topics((maximum+QStringList{"overflow"}).join(",")).isEmpty()) return 13;
    bool submitted = false;
    int syncPhase = 0;
    QObject::connect(&client, &NotifyClient::accountTopicsChanged, &app, [&]() {
        if (mode != "trusted" || !client.accountSynced()) return;
        if (syncPhase == 1 && client.accountTopics().contains("zz-added")) {
            if (client.accountTopics().size() != 16) { app.exit(12); return; }
            syncPhase = 2;
            QTimer::singleShot(0, &client, [&]() { client.removeAccountTopic("zz-added"); });
        } else if (syncPhase == 2 && !client.accountTopics().contains("zz-added")) {
            syncPhase = 3;
            QTimer::singleShot(0, &client, [&]() {
                client.stop();
                if (!client.messages().isEmpty() || client.publishing()) { app.exit(6); return; }
                qInfo("PASS account topic add, remove, readback and native TLS");
                app.quit();
            });
        }
    });
    auto checkMessages = [&]() {
        if (submitted) return;
        if (mode != "trusted") {
            if (!client.messages().isEmpty()) app.exit(3);
            return;
        }
        QSet<QString> ids;
        for (const auto &entry : client.messages()) {
            const auto record = entry.toMap();
            if (record.value("tags").toStringList() != QStringList{"fixture", "backup"}) { app.exit(10); return; }
            const auto topic = record.value("topic").toString();
            const auto id = record.value("id").toString();
            if ((topic != "alpha" && topic != "beta") || ids.contains(id)) {
                app.exit(4);
                return;
            }
            ids.insert(id);
        }
        if (!submitted && ids == QSet<QString>{"a1", "a2", "b1", "b2"}) {
            if (!client.liveTopics().contains("beta") || client.liveTopics().contains("denied") || client.liveTopics().contains("redirect")) { app.exit(8); return; }
            if (!client.accountSynced() || client.accountTopics().size() != 15 || client.accountTopics().contains("foreign") || client.accountTopics().contains("local-only")) { app.exit(11); return; }
            for (const auto &name : client.accountTopics()) {
                if (name != "denied" && name != "redirect" && !client.liveTopics().contains(name)) return;
            }
            submitted = true;
            if (client.unreadCount() != 4) { app.exit(9); return; }
            client.toggleMark("alpha", "a1", false);
            client.toggleMark("beta", "b1", true);
            if (client.unreadCount() != 3 ||
                client.filterMessages("", 1, client.messages(), "", "Starred").size() != 1 ||
                client.filterMessages("", 1, client.messages(), "", "Unread").size() != 3) { app.exit(9); return; }
            client.markAllRead();
            if (client.unreadCount() != 0) { app.exit(9); return; }
            qInfo("PASS session unread and starred inbox management");
            if (!client.validTags("fixture,backup") || client.validTags("a,a") || client.filterMessages("backup", 1, client.messages()).size() != 4) { app.exit(10); return; }
            client.publish("beta", "Synthetic", "Native TLS publish", 4, "fixture,backup");
        }
    };
    QObject::connect(&client, &NotifyClient::messagesChanged, &app, checkMessages);
    QObject::connect(&client, &NotifyClient::liveTopicsChanged, &app, checkMessages);
    QObject::connect(&client, &NotifyClient::publishSucceeded, &app, [&]() {
        if (!submitted) { app.exit(5); return; }
        syncPhase = 1;
        client.addAccountTopic("zz-added");
    });
    QTimer::singleShot(mode == "trusted" ? 16000 : 3200, &app, [&]() {
        const bool passed = mode != "trusted" && client.messages().isEmpty() && !submitted;
        client.stop();
        if (passed) qInfo("PASS native TLS rejected invalid trust/hostname");
        app.exit(passed ? 0 : 7);
    });
    client.refresh();
    return app.exec();
}
