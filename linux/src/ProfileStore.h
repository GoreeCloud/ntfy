#pragma once
#include <QObject>
#include <QString>
#include <QFutureWatcher>
#include <QVariantMap>
#include <QSharedPointer>
typedef struct _GCancellable GCancellable;

// One explicitly selected OS keyring profile. No plaintext settings file.
class ProfileStore final : public QObject {
    Q_OBJECT
    Q_PROPERTY(bool busy READ busy NOTIFY busyChanged)
public:
    explicit ProfileStore(QObject *parent = nullptr);
    ~ProfileStore() override;
    bool busy() const { return m_busy; }
    Q_INVOKABLE void save(const QString &server, const QString &token, const QString &topics);
    Q_INVOKABLE void load();
    Q_INVOKABLE void forget();
signals:
    void busyChanged();
    void result(const QString &message);
    void loaded(const QString &server, const QString &token, const QString &topics);
private:
    void launch(const QString &operation, const QVariantMap &fields = {});
    QFutureWatcher<QVariantMap> *m_watcher = nullptr;
    QSharedPointer<GCancellable> m_cancel;
    bool m_busy = false;
};
