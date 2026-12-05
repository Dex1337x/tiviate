#include "mainwindow.h"
#include <QFileDialog>
#include <QHBoxLayout>
#include <QVBoxLayout>
#include <QPushButton>
#include <QMessageBox>
#include <QFileInfo>
#include <QUrl>
#include <QWidget>
MainWindow::MainWindow(QWidget *parent) : QMainWindow(parent) {
    setWindowTitle("Tiviate Desktop — Preview");
    resize(1180, 720);
    auto *root = new QWidget(this);
    auto *layout = new QHBoxLayout(root);
    auto *sidebar = new QVBoxLayout;
    list_ = new QListWidget(root);
    list_->setMinimumWidth(300);
    auto *import = new QPushButton("Import M3U / M3U8", root);
    auto *play = new QPushButton("Play selected", root);
    auto *stop = new QPushButton("Stop", root);
    status_ = new QLabel("Import an IPTV playlist to get started.", root);
    status_->setWordWrap(true);
    sidebar->addWidget(import);
    sidebar->addWidget(list_, 1);
    sidebar->addWidget(play);
    sidebar->addWidget(stop);
    sidebar->addWidget(status_);
    video_ = new QVideoWidget(root);
    video_->setMinimumSize(640, 360);
    player_ = new QMediaPlayer(this);
    audio_ = new QAudioOutput(this);
    player_->setAudioOutput(audio_);
    player_->setVideoOutput(video_);
    layout->addLayout(sidebar, 1);
    layout->addWidget(video_, 3);
    setCentralWidget(root);
    connect(import, &QPushButton::clicked, this, &MainWindow::importPlaylist);
    connect(play, &QPushButton::clicked, this, &MainWindow::playSelected);
    connect(stop, &QPushButton::clicked, this, &MainWindow::stopPlayback);
    connect(list_, &QListWidget::itemDoubleClicked, this, [this] { playSelected(); });
    connect(player_, &QMediaPlayer::errorOccurred, this, [this](QMediaPlayer::Error, const QString &message) {
        status_->setText("Playback error: " + message);
    });
    connect(player_, &QMediaPlayer::mediaStatusChanged, this, [this](QMediaPlayer::MediaStatus state) {
        if (state == QMediaPlayer::LoadedMedia || state == QMediaPlayer::BufferedMedia)
            status_->setText("Stream loaded.");
    });
}
void MainWindow::importPlaylist() {
    const QString path = QFileDialog::getOpenFileName(this, "Open playlist", QString(),
        "M3U playlists (*.m3u *.m3u8);;All files (*)");
    if (path.isEmpty()) return;
    QString error;
    auto loaded = M3uPlaylist::load(path, &error);
    if (!error.isEmpty()) {
        QMessageBox::critical(this, "Playlist error", error);
        return;
    }
    channels_ = loaded;
    list_->clear();
    for (const auto &channel : channels_) {
        auto *item = new QListWidgetItem(channel.name, list_);
        if (!channel.group.isEmpty()) item->setToolTip(channel.group);
    }
    status_->setText(QString("Loaded %1 channels from %2")
        .arg(channels_.size()).arg(QFileInfo(path).fileName()));
}
void MainWindow::playSelected() {
    const int row = list_->currentRow();
    if (row < 0 || row >= channels_.size()) {
        status_->setText("Select a channel first.");
        return;
    }
    const auto &channel = channels_.at(row);
    player_->setSource(QUrl(channel.url));
    player_->play();
    status_->setText("Opening: " + channel.name);
}
void MainWindow::stopPlayback() {
    player_->stop();
    status_->setText("Playback stopped.");
}
