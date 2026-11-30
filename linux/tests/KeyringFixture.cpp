#include "ProfileStore.h"
#include "NotifyCredential.h"
#include <QCoreApplication>
#include <QTimer>
#include <QDebug>

int main(int argc, char **argv) {
    QCoreApplication app(argc, argv);
    const auto args = app.arguments();
    if (args.size() != 2 || (args.at(1) != "available" && args.at(1) != "unavailable")) return 2;
    // Never execute this fixture against the user's desktop keyring.
    if (qEnvironmentVariable("NOTIFY_ISOLATED_KEYRING_FIXTURE") != "1") return 2;
    const bool available = args.at(1) == "available";
    const QString server = "https://notify.example.invalid";
    QString token = "synthetic-keyring-fixture-only";
    const QString topics = "alpha,beta";
    ProfileStore store;
    int step = 0;
    QString outcome;
    bool loaded = false;
    QObject::connect(&store, &ProfileStore::result, &app, [&](const QString &message) { outcome = message; });
    QObject::connect(&store, &ProfileStore::loaded, &app, [&](const QString &s, const QString &t, const QString &n) {
        if ((step != 2 && step != 6) || s != server || t != token || n != topics) { app.exit(3); return; }
        loaded = true;
    });
    QObject::connect(&store, &ProfileStore::busyChanged, &app, [&]() {
        if (store.busy()) return;
        const bool failure = outcome.startsWith("Keyring operation failed");
        if (!available) { app.exit(failure && !loaded ? 0 : 4); return; }
        if (step == 0 && failure && !loaded) {
            step = 1; store.save(server, token, topics);
        } else if (step == 1 && outcome.contains("saved")) {
            step = 2; store.load();
        } else if (step == 2 && outcome.contains("loaded") && loaded) {
            step = 5; loaded = false;
            token = NotifyCredential::basic("fixture", "synthetic password");
            store.save(server, token, topics);
        } else if (step == 5 && outcome.contains("saved")) {
            step = 6; store.load();
        } else if (step == 6 && outcome.contains("loaded") && loaded) {
            step = 3; store.forget();
        } else if (step == 3 && outcome.contains("removed")) {
            step = 4; loaded = false; store.load();
        } else if (step == 4 && failure && !loaded) {
            qInfo("PASS isolated Secret Service save/load/forget and missing-profile rejection");
            app.quit();
        } else {
            app.exit(5);
        }
    });
    QTimer::singleShot(15000, &app, [&]() { app.exit(6); });
    QTimer::singleShot(0, &app, [&]() {
        if (available) store.load();
        else store.save(server, token, topics);
    });
    return app.exec();
}
