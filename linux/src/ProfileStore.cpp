#include <libsecret/secret.h>
#include "ProfileStore.h"
#include "NotifyCredential.h"
#include "TopicLimits.h"
#include <QtConcurrent/QtConcurrentRun>
#include <QJsonDocument>
#include <QJsonObject>
#include <QRegularExpression>
#include <QSet>
#include <QUrl>
#include <cstring>

namespace {
const SecretSchema schema = {"org.goreecloud.Notify.ConnectionProfile", SECRET_SCHEMA_NONE,
    {{"slot", SECRET_SCHEMA_ATTRIBUTE_STRING}, {nullptr, SECRET_SCHEMA_ATTRIBUTE_STRING}}};

bool valid(const QVariantMap &fields) {
    const auto server = fields.value("server").toString();
    const auto token = fields.value("token").toString();
    const auto topics = fields.value("topics").toString();
    const QUrl url(server, QUrl::StrictMode);
    if (server.size() > 2048 || !url.isValid() || url.scheme() != "https" || url.host().isEmpty() ||
        url.authority().contains('@') || url.authority().endsWith(':') || url.port(-1) == 0 || server.contains(QRegularExpression(QStringLiteral("[\\s\\x00-\\x1f\\x7f\\\\]"))) || (!url.path().isEmpty() && url.path() != "/") ||
        url.hasQuery() || url.hasFragment() || NotifyCredential::authorization(token).isEmpty() || topics.size() > TopicLimits::maxListCharacters) return false;
    const auto names = topics.split(',');
    if (names.isEmpty() || names.size() > TopicLimits::maxTopics) return false;
    QSet<QString> seen;
    const QRegularExpression topicRe("^[A-Za-z0-9_-]{1,64}$");
    for (const auto &raw : names) {
        const auto name = raw.trimmed();
        if (!topicRe.match(name).hasMatch() || seen.contains(name)) return false;
        seen.insert(name);
    }
    return true;
}
}

ProfileStore::ProfileStore(QObject *parent) : QObject(parent) {}

ProfileStore::~ProfileStore() {
    if (m_cancel) g_cancellable_cancel(m_cancel.data());
    if (m_watcher) m_watcher->waitForFinished();
}

void ProfileStore::save(const QString &server, const QString &token, const QString &topics) {
    const QVariantMap fields{{"server", server}, {"token", token}, {"topics", topics}};
    if (!valid(fields)) { emit result(QStringLiteral("Enter valid HTTPS origin, credentials and topics")); return; }
    launch("save", fields);
}

void ProfileStore::load() { launch("load"); }
void ProfileStore::forget() { launch("forget"); }

void ProfileStore::launch(const QString &operation, const QVariantMap &fields) {
    if (m_busy) return;
    m_busy = true;
    m_cancel = QSharedPointer<GCancellable>(g_cancellable_new(), [](GCancellable *value) { g_object_unref(value); });
    const auto cancel = m_cancel;
    emit busyChanged();
    m_watcher = new QFutureWatcher<QVariantMap>(this);
    auto *watcher = m_watcher;
    connect(watcher, &QFutureWatcher<QVariantMap>::finished, this, [this, watcher] {
        const auto value = watcher->result();
        m_watcher = nullptr;
        watcher->deleteLater();
        m_cancel.clear();
        if (value.value("ok").toBool()) {
            if (value.value("operation") == "load")
                emit loaded(value.value("server").toString(), value.value("token").toString(), value.value("topics").toString());
            emit result(value.value("message").toString());
        } else emit result(QStringLiteral("Keyring operation failed · no plaintext fallback"));
        m_busy = false;
        emit busyChanged();
    });
    watcher->setFuture(QtConcurrent::run([operation, fields, cancel]() -> QVariantMap {
        GError *error = nullptr;
        QVariantMap result{{"operation", operation}, {"ok", false}};
        if (operation == "save") {
            auto payload = QJsonDocument(QJsonObject::fromVariantMap(fields)).toJson(QJsonDocument::Compact);
            if (payload.size() <= 8192) {
                const bool ok = secret_password_store_sync(&schema, SECRET_COLLECTION_DEFAULT,
                    "GoreeCloud Notify connection profile", payload.constData(), cancel.data(), &error,
                    "slot", "default", nullptr);
                result["ok"] = ok && !error;
                result["message"] = QStringLiteral("Connection profile saved in desktop keyring");
            }
            payload.fill('\0');
        } else if (operation == "load") {
            gchar *secret = secret_password_lookup_nonpageable_sync(&schema, cancel.data(), &error,
                "slot", "default", nullptr);
            if (secret) {
                const auto length = strnlen(secret, 8193);
                if (!error && length <= 8192) {
                    auto payload = QByteArray(secret, qsizetype(length));
                    const auto parsed = QJsonDocument::fromJson(payload);
                    payload.fill('\0');
                    if (parsed.isObject() && valid(parsed.object().toVariantMap())) {
                        const auto value = parsed.object().toVariantMap();
                        for (const auto &name : {"server", "token", "topics"}) result[name] = value.value(name);
                        result["ok"] = true;
                        result["message"] = QStringLiteral("Profile loaded · connect manually");
                    }
                }
                secret_password_free(secret);
            }
        } else if (operation == "forget") {
            // A false result can also mean no matching item existed; do not
            // claim deletion unless the provider confirms the operation.
            const bool ok = secret_password_clear_sync(&schema, cancel.data(), &error,
                "slot", "default", nullptr);
            result["ok"] = ok && !error;
            result["message"] = QStringLiteral("Saved profile removed from keyring");
        }
        if (error) g_error_free(error);
        return result;
    }));
}
