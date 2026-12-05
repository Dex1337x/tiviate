#pragma once
#include "m3uplaylist.h"
#include <QMainWindow>
#include <QMediaPlayer>
#include <QAudioOutput>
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
    void playSelected(int row);
    void filterGroup(int row);
    QVector<Channel> channels_;
    QString playlistName_;
    QListWidget *groups_{};
    QLabel *status_{};
    QLabel *clock_{};
    QLabel *nowTitle_{};
    QTableWidget *guide_{};
    QVideoWidget *video_{};
    QMediaPlayer *player_{};
    QAudioOutput *audio_{};
};
