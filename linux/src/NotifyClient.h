#pragma once
#include "TopicLimits.h"

#include <QNetworkAccessManager>
#include "NotifyCredential.h"
#include <QNetworkRequest>
#include <QObject>
#include <QString>
#include <QUrl>
#include <QVariantList>
#include <QPointer>
#include <QNetworkReply>
#include <QTimer>
#include <QSet>
#include <QQueue>
#include <QElapsedTimer>
#include <QHash>
#include <QSharedPointer>

class NotifyClient final : public QObject {
    Q_OBJECT
    Q_PROPERTY(QString serverUrl READ serverUrl WRITE setServerUrl NOTIFY settingsChanged)
    Q_PROPERTY(QString apiToken READ apiToken WRITE setApiToken NOTIFY settingsChanged)
    Q_PROPERTY(QString topic READ topic WRITE setTopic NOTIFY settingsChanged)
    Q_PROPERTY(QVariantList messages READ messages NOTIFY messagesChanged)
    Q_PROPERTY(int unreadCount READ unreadCount NOTIFY messagesChanged)
    Q_PROPERTY(int topicLimit READ topicLimit CONSTANT)
    Q_PROPERTY(QStringList accountTopics READ accountTopics NOTIFY accountTopicsChanged)
    Q_PROPERTY(bool accountSynced READ accountSynced NOTIFY accountTopicsChanged)
    Q_PROPERTY(QString accountStatus READ accountStatus NOTIFY accountTopicsChanged)
    Q_PROPERTY(QStringList liveTopics READ liveTopics NOTIFY liveTopicsChanged)
    Q_PROPERTY(QString status READ status NOTIFY statusChanged)
    Q_PROPERTY(bool publishing READ publishing NOTIFY publishingChanged)
    Q_PROPERTY(QStringList mutedTopics READ mutedTopics NOTIFY alertPolicyChanged)
    Q_PROPERTY(int alertMinimum READ alertMinimum WRITE setAlertMinimum NOTIFY alertPolicyChanged)
    Q_PROPERTY(bool desktopAlertsEnabled READ desktopAlertsEnabled WRITE setDesktopAlertsEnabled NOTIFY desktopAlertsEnabledChanged)

public:
    explicit NotifyClient(QObject *parent = nullptr);

    QString serverUrl() const { return m_serverUrl; }
    QString apiToken() const { return m_apiToken; }
    QString topic() const { return m_topic; }
    QVariantList messages() const { return m_messages; }
    QStringList liveTopics() const;
    int topicLimit() const { return TopicLimits::maxTopics; }
    QStringList accountTopics() const { return m_accountNames; }
    bool accountSynced() const { return m_accountKnown; }
    QString accountStatus() const { return m_accountStatus; }
    Q_INVOKABLE void syncTopics();
    Q_INVOKABLE void addAccountTopic(const QString &name);
    Q_INVOKABLE void removeAccountTopic(const QString &name);
    int unreadCount() const;
    Q_INVOKABLE void toggleMark(const QString &topic, const QString &id, bool star);
    Q_INVOKABLE void markAllRead();
    QString status() const { return m_status; }
    bool publishing() const { return !m_publish.isNull(); }
    bool desktopAlertsEnabled() const { return m_desktopAlertsEnabled; }
    void setDesktopAlertsEnabled(bool enabled);
    QStringList mutedTopics() const { return m_muted.values(); }
    int alertMinimum() const { return m_alertMinimum; }
    void setAlertMinimum(int value);
    Q_INVOKABLE void setMuted(const QString &name, bool muted);
    Q_INVOKABLE bool allowsAlert(const QString &topic, int priority, qint64 time, qint64 start) const;

    void setServerUrl(const QString &value);
    void setApiToken(const QString &value);
    void setTopic(const QString &value);

    Q_INVOKABLE QVariantList filterMessages(const QString &query, int minimumPriority, const QVariantList &source, const QString &topicFilter = QString(), const QString &mode = QString()) const;
    Q_INVOKABLE QStringList topics(const QString &value) const;
    Q_INVOKABLE QString basicCredential(const QString &user, const QString &password) const { return NotifyCredential::basic(user, password); }
    Q_INVOKABLE QStringList basicParts(const QString &value) const { return NotifyCredential::parts(value); }
    Q_INVOKABLE bool validConnection(const QString &server, const QString &token, const QString &topicList) const;
    Q_INVOKABLE void refresh();
    Q_INVOKABLE void stop();
    Q_INVOKABLE bool validTags(const QString &value) const;
    Q_INVOKABLE void publish(const QString &target, const QString &title, const QString &body, int priority, const QString &tags = QString());

signals:
    void accountTopicsChanged();
    void liveTopicsChanged();
    void publishingChanged();
    void publishSucceeded();
    void settingsChanged();
    void messagesChanged();
    void statusChanged();
    void desktopAlertsEnabledChanged();
    void alertPolicyChanged();

private:
    struct StreamState {
        QPointer<QNetworkAccessManager> manager;
        QPointer<QNetworkReply> reply;
        QByteArray frame;
        QString cursor;
        int retryMs = 1000;
        bool waiting = false;
        bool online = false;
        bool truncated = false;
        bool blocked = false;
        int rejectionCode = 0;
    };
    void applyTopics(const QStringList &names);
    void accountRequest(const QString &method, const QString &name = QString());
    void startTopic(const QString &topic, const QSharedPointer<StreamState> &state);
    void updateStreamStatus();
    bool ready();
    void setStatus(const QString &value);
    void notifyDesktop() const;
    void resetConnectionState();
    QNetworkRequest makeRequest(const QString &suffix) const;

    QString m_serverUrl = QStringLiteral("https://ntfy.goreecloud.com");
    QString m_apiToken;
    QString m_topic = QStringLiteral("general");
    QString m_status = QStringLiteral("Sign in to your notification server");
    QVariantList m_messages;
    QNetworkAccessManager m_network;
    QTimer m_accountTimer;
    QPointer<QNetworkReply> m_accountReply;
    bool m_accountKnown = false;
    QStringList m_accountNames;
    QHash<QString, QString> m_accountBases;
    QString m_accountStatus = QStringLiteral("Account topics not synchronized");
    QHash<QString, QSharedPointer<StreamState>> m_streams;
    QPointer<QNetworkReply> m_publish;
    QSet<QString> m_seen;
    QQueue<QString> m_seenOrder;
    qint64 m_sessionStart = 0;
    bool m_active = false;
    bool m_desktopAlertsEnabled = false;
    QSet<QString> m_muted;
    int m_alertMinimum = 1;
    QElapsedTimer m_lastAlert;
    quint64 m_configurationEpoch = 0;
};
