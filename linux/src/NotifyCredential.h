#pragma once
#include <QByteArray>
#include <QString>
#include <QStringList>
#include <QRegularExpression>

// Keep the old encrypted profile format compatible. A Basic envelope contains
// a space and therefore cannot collide with a previously valid bearer token.
namespace NotifyCredential {
inline QString basic(const QString &user, const QString &password) {
    if (user.isEmpty() || user.size() > 128 || user.contains(QRegularExpression(QStringLiteral("[^!-~]")))
        || user.contains(':') || password.isEmpty() || password.toUtf8().size() > 256)
        return {};
    for (const auto ch : password) if (ch.unicode() < 32 || (ch.unicode() >= 127 && ch.unicode() <= 159)) return {};
    return QStringLiteral("Basic ") + QString::fromLatin1((user + ':' + password).toUtf8().toBase64());
}
inline QStringList parts(const QString &value) {
    if (!value.startsWith("Basic ") || value.size() > 522) return {};
    const auto raw = QByteArray::fromBase64(value.mid(6).toLatin1(), QByteArray::AbortOnBase64DecodingErrors);
    const auto text = QString::fromUtf8(raw);
    const auto sep = text.indexOf(':');
    if (sep <= 0) return {};
    const auto user = text.left(sep), password = text.mid(sep + 1);
    if (basic(user, password) != value) return {};
    return {user, password};
}
inline QByteArray authorization(const QString &value) {
    if (value.startsWith("Basic ")) return parts(value).size() == 2 ? value.toLatin1() : QByteArray();
    if (value.isEmpty() || value.size() > 256 || value.contains(QRegularExpression(QStringLiteral("[^!-~]")))) return {};
    return QByteArray("Bearer ") + value.toLatin1();
}
}
