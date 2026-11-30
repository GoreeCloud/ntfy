#include "NotifyClient.h"

#include <QApplication>
#include <QSystemTrayIcon>
#include <QMenu>
#include <QStyle>
#include <QWindow>
#include <QTimer>
#include <QQmlApplicationEngine>
#include <QQmlContext>

int main(int argc, char *argv[]) {
    QApplication app(argc, argv);
    QApplication::setApplicationName(QStringLiteral("GoreeCloud Notify"));
    QApplication::setOrganizationName(QStringLiteral("GoreeCloud"));

    NotifyClient client;
    QQmlApplicationEngine engine;
    engine.rootContext()->setContextProperty(QStringLiteral("notify"), &client);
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
    return app.exec();
}
