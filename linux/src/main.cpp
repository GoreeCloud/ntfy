#include "NotifyClient.h"
#include "ProfileStore.h"

#include <QApplication>
#include <QSystemTrayIcon>
#include <QMenu>
#include <QStyle>
#include <QWindow>
#include <QTimer>
#include <QQmlError>
#include <QQmlApplicationEngine>
#include <QQmlContext>

int main(int argc, char *argv[]) {
    QApplication app(argc, argv);
    QApplication::setApplicationName(QStringLiteral("GoreeCloud Notify"));
    QApplication::setOrganizationName(QStringLiteral("GoreeCloud"));

    const bool smoke = app.arguments().contains(QStringLiteral("--smoke-test"));
    bool qmlWarning = false;
    NotifyClient client;
    ProfileStore profiles;
    QQmlApplicationEngine engine;
    if (smoke) QObject::connect(&engine, &QQmlApplicationEngine::warnings, &app,
        [&](const QList<QQmlError> &) { qmlWarning = true; });
    engine.rootContext()->setContextProperty(QStringLiteral("notify"), &client);
    engine.rootContext()->setContextProperty(QStringLiteral("profiles"), &profiles);
    const bool trayAvailable = QSystemTrayIcon::isSystemTrayAvailable();
    engine.rootContext()->setContextProperty(QStringLiteral("trayAvailable"), trayAvailable);
    engine.loadFromModule(QStringLiteral("GoreeCloud.Notify"), QStringLiteral("Main"));
    if (engine.rootObjects().isEmpty()) return 1;
    auto *window = qobject_cast<QWindow *>(engine.rootObjects().first());
    if (!window) return 1;
    QSystemTrayIcon tray(app.style()->standardIcon(QStyle::SP_MessageBoxInformation));
    QMenu menu;
    auto *open = menu.addAction(QStringLiteral("Open GoreeCloud Notify"));
    auto *quit = menu.addAction(QStringLiteral("Disconnect and quit"));
    tray.setToolTip(QStringLiteral("GoreeCloud Notify"));
    tray.setContextMenu(&menu);
    QObject::connect(open, &QAction::triggered, window, [window]() { window->show(); window->raise(); window->requestActivate(); });
    QObject::connect(quit, &QAction::triggered, &app, [&]() { client.stop(); client.setApiToken(QString()); app.quit(); });
    QObject::connect(&tray, &QSystemTrayIcon::activated, window, [window](QSystemTrayIcon::ActivationReason reason) {
        if (reason == QSystemTrayIcon::Trigger || reason == QSystemTrayIcon::DoubleClick) {
            window->show(); window->raise(); window->requestActivate();
        }
    });
    // Hide only on explicit user opt-in and only when the desktop supports a tray.
    QObject::connect(window, &QWindow::visibleChanged, &app, [&](bool visible) {
        const bool keep = !visible && trayAvailable && window->property("keepInTray").toBool()
            && window->property("connected").toBool() && QSystemTrayIcon::isSystemTrayAvailable();
        if (keep) tray.show(); else tray.hide();
        app.setQuitOnLastWindowClosed(!keep);
    });
    QTimer trayCheck;
    trayCheck.setInterval(2000);
    QObject::connect(&trayCheck, &QTimer::timeout, &app, [&]() {
        if (!window->isVisible() && !QSystemTrayIcon::isSystemTrayAvailable()) {
            client.stop(); client.setApiToken(QString()); app.quit();
        }
    });
    if (trayAvailable) trayCheck.start();
    if (smoke) {
        const QVariantList sample{QVariantMap{{"title", "Garden"}, {"body", "Water"}, {"priority", 2}},
            QVariantMap{{"title", "Backup"}, {"body", "GARDEN"}, {"priority", 5}}};
        if (!client.validConnection("https://example.com:443/", "synthetic", "alpha,beta") ||
            client.validConnection("https://example.com/?", "synthetic", "alpha") ||
            client.validConnection("https://@example.com", "synthetic", "alpha") ||
            client.validConnection("https://example.com:0", "synthetic", "alpha") ||
            client.validConnection("https://example.com", "bad token", "alpha")) return 8;
        client.setTopic("alpha,beta");
        if (client.allowsAlert("alpha", 4, 100, 99)) return 5;
        client.setDesktopAlertsEnabled(true);
        client.setAlertMinimum(4);
        client.setMuted("alpha", true);
        if (client.allowsAlert("alpha", 5, 100, 99) ||
            client.allowsAlert("beta", 3, 100, 99) ||
            client.allowsAlert("beta", 4, 99, 99) ||
            !client.allowsAlert("beta", 4, 100, 99)) return 5;
        client.setDesktopAlertsEnabled(false);
        client.setAlertMinimum(1);
        client.setTopic("general");
        if (client.topics("alpha, beta") != QStringList{"alpha", "beta"} ||
            !client.topics("alpha,alpha").isEmpty() || !client.topics("alpha,*").isEmpty()) return 4;
        if (client.filterMessages(" garden ", 1, sample).size() != 2 ||
            client.filterMessages("garden", 3, sample).size() != 1 ||
            !client.filterMessages("missing", 1, sample).isEmpty()) return 3;
    }
    if (smoke) QTimer::singleShot(1200, &app, [&]() {
        app.exit(qmlWarning || !window->isVisible() || client.publishing() ? 2 : 0);
    });
    return app.exec();
}
