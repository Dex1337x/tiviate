#include "m3uplaylist.h"
#include <QFile>
#include <QRegularExpression>
#include <QTextStream>
QVector<Channel> M3uPlaylist::load(const QString &path, QString *error) {
    QVector<Channel> channels;
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly | QIODevice::Text)) {
        if (error) *error = file.errorString();
        return channels;
    }
    QTextStream in(&file);
    Channel pending;
    bool hasInfo = false;
    while (!in.atEnd()) {
        const QString line = in.readLine().trimmed();
        if (line.isEmpty()) continue;
        if (line.startsWith("#EXTINF", Qt::CaseInsensitive)) {
            pending = Channel{};
            const int comma = line.lastIndexOf(',');
            pending.name = comma >= 0 ? line.mid(comma + 1).trimmed() : QStringLiteral("Unnamed channel");
            auto attr = [&line](const QString &key) {
                QRegularExpression re(key + "=\"([^\"]*)\"", QRegularExpression::CaseInsensitiveOption);
                auto m = re.match(line);
                return m.hasMatch() ? m.captured(1) : QString{};
            };
            pending.group = attr("group-title");
            pending.logo = attr("tvg-logo");
            hasInfo = true;
        } else if (!line.startsWith('#') && hasInfo) {
            pending.url = line;
            if (!pending.name.isEmpty() && !pending.url.isEmpty()) channels.push_back(pending);
            hasInfo = false;
        }
    }
    return channels;
}
