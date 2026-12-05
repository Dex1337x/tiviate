#include "m3uplaylist.h"

#include <QCoreApplication>
#include <cassert>

int main(int argc, char **argv) {
    QCoreApplication app(argc, argv);

    QString error;
    const auto channels = M3uPlaylist::parse(
        "#EXTM3U\n"
        "#EXTINF:-1 tvg-id=\"news.uk\" group-title=\"News, UK\" tvg-logo=\"logo.png\","
        "World, News HD\n"
        "https://example.test/live/news.m3u8\n"
        "#EXTINF:-1,Second channel\n"
        "#EXTGRP:Documentaries\n"
        "https://example.test/live/docs.m3u8\n",
        &error);

    assert(error.isEmpty());
    assert(channels.size() == 2);
    assert(channels.at(0).name == QStringLiteral("World, News HD"));
    assert(channels.at(0).group == QStringLiteral("News, UK"));
    assert(channels.at(0).epgId == QStringLiteral("news.uk"));
    assert(channels.at(0).logo == QStringLiteral("logo.png"));
    assert(channels.at(0).url == QStringLiteral("https://example.test/live/news.m3u8"));
    assert(channels.at(1).name == QStringLiteral("Second channel"));
    assert(channels.at(1).group == QStringLiteral("Documentaries"));

    const auto empty = M3uPlaylist::parse(
        "#EXTM3U\nhttps://example.test/orphan.ts\n", &error);
    assert(error.isEmpty());
    assert(empty.isEmpty());

    return 0;
}
