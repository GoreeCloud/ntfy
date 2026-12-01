#include "NotifyClient.h"
#include "TopicLimits.h"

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
#include <algorithm>

namespace {
bool tagValid(const QString &value) {
    static const QRegularExpression re(QStringLiteral("^[A-Za-z0-9_-]{1,32}\\z"));
    return re.match(value).hasMatch();
}
QStringList receiveTags(const QJsonArray &array) {
    QStringList result;
    for (int i = 0; i < qMin(array.size(), qsizetype(32)) && result.size() < 8; ++i) {
        const auto tag = array.at(i).toString();
        if (tagValid(tag) && !result.contains(tag)) result.append(tag);
    }
    return result;
}
QStringList parseTags(const QString &value) {
    QStringList result;
    if (value.trimmed().isEmpty()) return result;
    for (const auto &tag : value.split(',')) result.append(tag.trimmed());
    return result;
}
}

NotifyClient::NotifyClient(QObject *parent) : QObject(parent) {
    m_accountTimer.setInterval(30000);
    connect(&m_accountTimer, &QTimer::timeout, this, &NotifyClient::syncTopics);
}

void NotifyClient::stop() {
    m_active = false;
    ++m_configurationEpoch;
    m_accountTimer.stop();
    if (m_accountReply) {
        auto reply = m_accountReply;
        m_accountReply.clear();
        reply->abort();
    }
    m_accountKnown = false;
    m_accountNames.clear();
    m_accountBases.clear();
    m_accountStatus = QStringLiteral("Account topics not synchronized");
    emit accountTopicsChanged();
    if (m_publish) {
        auto pending = m_publish;
        m_publish.clear();
        emit publishingChanged();
        pending->abort();
    }
    const auto streams = m_streams;
    m_streams.clear();
    emit liveTopicsChanged();
    for (const auto &state : streams) {
        if (state->reply) {
            auto reply = state->reply;
            state->reply.clear();
            reply->abort();
        }
        if (state->manager) state->manager->deleteLater();
    }
    m_seen.clear();
    m_seenOrder.clear();
    m_sessionStart = 0;
    m_lastAlert.invalidate();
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
    m_muted.clear();
    emit alertPolicyChanged();
    resetConnectionState();
    emit settingsChanged();
}
void NotifyClient::setDesktopAlertsEnabled(bool enabled) {
    if (m_desktopAlertsEnabled == enabled) return;
    m_desktopAlertsEnabled = enabled;
    emit desktopAlertsEnabledChanged();
}
void NotifyClient::setAlertMinimum(int value) {
    if (value < 1 || value > 5 || m_alertMinimum == value) return;
    m_alertMinimum = value;
    emit alertPolicyChanged();
}
void NotifyClient::setMuted(const QString &name, bool muted) {
    if (!(m_accountKnown ? m_accountNames : topics(m_topic)).contains(name) || m_muted.contains(name) == muted) return;
    if (muted) m_muted.insert(name); else m_muted.remove(name);
    emit alertPolicyChanged();
}
bool NotifyClient::allowsAlert(const QString &topic, int priority, qint64 time, qint64 start) const {
    return m_desktopAlertsEnabled && (m_accountKnown ? m_accountNames : topics(m_topic)).contains(topic) && !m_muted.contains(topic)
        && priority >= m_alertMinimum && priority <= 5 && time > start;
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
        QStringLiteral("NTFY"),
        QVariant::fromValue(uint(0)),
        QStringLiteral("dialog-information"),
        QStringLiteral("NTFY"),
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
    if (value.size() > TopicLimits::maxListCharacters) return {};
    QStringList names = value.split(',');
    static const QRegularExpression re(QStringLiteral("^[A-Za-z0-9_-]{1,64}$"));
    QSet<QString> seen;
    if (names.size() > TopicLimits::maxTopics) return {};
    for (auto &name : names) {
        name = name.trimmed();
        if (!re.match(name).hasMatch() || seen.contains(name)) return {};
        seen.insert(name);
    }
    return names;
}

bool NotifyClient::validConnection(const QString &server, const QString &token, const QString &topicList) const {
    const QUrl url(server, QUrl::StrictMode);
    return server.size() <= 2048 && !server.contains(QRegularExpression(QStringLiteral("[\\s\\x00-\\x1f\\x7f\\\\]"))) &&
        url.isValid() && url.scheme() == QStringLiteral("https") && !url.host().isEmpty() &&
        !url.authority().contains('@') && !url.authority().endsWith(':') &&
        (url.port(-1) == -1 || (url.port(-1) > 0 && url.port(-1) <= 65535)) &&
        (url.path().isEmpty() || url.path() == QStringLiteral("/")) &&
        !url.hasQuery() && !url.hasFragment() && !topics(topicList).isEmpty() &&
        !NotifyCredential::authorization(token).isEmpty();
}

bool NotifyClient::ready() {
    if (!validConnection(m_serverUrl, m_apiToken, m_topic)) {
        setStatus(QStringLiteral("Use an HTTPS origin, valid topics and a valid credentials"));
        return false;
    }
    return true;
}

QNetworkRequest NotifyClient::makeRequest(const QString &suffix) const {
    QUrl url(m_serverUrl);
    url.setPath(suffix);
    QNetworkRequest request(url);
    request.setRawHeader("Authorization", NotifyCredential::authorization(m_apiToken));
    request.setAttribute(QNetworkRequest::AuthenticationReuseAttribute, QNetworkRequest::Manual);
    request.setRawHeader("Accept", "application/json");
    request.setTransferTimeout(12000);
    // Do not forward credentials to any redirect target, even with a
    // same-origin redirect that could be misconfigured upstream.
    request.setAttribute(QNetworkRequest::RedirectPolicyAttribute,
                         QNetworkRequest::ManualRedirectPolicy);
    return request;
}

QStringList NotifyClient::liveTopics() const {
    QStringList result;
    for (const auto &name : (m_accountKnown ? m_accountNames : topics(m_topic))) if (m_streams.contains(name) && m_streams.value(name)->online) result.append(name);
    return result;
}

void NotifyClient::updateStreamStatus() {
    int online = 0;
    int blocked = 0;
    bool truncated = false;
    QSet<int> codes;
    for (const auto &state : m_streams) {
        if (state->online) ++online;
        if (state->blocked) { ++blocked; codes.insert(state->rejectionCode); }
        truncated = truncated || state->truncated;
    }
    QString detail;
    if (codes.contains(401)) detail += QStringLiteral(" · Authentication rejected (401)");
    if (codes.contains(403)) detail += QStringLiteral(" · Access denied (403): credentials or topic permission");
    if (codes.size() > (codes.contains(401) ? 1 : 0) + (codes.contains(403) ? 1 : 0)) detail += QStringLiteral(" · Subscription rejected");
    setStatus((!online && blocked && blocked == m_streams.size() ? QStringLiteral("Sign-in failed") :
        QStringLiteral("%1/%2 topics live").arg(online).arg(m_streams.size())) + detail +
        (online + blocked < m_streams.size() ? QStringLiteral(" · connecting/retrying") : QString()) +
        (truncated ? QStringLiteral(" · older history truncated") : QString()));
    emit liveTopicsChanged();
}

void NotifyClient::refresh() {
    if (!ready()) return;
    m_active = true;
    if (!m_sessionStart) m_sessionStart = QDateTime::currentSecsSinceEpoch();
    m_accountTimer.start();
    syncTopics();
}

void NotifyClient::syncTopics() {
    if (!m_active || !ready() || m_accountReply) return;
    accountRequest(QStringLiteral("GET"));
}

void NotifyClient::addAccountTopic(const QString &name) {
    if (!m_active || !m_accountKnown || m_accountReply || topics(name) != QStringList{name} || m_accountNames.contains(name)) return;
    accountRequest(QStringLiteral("POST"), name);
}

void NotifyClient::removeAccountTopic(const QString &name) {
    if (!m_active || !m_accountKnown || m_accountReply || !m_accountBases.contains(name)) return;
    accountRequest(QStringLiteral("DELETE"), name);
}

void NotifyClient::accountRequest(const QString &method, const QString &name) {
    const auto epoch = m_configurationEpoch;
    auto request = makeRequest(method == "GET" ? QStringLiteral("/v1/account") : QStringLiteral("/v1/account/subscription"));
    QNetworkReply *reply = nullptr;
    if (method == "POST") {
        request.setHeader(QNetworkRequest::ContentTypeHeader, QStringLiteral("application/json"));
        const QUrl base(m_serverUrl);
        QUrl origin = base; origin.setPath(QString());
        reply = m_network.post(request, QJsonDocument(QJsonObject{{"base_url", origin.toString()}, {"topic", name}}).toJson(QJsonDocument::Compact));
    } else if (method == "DELETE") {
        request.setRawHeader("X-BaseURL", m_accountBases.value(name).toUtf8());
        request.setRawHeader("X-Topic", name.toUtf8());
        reply = m_network.deleteResource(request);
    } else reply = m_network.get(request);
    m_accountReply = reply;
    m_accountStatus = QStringLiteral("Synchronizing account topics…");
    emit accountTopicsChanged();
    auto data = QSharedPointer<QByteArray>::create();
    reply->setReadBufferSize(16384);
    connect(reply, &QIODevice::readyRead, this, [reply, data]() {
        data->append(reply->readAll());
        if (data->size() > 2 * 1024 * 1024) reply->abort();
    });
    connect(reply, &QNetworkReply::finished, this, [this, reply, data, epoch, method]() {
        if (epoch != m_configurationEpoch || m_accountReply != reply) { reply->deleteLater(); return; }
        m_accountReply.clear();
        data->append(reply->readAll());
        const auto code = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        const bool ok = reply->error() == QNetworkReply::NoError && code == 200 && data->size() <= 2 * 1024 * 1024;
        reply->deleteLater();
        if (method != "GET") {
            m_accountStatus = (ok || (method == "POST" && code == 409)) ? QStringLiteral("Refreshing account topics") : QStringLiteral("Change unconfirmed · refreshing account");
            emit accountTopicsChanged();
            syncTopics();
            return;
        }
        if (ok) {
            QJsonParseError error;
            const auto document = QJsonDocument::fromJson(*data, &error);
            const auto object = document.object();
            const auto username = object.value("username").toString();
            const auto subscriptions = object.value("subscriptions");
            if (error.error == QJsonParseError::NoError && document.isObject() && !username.isEmpty() && username != "*" &&
                (subscriptions.isUndefined() || subscriptions.isNull() || subscriptions.isArray()) && subscriptions.toArray().size() <= 512) {
                QStringList names;
                QHash<QString, QString> bases;
                int other = 0;
                bool valid = true;
                const QUrl expected(m_serverUrl);
                for (const auto &value : subscriptions.toArray()) {
                    const auto item = value.toObject();
                    if (!item.value("base_url").isString() || !item.value("topic").isString()) { valid = false; break; }
                    const auto raw = item.value("base_url").toString();
                    const auto name = item.value("topic").toString();
                    const QUrl base(raw, QUrl::StrictMode);
                    if (raw.size() > 2048 || name.size() > 256) { valid = false; break; }
                    if (validConnection(raw, m_apiToken, name) && topics(name) == QStringList{name} &&
                        base.host().compare(expected.host(), Qt::CaseInsensitive) == 0 && base.port(443) == expected.port(443)) {
                        if (!names.contains(name)) { names.append(name); bases.insert(name, raw); }
                    } else ++other;
                }
                if (valid) {
                    names.sort();
                    m_accountKnown = true;
                                    m_accountNames = names;
                    m_accountBases = bases;
                    m_accountStatus = QStringLiteral("Synced %1 account topics").arg(names.size());
                    if (names.size() > TopicLimits::maxTopics) m_accountStatus += QStringLiteral(" · first %1 live").arg(TopicLimits::maxTopics);
                    if (other) m_accountStatus += QStringLiteral(" · other-server or unsupported topics retained");
                    emit accountTopicsChanged();
                    applyTopics(names.mid(0, TopicLimits::maxTopics));
                    return;
                }
            }
        }
        if (!m_accountKnown && (code == 404 || code == 405)) {
            m_accountStatus = QStringLiteral("Account sync unavailable · manual topics");
            applyTopics(topics(m_topic));
        } else {
            m_accountStatus = code ? QStringLiteral("Account sync unconfirmed (HTTP %1) · retrying").arg(code) : QStringLiteral("Account sync unavailable · retrying");
        }
        emit accountTopicsChanged();
    });
}

void NotifyClient::applyTopics(const QStringList &names) {
    const auto existing = m_streams.keys();
    for (const auto &name : existing) {
        if (names.contains(name)) continue;
        const auto state = m_streams.take(name);
        if (state->reply) {
            auto reply = state->reply;
            state->reply.clear();
            reply->abort();
        }
        if (state->manager) state->manager->deleteLater();
    }
    const auto oldSize = m_messages.size();
    m_messages.erase(std::remove_if(m_messages.begin(), m_messages.end(), [&names](const QVariant &v) {
        return !names.contains(v.toMap().value("topic").toString());
    }), m_messages.end());
    if (m_messages.size() != oldSize) emit messagesChanged();
    for (const auto &name : names) {
        if (!m_streams.contains(name)) m_streams.insert(name, QSharedPointer<StreamState>::create());
        const auto state = m_streams.value(name);
        if (!state->reply && !state->waiting && !state->blocked) startTopic(name, state);
    }
    updateStreamStatus();
}

void NotifyClient::startTopic(const QString &name, const QSharedPointer<StreamState> &state) {
    if (!m_active || state->reply || state->blocked || m_streams.value(name) != state) return;
    auto request = makeRequest(QStringLiteral("/") + name + QStringLiteral("/json"));
    QUrl url = request.url();
    url.setQuery(QStringLiteral("since=") + (state->cursor.isEmpty() ? QStringLiteral("10m") : state->cursor));
    request.setUrl(url);
    request.setTransferTimeout(90000);
    const quint64 epoch = m_configurationEpoch;
    // A dedicated manager per stream avoids exhausting the shared per-host
    // HTTP/1 connection pool and starving the independent publish request.
    if (!state->manager) state->manager = new QNetworkAccessManager(this);
    auto *reply = state->manager->get(request);
    state->reply = reply;
    reply->setReadBufferSize(16384);
    state->frame.clear();
    connect(reply, &QIODevice::readyRead, this, [this, reply, epoch, name, state]() {
        if (epoch != m_configurationEpoch || reply != state->reply) return;
        if (reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt() != 200) {
            reply->readAll(); return;
        }
        while (reply->bytesAvailable()) {
            const auto chunk = reply->read(16384);
            if (chunk.isEmpty()) break;
            for (char byte : chunk) {
                if (byte != '\n') {
                    if (state->frame.size() >= 65536) { reply->abort(); return; }
                    state->frame.append(byte);
                    continue;
                }
                const auto line = state->frame.trimmed();
                state->frame.clear();
                if (line.isEmpty()) continue;
                QJsonParseError error;
                const auto document = QJsonDocument::fromJson(line, &error);
                if (error.error != QJsonParseError::NoError || !document.isObject()) { reply->abort(); return; }
                const auto item = document.object();
                const auto event = item.value(QStringLiteral("event")).toString();
                if (event == QStringLiteral("open")) {
                    if (item.value(QStringLiteral("topic")).toString() != name) continue;
                    state->online = true;
                    state->truncated = state->truncated || reply->rawHeader("X-Messages-Truncated") == "1";
                    updateStreamStatus();
                    continue;
                }
                if (!state->online || event != QStringLiteral("message") || item.value(QStringLiteral("topic")).toString() != name) continue;
                const auto id = item.value(QStringLiteral("id")).toString();
                static const QRegularExpression idRe(QStringLiteral("^[A-Za-z0-9_-]{1,64}$"));
                if (!idRe.match(id).hasMatch()) continue;
                const qint64 time = item.value(QStringLiteral("time")).toInteger(-1);
                if (time < 0 || time > 253402300799LL) continue;
                state->retryMs = 1000;
                const auto key = name + ":" + id;
                if (m_seen.contains(key)) continue;
                state->cursor = id;
                m_seen.insert(key);
                m_seenOrder.enqueue(key);
                if (m_seenOrder.size() > 2048) m_seen.remove(m_seenOrder.dequeue());
                m_messages.prepend(QVariantMap{{QStringLiteral("id"), id},
                    {QStringLiteral("topic"), name},
                    {QStringLiteral("time"), time},
                    {QStringLiteral("title"), item.value(QStringLiteral("title")).toString()},
                    {QStringLiteral("body"), item.value(QStringLiteral("message")).toString()},
                    {QStringLiteral("priority"), qBound(1, item.value(QStringLiteral("priority")).toInt(3), 5)},
                    {QStringLiteral("tags"), receiveTags(item.value("tags").toArray())},
                    {QStringLiteral("read"), false}, {QStringLiteral("starred"), false}});
                std::stable_sort(m_messages.begin(), m_messages.end(), [](const QVariant &a, const QVariant &b) {
                    return a.toMap().value(QStringLiteral("time")).toLongLong() >
                        b.toMap().value(QStringLiteral("time")).toLongLong();
                });
                if (m_messages.size() > 50) m_messages.removeLast();
                emit messagesChanged();
                if (allowsAlert(name, qBound(1, item.value(QStringLiteral("priority")).toInt(3), 5), time, m_sessionStart)
                    && (!m_lastAlert.isValid() || m_lastAlert.elapsed() >= 3000)) {
                    m_lastAlert.start();
                    notifyDesktop();
                }
            }
        }
    });
    connect(reply, &QNetworkReply::finished, this, [this, reply, epoch, name, state]() {
        if (epoch == m_configurationEpoch && reply == state->reply) {
            state->reply.clear();
            state->frame.clear();
            state->online = false;
            const auto code = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
            state->rejectionCode = code;
            state->blocked = (code >= 300 && code <= 399) || code == 400 || code == 401 || code == 403 || code == 404;
            if (m_active) {
                updateStreamStatus();
                if (state->blocked) { reply->deleteLater(); return; }
                state->waiting = true;
                QTimer::singleShot(state->retryMs, this, [this, epoch, name, state]() {
                    if (epoch != m_configurationEpoch || m_streams.value(name) != state) return;
                    state->waiting = false;
                    startTopic(name, state);
                });
                state->retryMs = qMin(30000, state->retryMs * 2);
            }
        }
        reply->deleteLater();
    });
}
bool NotifyClient::validTags(const QString &value) const {
    if (value.size() > 263) return false;
    const auto tags = parseTags(value);
    QSet<QString> unique;
    if (tags.size() > 8) return false;
    for (const auto &tag : tags) {
        if (!tagValid(tag) || unique.contains(tag)) return false;
        unique.insert(tag);
    }
    return true;
}
void NotifyClient::publish(const QString &target, const QString &title, const QString &body, int priority, const QString &tags) {
    if (!m_active || publishing() || !ready()) return;
    if (!liveTopics().contains(target)) { setStatus(QStringLiteral("Choose a live publish topic")); return; }
    if (body.trimmed().isEmpty() || body.size() > 4096 || title.size() > 160 ||
        priority < 1 || priority > 5 || !validTags(tags)) {
        setStatus(QStringLiteral("Message fields are outside allowed limits"));
        return;
    }
    QNetworkRequest request = makeRequest(QStringLiteral("/"));
    request.setHeader(QNetworkRequest::ContentTypeHeader, QStringLiteral("application/json"));
    QJsonObject fields{
        {QStringLiteral("title"), title},
        {QStringLiteral("message"), body},
        {QStringLiteral("topic"), target},
        {QStringLiteral("priority"), priority}
    };
    if (!tags.trimmed().isEmpty()) fields.insert("tags", QJsonArray::fromStringList(parseTags(tags)));
    const auto payload = QJsonDocument(fields).toJson(QJsonDocument::Compact);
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


QVariantList NotifyClient::filterMessages(const QString &query, int minimumPriority, const QVariantList &source, const QString &topicFilter, const QString &mode) const {
    QVariantList result;
    const auto term = query.trimmed();
    if (minimumPriority < 1 || minimumPriority > 5) return result;
    for (const auto &entry : source) {
        const auto message = entry.toMap();
        if (mode == "Unread" && message.value("read").toBool()) continue;
        if (mode == "Starred" && !message.value("starred").toBool()) continue;
        if ((topicFilter.isEmpty() || message.value(QStringLiteral("topic")).toString() == topicFilter) &&
            message.value(QStringLiteral("priority")).toInt() >= minimumPriority &&
            (term.isEmpty() || message.value(QStringLiteral("title")).toString().contains(term, Qt::CaseInsensitive) ||
             message.value(QStringLiteral("body")).toString().contains(term, Qt::CaseInsensitive) ||
             message.value("tags").toStringList().join(",").contains(term, Qt::CaseInsensitive))) result.append(entry);
    }
    return result;
}

int NotifyClient::unreadCount() const {
    return std::count_if(m_messages.cbegin(), m_messages.cend(), [](const QVariant &entry) {
        return !entry.toMap().value("read").toBool();
    });
}
void NotifyClient::toggleMark(const QString &topic, const QString &id, bool star) {
    for (auto &entry : m_messages) {
        auto record = entry.toMap();
        if (record.value("topic").toString() != topic || record.value("id").toString() != id) continue;
        const QString field = star ? "starred" : "read";
        record[field] = !record.value(field).toBool();
        entry = record;
        emit messagesChanged();
        return;
    }
}
void NotifyClient::markAllRead() {
    for (auto &entry : m_messages) {
        auto record = entry.toMap();
        record["read"] = true;
        entry = record;
    }
    emit messagesChanged();
}
