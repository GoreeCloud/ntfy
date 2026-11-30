#include "NotifyClient.h"

#include <QDBusConnection>
#include <QDBusMessage>
#include <QDBusPendingCall>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QNetworkReply>
#include <QNetworkRequest>
#include <QRegularExpression>
#include <QSharedPointer>
#include <QSet>

NotifyClient::NotifyClient(QObject *parent) : QObject(parent) {}

void NotifyClient::resetConnectionState() {
    ++m_configurationEpoch;
    m_hasBaseline = false;
    m_lastSeenId.clear();
    m_loading = false;
    m_messages.clear();
    setStatus(QStringLiteral("Disconnected"));
    emit messagesChanged();
}
void NotifyClient::setServerUrl(const QString &value) {
    const auto cleaned = value.trimmed();
    if (m_serverUrl == cleaned) return;
    m_serverUrl = cleaned;
    resetConnectionState();
    emit settingsChanged();
}
void NotifyClient::setApiToken(const QString &value) {
    if (m_apiToken == value) return;
    m_apiToken = value;
    resetConnectionState();
    emit settingsChanged();
}
void NotifyClient::setTopic(const QString &value) {
    const auto cleaned = value.trimmed();
    if (m_topic == cleaned) return;
    m_topic = cleaned;
    resetConnectionState();
    emit settingsChanged();
}
void NotifyClient::setDesktopAlertsEnabled(bool enabled) {
    if (m_desktopAlertsEnabled == enabled) return;
    m_desktopAlertsEnabled = enabled;
    emit desktopAlertsEnabledChanged();
}
void NotifyClient::notifyDesktop() const {
    // D-Bus receives only generic text; never transmit topics, message
    // bodies, bearer credentials, or other private event metadata.
    const auto bus = QDBusConnection::sessionBus();
    if (!bus.isConnected()) return;
    QDBusMessage msg = QDBusMessage::createMethodCall(
        QStringLiteral("org.freedesktop.Notifications"),
        QStringLiteral("/org/freedesktop/Notifications"),
        QStringLiteral("org.freedesktop.Notifications"),
        QStringLiteral("Notify"));
    msg.setArguments({
        QStringLiteral("GoreeCloud Notify"),
        QVariant::fromValue(uint(0)),
        QStringLiteral("dialog-information"),
        QStringLiteral("GoreeCloud Notify"),
        QStringLiteral("A new private notification is available."),
        QStringList{},
        QVariantMap{},
        5000
    });
    bus.asyncCall(msg, 1000);
}
void NotifyClient::setStatus(const QString &value) {
    if (m_status == value) return;
    m_status = value;
    emit statusChanged();
}

bool NotifyClient::ready() {
    const QUrl url(m_serverUrl);
    const bool secure = url.scheme() == QStringLiteral("https");
    static const QRegularExpression topicRe(QStringLiteral("^[A-Za-z0-9_-]{1,64}$"));
    if (!url.isValid() || !secure || url.host().isEmpty() ||
        !url.userInfo().isEmpty() || (url.path() != QString() && url.path() != QStringLiteral("/")) ||
        !url.query().isEmpty() || !url.fragment().isEmpty() ||
        !topicRe.match(m_topic).hasMatch() || m_apiToken.isEmpty() || m_apiToken.size() > 256 || m_apiToken.contains(QRegularExpression(QStringLiteral("[^!-~]")))) {
        setStatus(QStringLiteral("Use an HTTPS origin, a valid topic and a valid access token"));
        return false;
    }
    return true;
}

QNetworkRequest NotifyClient::makeRequest(const QString &suffix) const {
    QUrl url(m_serverUrl);
    url.setPath(suffix);
    QNetworkRequest request(url);
    request.setRawHeader("Authorization", QByteArray("Bearer ") + m_apiToken.toUtf8());
    request.setRawHeader("Accept", "application/json");
    request.setTransferTimeout(12000);
    // Do not forward a bearer token to any redirect target, even with a
    // same-origin redirect that could be misconfigured upstream.
    request.setAttribute(QNetworkRequest::RedirectPolicyAttribute,
                         QNetworkRequest::ManualRedirectPolicy);
    return request;
}

void NotifyClient::refresh() {
    if (m_loading || !ready()) return;
    m_loading = true;
    QNetworkRequest request = makeRequest(QStringLiteral("/"));
    // Set the query separately: QUrl::setPath encodes a literal '?'.
    QUrl url = request.url();
    url.setPath(QStringLiteral("/") + m_topic + QStringLiteral("/json"));
    url.setQuery(QStringLiteral("poll=1&since=10m"));
    request.setUrl(url);
    const quint64 epoch = m_configurationEpoch;
    auto *reply = m_network.get(request);
    // Keep untrusted server responses below 1 MiB, even if a misconfigured
    // server ignores ?limit=50 and sends arbitrary JSON.
    const auto payload = QSharedPointer<QByteArray>::create();
    reply->setReadBufferSize(16384);
    connect(reply, &QIODevice::readyRead, this, [reply, payload]() {
        if (payload->size() + reply->bytesAvailable() > (1 << 20)) {
            reply->abort();
            return;
        }
        payload->append(reply->readAll());
    });
    connect(reply, &QNetworkReply::finished, this, [this, reply, epoch, payload]() {
        if (epoch != m_configurationEpoch) {
            reply->deleteLater();
            return;
        }
        m_loading = false;
        const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        const QByteArray tail = reply->readAll();
        const bool bounded = payload->size() + tail.size() <= (1 << 20);
        if (bounded) payload->append(tail);
        const bool ok = bounded && reply->error() == QNetworkReply::NoError && status == 200;
        reply->deleteLater();
        if (!ok) {
            setStatus(QStringLiteral("Could not load notifications (HTTP %1)").arg(status));
            return;
        }
        QVariantList next;
        QSet<QString> ids;
        for (const auto &line : payload->split('\n')) {
            if (line.trimmed().isEmpty()) continue;
            QJsonParseError error;
            const auto document = QJsonDocument::fromJson(line, &error);
            if (error.error != QJsonParseError::NoError || !document.isObject()) {
                setStatus(QStringLiteral("Unexpected server response")); return;
            }
            const auto item = document.object();
            const auto id = item.value(QStringLiteral("id")).toString();
            if (item.value(QStringLiteral("event")).toString() != QStringLiteral("message") ||
                item.value(QStringLiteral("topic")).toString() != m_topic || id.isEmpty() || ids.contains(id)) continue;
            ids.insert(id);
            next.prepend(QVariantMap{{QStringLiteral("id"), id},
                {QStringLiteral("title"), item.value(QStringLiteral("title")).toString()},
                {QStringLiteral("body"), item.value(QStringLiteral("message")).toString()},
                {QStringLiteral("priority"), item.value(QStringLiteral("priority")).toInt(3)}});
            if (next.size() > 50) next.removeLast();
        }
        const QString newest = next.isEmpty() ? QString() : next.first().toMap().value(QStringLiteral("id")).toString();
        // First successful response is the baseline, not a "new alert".
        // Subsequent refreshes compare the latest server-supplied ID.
        const bool fresh = m_hasBaseline && !newest.isEmpty() && newest != m_lastSeenId;
        m_hasBaseline = true;
        m_lastSeenId = newest;
        m_messages = next;
        emit messagesChanged();
        if (fresh && m_desktopAlertsEnabled) notifyDesktop();
        setStatus(QStringLiteral("Connected · showing latest topic notifications"));
    });
}

void NotifyClient::publish(const QString &title, const QString &body, int priority) {
    if (!ready()) return;
    if (body.trimmed().isEmpty() || body.size() > 4096 || title.size() > 160 ||
        priority < 1 || priority > 5) {
        setStatus(QStringLiteral("Message fields are outside allowed limits"));
        return;
    }
    QNetworkRequest request = makeRequest(QStringLiteral("/"));
    request.setHeader(QNetworkRequest::ContentTypeHeader, QStringLiteral("application/json"));
    const auto payload = QJsonDocument(QJsonObject{
        {QStringLiteral("title"), title},
        {QStringLiteral("message"), body},
        {QStringLiteral("topic"), m_topic},
        {QStringLiteral("priority"), priority}
    }).toJson(QJsonDocument::Compact);
    const quint64 epoch = m_configurationEpoch;
    auto *reply = m_network.post(request, payload);
    connect(reply, &QNetworkReply::finished, this, [this, reply, epoch]() {
        if (epoch != m_configurationEpoch) {
            reply->deleteLater();
            return;
        }
        const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        const bool ok = reply->error() == QNetworkReply::NoError && status == 200;
        reply->deleteLater();
        if (!ok) {
            setStatus(QStringLiteral("Publish failed (HTTP %1)").arg(status));
            return;
        }
        setStatus(QStringLiteral("Notification published"));
        refresh();
    });
}
