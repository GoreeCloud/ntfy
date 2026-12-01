#include "NotifyClient.h"
#include "ProfileStore.h"

#include <QApplication>
#include <QSystemTrayIcon>
#include <QMenu>
#include <QIcon>
#include <QPixmap>
#include <QWindow>
#include <QTimer>
#include <QThread>
#include <QDebug>
#include <QQmlError>
#include <QQmlApplicationEngine>
#include <QQmlContext>

int main(int argc, char *argv[]) {
    QApplication app(argc, argv);
    QApplication::setApplicationName(QStringLiteral("GoreeCloud Notify"));
    app.setApplicationDisplayName(QStringLiteral("NTFY"));
    QApplication::setOrganizationName(QStringLiteral("GoreeCloud"));
    app.setDesktopFileName(QStringLiteral("org.goreecloud.Notify"));
    const QPixmap brandPixmap(QStringLiteral(":/notify/assets/org.goreecloud.Notify.png"));
    if (brandPixmap.isNull()) return 12;
    const QIcon brandIcon(brandPixmap);
    app.setWindowIcon(brandIcon);

    const bool smoke = app.arguments().contains(QStringLiteral("--smoke-test"));
    const bool traySmoke = app.arguments().contains(QStringLiteral("--tray-smoke-test"));
    const bool trayLossSmoke = app.arguments().contains(QStringLiteral("--tray-loss-smoke-test"));
    const bool trayTest = traySmoke || trayLossSmoke;
    if (trayTest && qEnvironmentVariable("NOTIFY_ISOLATED_TRAY_FIXTURE") != "1") return 9;
    if (trayTest) {
        for (int i = 0; i < 50 && !QSystemTrayIcon::isSystemTrayAvailable(); ++i) {
            QCoreApplication::processEvents();
            QThread::msleep(100);
        }
        if (!QSystemTrayIcon::isSystemTrayAvailable()) return 10;
    }
    bool qmlWarning = false;
    NotifyClient client;
    ProfileStore profiles;
    QQmlApplicationEngine engine;
    if (smoke || trayTest) QObject::connect(&engine, &QQmlApplicationEngine::warnings, &app,
        [&](const QList<QQmlError> &) { qmlWarning = true; });
    engine.rootContext()->setContextProperty(QStringLiteral("notify"), &client);
    engine.rootContext()->setContextProperty(QStringLiteral("profiles"), &profiles);
    const bool trayAvailable = QSystemTrayIcon::isSystemTrayAvailable();
    engine.rootContext()->setContextProperty(QStringLiteral("trayAvailable"), trayAvailable);
    engine.loadFromModule(QStringLiteral("GoreeCloud.Notify"), QStringLiteral("Main"));
    if (engine.rootObjects().isEmpty()) return 1;
    auto *window = qobject_cast<QWindow *>(engine.rootObjects().first());
    if (!window) return 1;
    QSystemTrayIcon tray(brandIcon);
    QMenu menu;
    auto *open = menu.addAction(QStringLiteral("Open NTFY"));
    auto *quit = menu.addAction(QStringLiteral("Disconnect and quit"));
    tray.setToolTip(QStringLiteral("NTFY"));
    tray.setContextMenu(&menu);
    QObject::connect(open, &QAction::triggered, window, [window]() { window->show(); window->raise(); window->requestActivate(); });
    QObject::connect(quit, &QAction::triggered, &app, [&]() {
        client.stop(); client.setApiToken(QString());
        if (traySmoke) {
            if (qmlWarning || !client.apiToken().isEmpty() || !client.messages().isEmpty()) app.exit(11);
            else { qInfo("PASS tray reopen and disconnect cleanup"); app.quit(); }
        } else app.quit();
    });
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
            client.stop(); client.setApiToken(QString());
            if (trayLossSmoke) {
                if (qmlWarning || !client.apiToken().isEmpty() || !client.messages().isEmpty()) app.exit(12);
                else { qInfo("PASS tray loss disconnect cleanup"); app.quit(); }
            } else app.quit();
        }
    });
    if (trayAvailable) trayCheck.start();
    if (trayTest) {
        // Synthetic UI state only. Never call refresh(), use a real profile, or connect to a server.
        QTimer::singleShot(600, &app, [&]() {
            client.setApiToken(QStringLiteral("synthetic-tray-only"));
            window->setProperty("connected", true);
            window->setProperty("keepInTray", true);
            window->close();
            if (window->isVisible() || !tray.isVisible() || app.quitOnLastWindowClosed() || qmlWarning) {
                app.exit(13); return;
            }
            qInfo("PASS tray close hides window");
            if (trayLossSmoke) { qInfo("TRAY_FIXTURE_READY"); return; }
            open->trigger();
            if (!window->isVisible() || tray.isVisible() || !app.quitOnLastWindowClosed()) {
                app.exit(14); return;
            }
            quit->trigger();
        });
        QTimer::singleShot(15000, &app, [&]() { app.exit(15); });
    }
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
