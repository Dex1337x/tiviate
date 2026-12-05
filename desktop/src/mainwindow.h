#pragma once
#include "m3uplaylist.h"
#include <QMainWindow>
#include <QMediaPlayer>
#include <QAudioOutput>
#include <QNetworkAccessManager>

class QListWidget;
class QLabel;
class QTableWidget;
class QVideoWidget;

class MainWindow : public QMainWindow {
    Q_OBJECT
public:
    explicit MainWindow(QWidget *parent = nullptr);
private:
    void importPlaylist();
    void loadPlaylist(const QVector<Channel> &channels, const QString &name);
    void playSelected(int row);
    void filterGroup(int row);
    QVector<Channel> channels_;
    QString playlistName_;
    QListWidget *groups_{};
    QLabel *status_{};
    QLabel *clock_{};
    QLabel *nowTitle_{};
    QLabel *playlistLabel_{};
    QTableWidget *guide_{};
    QVideoWidget *video_{};
    QMediaPlayer *player_{};
    QAudioOutput *audio_{};
    QNetworkAccessManager *network_{};
};
