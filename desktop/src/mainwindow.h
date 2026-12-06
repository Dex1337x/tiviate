#pragma once
#include "m3uplaylist.h"
#include <QMainWindow>
#include <QMediaPlayer>
#include <QAudioOutput>
#include <QStringList>
class QListWidget;
class QLabel;
class QTableWidget;
class QVideoWidget;
class QNetworkAccessManager;
class QPushButton;
class MainWindow : public QMainWindow {
    Q_OBJECT
public:
    explicit MainWindow(QWidget *parent = nullptr);
private:
    void importPlaylist();
    void importPlaylistUrl();
    void importXtreamPlaylist();
    void applyPlaylist(QVector<Channel> loaded, const QString &name);
    void playSelected(int row);
    void filterGroup(int row);
    void applyFilters();
    void toggleFavorite();
    void updateFavoriteButton();
    QVector<Channel> channels_;
    QString playlistName_;
    QString searchQuery_;
    QStringList favoriteUrls_;
    QStringList recentUrls_;
    QListWidget *groups_{};
    QLabel *status_{};
    QLabel *clock_{};
    QLabel *playlistLabel_{};
    QLabel *nowTitle_{};
    QTableWidget *guide_{};
    QVideoWidget *video_{};
    QMediaPlayer *player_{};
    QAudioOutput *audio_{};
    QNetworkAccessManager *network_{};
    QPushButton *favoriteButton_{};
};
