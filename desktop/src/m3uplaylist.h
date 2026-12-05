#pragma once
#include <QString>
#include <QVector>

struct Channel {
    QString name;
    QString url;
    QString group;
    QString logo;
    QString epgId;
    bool isStalker{false};
    QString stalkerCommand;
};

class M3uPlaylist {
public:
    static QVector<Channel> load(const QString &path, QString *error = nullptr);
    static QVector<Channel> parse(const QString &text, QString *error = nullptr);
};
