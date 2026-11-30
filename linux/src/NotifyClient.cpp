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
#include <QDateTime>

NotifyClient::NotifyClient(QObject *parent) : QObject(parent) {
    m_retry.setSingleShot(true);
    connect(&m_retry, &QTimer::timeout, this, &NotifyClient::refresh);
}

void NotifyClient::stop() {
    m_active = false;
    ++m_configurationEpoch;
    m_retry.stop();
    if (m_publish) {
        auto pending = m_publish;
        m_publish.clear();
        emit publishingChanged();
        pending->abort();
    }
    if (m_stream) {
        auto reply = m_stream;
        m_stream.clear();
        reply->abort();
    }
    m_frame.clear();
    m_seen.clear();
    m_seenOrder.clear();
    m_lastSeenId.clear();
    m_sessionStart = 0;
    m_retryMs = 1000;
    m_messages.clear();
    setStatus(QStringLiteral("Disconnected"));
    emit messagesChanged();
}

void NotifyClient::resetConnectionState() { stop(); }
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

QStringList NotifyClient::topics(const QString &value) const {
    if (value.size() > 600) return {};
    QStringList names = value.split(',');
    static const QRegularExpression re(QStringLiteral("^[A-Za-z0-9_-]{1,64}$"));
    QSet<QString> seen;
    if (names.size() > 8) return {};
    for (auto &name : names) {
        name = name.trimmed();
        if (!re.match(name).hasMatch() || seen.contains(name)) return {};
        seen.insert(name);
    }
    return names;
}

bool NotifyClient::ready() {
    const QUrl url(m_serverUrl);
    const bool secure = url.scheme() == QStringLiteral("https");
    if (!url.isValid() || !secure || url.host().isEmpty() ||
        !url.userInfo().isEmpty() || (url.path() != QString() && url.path() != QStringLiteral("/")) ||
        !url.query().isEmpty() || !url.fragment().isEmpty() ||
        topics(m_topic).isEmpty() || m_apiToken.isEmpty() || m_apiToken.size() > 256 || m_apiToken.contains(QRegularExpression(QStringLiteral("[^!-~]")))) {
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
    if (m_stream || !ready()) return;
    m_active = true;
    m_retry.stop();
    if (!m_sessionStart) m_sessionStart = QDateTime::currentSecsSinceEpoch();
    auto request = makeRequest(QStringLiteral("/") + topics(m_topic).join(",") + QStringLiteral("/json"));
    QUrl url = request.url();
    url.setQuery(QStringLiteral("since=") + (m_lastSeenId.isEmpty() ? QStringLiteral("10m") : m_lastSeenId));
    request.setUrl(url);
    request.setTransferTimeout(90000);
    const quint64 epoch = m_configurationEpoch;
    auto *reply = m_network.get(request);
    m_stream = reply;
    reply->setReadBufferSize(16384);
    m_frame.clear();
    connect(reply, &QIODevice::readyRead, this, [this, reply, epoch]() {
        if (epoch != m_configurationEpoch || reply != m_stream) return;
        if (reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt() != 200) {
            reply->readAll(); return;
        }
        while (reply->bytesAvailable()) {
            const auto chunk = reply->read(16384);
            if (chunk.isEmpty()) break;
            for (char byte : chunk) {
                if (byte != '\n') {
                    if (m_frame.size() >= 65536) { reply->abort(); return; }
                    m_frame.append(byte);
                    continue;
                }
                const auto line = m_frame.trimmed();
                m_frame.clear();
                if (line.isEmpty()) continue;
                QJsonParseError error;
                const auto document = QJsonDocument::fromJson(line, &error);
                if (error.error != QJsonParseError::NoError || !document.isObject()) { reply->abort(); return; }
                const auto item = document.object();
                const auto event = item.value(QStringLiteral("event")).toString();
                if (event == QStringLiteral("open")) {
                    setStatus(reply->rawHeader("X-Messages-Truncated") == "1" ?
                        QStringLiteral("Live · older history truncated") : QStringLiteral("Live connection"));
                    continue;
                }
                if (event != QStringLiteral("message") || !topics(m_topic).contains(item.value(QStringLiteral("topic")).toString())) continue;
                const auto id = item.value(QStringLiteral("id")).toString();
                static const QRegularExpression idRe(QStringLiteral("^[A-Za-z0-9_-]{1,64}$"));
                if (!idRe.match(id).hasMatch()) continue;
                const qint64 time = item.value(QStringLiteral("time")).toInteger(-1);
                if (time < 0 || time > 253402300799LL) continue;
                m_retryMs = 1000;
                if (m_seen.contains(id)) continue;
                m_lastSeenId = id;
                m_seen.insert(id);
                m_seenOrder.enqueue(id);
                if (m_seenOrder.size() > 2048) m_seen.remove(m_seenOrder.dequeue());
                m_messages.prepend(QVariantMap{{QStringLiteral("id"), id},
                    {QStringLiteral("topic"), item.value(QStringLiteral("topic")).toString()},
                    {QStringLiteral("title"), item.value(QStringLiteral("title")).toString()},
                    {QStringLiteral("body"), item.value(QStringLiteral("message")).toString()},
                    {QStringLiteral("priority"), qBound(1, item.value(QStringLiteral("priority")).toInt(3), 5)}});
                if (m_messages.size() > 50) m_messages.removeLast();
                emit messagesChanged();
                if (m_desktopAlertsEnabled && time > m_sessionStart)
                    notifyDesktop();
            }
        }
    });
    connect(reply, &QNetworkReply::finished, this, [this, reply, epoch]() {
        if (epoch == m_configurationEpoch && reply == m_stream) {
            m_stream.clear();
            m_frame.clear();
            if (m_active) {
                setStatus(QStringLiteral("Disconnected · reconnecting"));
                m_retry.start(m_retryMs);
                m_retryMs = qMin(30000, m_retryMs * 2);
            }
        }
        reply->deleteLater();
    });
}
void NotifyClient::publish(const QString &target, const QString &title, const QString &body, int priority) {
    if (!m_active || publishing() || !ready()) return;
    if (!topics(m_topic).contains(target)) { setStatus(QStringLiteral("Choose a subscribed publish topic")); return; }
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
        {QStringLiteral("topic"), target},
        {QStringLiteral("priority"), priority}
    }).toJson(QJsonDocument::Compact);
    const quint64 epoch = m_configurationEpoch;
    auto *reply = m_network.post(request, payload);
    m_publish = reply;
    emit publishingChanged();
    setStatus(QStringLiteral("Publishing…"));
    reply->setReadBufferSize(16384);
    auto count = QSharedPointer<qint64>::create(0);
    connect(reply, &QIODevice::readyRead, this, [reply, count]() {
        *count += reply->readAll().size();
        if (*count > 1048576) reply->abort();
    });
    connect(reply, &QNetworkReply::finished, this, [this, reply, epoch]() {
        if (epoch != m_configurationEpoch || reply != m_publish) {
            reply->deleteLater();
            return;
        }
        m_publish.clear();
        emit publishingChanged();
        const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        const bool ok = reply->error() == QNetworkReply::NoError && status == 200;
        reply->deleteLater();
        if (!ok) {
            setStatus(QStringLiteral("Publish unconfirmed (HTTP %1) · check inbox before retrying").arg(status));
            return;
        }
        setStatus(QStringLiteral("Notification published"));
        emit publishSucceeded();
    });
}


QVariantList NotifyClient::filterMessages(const QString &query, int minimumPriority, const QVariantList &source, const QString &topicFilter) const {
    QVariantList result;
    const auto term = query.trimmed();
    if (minimumPriority < 1 || minimumPriority > 5) return result;
    for (const auto &entry : source) {
        const auto message = entry.toMap();
        if ((topicFilter.isEmpty() || message.value(QStringLiteral("topic")).toString() == topicFilter) &&
            message.value(QStringLiteral("priority")).toInt() >= minimumPriority &&
            (term.isEmpty() || message.value(QStringLiteral("title")).toString().contains(term, Qt::CaseInsensitive) ||
             message.value(QStringLiteral("body")).toString().contains(term, Qt::CaseInsensitive))) result.append(entry);
    }
    return result;
}
