#pragma once
#include "m3uplaylist.h"
#include <QMainWindow>
#include <QMediaPlayer>
#include <QAudioOutput>
#include <QListWidget>
#include <QLabel>
#include <QVideoWidget>
class MainWindow : public QMainWindow {
    Q_OBJECT
public:
    explicit MainWindow(QWidget *parent = nullptr);
private slots:
    void importPlaylist();
    void playSelected();
    void stopPlayback();
private:
    QVector<Channel> channels_;
    QListWidget *list_{};
    QLabel *status_{};
    QVideoWidget *video_{};
    QMediaPlayer *player_{};
    QAudioOutput *audio_{};
};
