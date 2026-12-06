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
class QPushButton;
class MainWindow : public QMainWindow {
    Q_OBJECT
public:
    explicit MainWindow(QWidget *parent = nullptr);
private:
    void importPlaylist();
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
    QLabel *nowTitle_{};
    QTableWidget *guide_{};
    QVideoWidget *video_{};
    QMediaPlayer *player_{};
    QAudioOutput *audio_{};
    QPushButton *favoriteButton_{};
};
