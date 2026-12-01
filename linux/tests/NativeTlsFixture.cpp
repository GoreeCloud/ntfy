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
    client.setTopic(mode == "trusted" ? "alpha,beta,gamma,delta,epsilon,zeta,redirect,denied" : "alpha");
    bool submitted = false;
    QObject::connect(&client, &NotifyClient::messagesChanged, &app, [&]() {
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
    });
    QObject::connect(&client, &NotifyClient::publishSucceeded, &app, [&]() {
        if (!submitted) { app.exit(5); return; }
        client.stop();
        if (!client.messages().isEmpty() || client.publishing()) { app.exit(6); return; }
        qInfo("PASS native TLS stream, independent replay, deduplication, publish and disconnect");
        app.quit();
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
