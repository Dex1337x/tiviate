#include "m3uplaylist.h"
#include <QFile>
#include <QRegularExpression>

QVector<Channel> M3uPlaylist::load(const QString &path, QString *error) {
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly | QIODevice::Text)) {
        if (error) *error = file.errorString();
        return {};
    }
    return parse(QString::fromUtf8(file.readAll()), error);
}

QVector<Channel> M3uPlaylist::parse(const QString &text, QString *error) {
    if (error) error->clear();

    QVector<Channel> channels;
    Channel pending;
    bool hasInfo = false;
    const QStringList lines = text.split(QRegularExpression(QStringLiteral("[\\r\\n]+")), Qt::SkipEmptyParts);

    for (const QString &rawLine : lines) {
        const QString line = rawLine.trimmed();
        if (line.isEmpty()) continue;

        if (line.startsWith("#EXTINF", Qt::CaseInsensitive)) {
            pending = Channel{};

            // The display name begins at the first comma outside a quoted attribute.
            // Using lastIndexOf(',') corrupts perfectly valid names containing commas.
            int separator = -1;
            bool inQuotes = false;
            for (int i = 0; i < line.size(); ++i) {
                if (line.at(i) == QLatin1Char('"')) inQuotes = !inQuotes;
                else if (line.at(i) == QLatin1Char(',') && !inQuotes) {
                    separator = i;
                    break;
                }
            }
            pending.name = separator >= 0
                ? line.mid(separator + 1).trimmed()
                : QStringLiteral("Unnamed channel");

            auto attr = [&line](const QString &key) {
                const QRegularExpression re(
                    QStringLiteral("(?:^|\\s)") + QRegularExpression::escape(key) +
                    QStringLiteral("=\\"([^\\"]*)\\""),
                    QRegularExpression::CaseInsensitiveOption);
                const auto match = re.match(line);
                return match.hasMatch() ? match.captured(1) : QString{};
            };
            pending.group = attr(QStringLiteral("group-title"));
            pending.logo = attr(QStringLiteral("tvg-logo"));
            pending.epgId = attr(QStringLiteral("tvg-id"));
            hasInfo = true;
        } else if (line.startsWith("#EXTGRP:", Qt::CaseInsensitive) && hasInfo) {
            // EXTGRP is used by some IPTV exporters instead of group-title.
            const QString group = line.mid(line.indexOf(':') + 1).trimmed();
            if (!group.isEmpty()) pending.group = group;
        } else if (!line.startsWith('#') && hasInfo) {
            pending.url = line;
            if (!pending.name.isEmpty() && !pending.url.isEmpty()) channels.push_back(pending);
            pending = Channel{};
            hasInfo = false;
        }
    }

    return channels;
}
