#include "m3uplaylist.h"
#include <QFile>
#include <QRegularExpression>
#include <QTextStream>

QVector<Channel> M3uPlaylist::load(const QString &path, QString *error) {
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly | QIODevice::Text)) {
        if (error) *error = file.errorString();
        return {};
    }
    const QString text = QString::fromUtf8(file.readAll());
    return parse(text, error);
}

QVector<Channel> M3uPlaylist::parse(const QString &text, QString *error) {
    Q_UNUSED(error);
    QVector<Channel> channels;
    Channel pending;
    bool hasInfo = false;
    const QStringList lines = text.split(QRegularExpression(QStringLiteral("[\\r\\n]+")), Qt::SkipEmptyParts);
    for (const QString &rawLine : lines) {
        const QString line = rawLine.trimmed();
        if (line.isEmpty()) continue;
        if (line.startsWith("#EXTINF", Qt::CaseInsensitive)) {
            pending = Channel{};
            const int comma = line.lastIndexOf(',');
            pending.name = comma >= 0 ? line.mid(comma + 1).trimmed() : QStringLiteral("Unnamed channel");
            auto attr = [&line](const QString &key) {
                const QRegularExpression re(key + QStringLiteral("=\"([^\"]*)\""),
                                            QRegularExpression::CaseInsensitiveOption);
                const auto match = re.match(line);
                return match.hasMatch() ? match.captured(1) : QString{};
            };
            pending.group = attr(QStringLiteral("group-title"));
            pending.logo = attr(QStringLiteral("tvg-logo"));
            pending.epgId = attr(QStringLiteral("tvg-id"));
            hasInfo = true;
        } else if (!line.startsWith('#') && hasInfo) {
            pending.url = line;
            if (!pending.name.isEmpty() && !pending.url.isEmpty()) channels.push_back(pending);
            hasInfo = false;
        }
    }
    return channels;
}
