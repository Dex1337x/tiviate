#include "mainwindow.h"
#include "vodbrowser.h"
#include <QDateTime>
#include <QFileDialog>
#include <QFileInfo>
#include <QInputDialog>
#include <QNetworkReply>
#include <QNetworkRequest>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QUrlQuery>
#include <QHeaderView>
#include <QHBoxLayout>
#include <QLabel>
#include <QLineEdit>
#include <QListWidget>
#include <QMessageBox>
#include <QPushButton>
#include <QSplitter>
#include <QTableWidget>
#include <QTimer>
#include <QToolButton>
#include <QVBoxLayout>
#include <QUrl>
#include <QVideoWidget>
#include <QFrame>
#include <QFont>
#include <QScrollBar>
#include <QRegularExpression>
#include <QXmlStreamReader>
#include <QSettings>
#include <QShortcut>
#include <QKeySequence>
#include <QMenu>
#include <QSlider>
#include <QDialog>
#include <QDialogButtonBox>
#include <QShortcut>
#include <QScrollArea>
#ifdef TIVIATE_WITH_GAMEPAD
#include <QGamepad>
#endif
#include <functional>
#include <memory>
#include <algorithm>

namespace {
const char *STYLE = R"(
QMainWindow, QWidget#root { background:#05080f; color:#eaf2ff; }
QWidget { color:#eaf2ff; font-family:"Segoe UI"; font-size:13px; }
QFrame#rail { background:#080e1a; border-right:1px solid #1e2a44; }
QFrame#groups { background:#0b1220; border-right:1px solid #1e2a44; }
QFrame#header { background:#0b1220; border-bottom:1px solid #1e2a44; }
QLabel#brand { color:#16d9e3; font-size:23px; font-weight:800; letter-spacing:1px; }
QLabel#sectionTitle { font-size:18px; font-weight:700; }
QLabel#muted { color:#8da2c0; }
QPushButton, QToolButton { background:transparent; color:#aebed4; border:0; border-radius:9px; padding:10px 12px; text-align:left; }
QPushButton:hover, QToolButton:hover { background:#121c30; color:#ffffff; }
QPushButton:checked { background:#123342; color:#16d9e3; }
QLineEdit { background:#121c30; border:1px solid #1e2a44; border-radius:9px; padding:10px 12px; selection-background-color:#16d9e3; }
QListWidget { background:transparent; border:0; outline:0; padding:4px; }
QListWidget::item { padding:11px 12px; border-radius:8px; color:#aebed4; }
QListWidget::item:selected { background:#123342; color:#16d9e3; border:1px solid #16d9e3; }
QListWidget::item:hover { background:#121c30; }
QTableWidget { background:#080e1a; border:0; gridline-color:#1e2a44; selection-background-color:#123342; selection-color:#ffffff; }
QTableWidget::item { padding:8px; border-bottom:1px solid #1e2a44; }
QHeaderView::section { background:#0b1220; color:#8da2c0; border:0; border-bottom:1px solid #1e2a44; padding:10px; font-weight:600; }
QScrollBar:vertical { background:#080e1a; width:9px; }
QScrollBar::handle:vertical { background:#263750; border-radius:4px; min-height:25px; }
QScrollBar:horizontal { background:#080e1a; height:9px; }
QScrollBar::handle:horizontal { background:#263750; border-radius:4px; min-width:25px; }
QVideoWidget { background:#000000; border:1px solid #1e2a44; border-radius:12px; }
)";
}

MainWindow::MainWindow(QWidget *parent) : QMainWindow(parent) {
    setWindowTitle("Tiviate");
    resize(1440, 900);
    setMinimumSize(1080, 680);
    QSettings windowSettings;
    if (windowSettings.contains("desktop/windowGeometry"))
        restoreGeometry(windowSettings.value("desktop/windowGeometry").toByteArray());
    setStyleSheet(STYLE);
    loadPersonalLists();
    QSettings epgSettings;
    epgUrl_ = epgSettings.value("desktop/epgUrl").toString();

    auto *root = new QWidget(this);
    root->setObjectName("root");
    auto *outer = new QVBoxLayout(root);
    outer->setContentsMargins(0,0,0,0);
    outer->setSpacing(0);

    auto *header = new QFrame(root);
    header->setObjectName("header");
    header->setFixedHeight(66);
    auto *head = new QHBoxLayout(header);
    head->setContentsMargins(22,0,22,0);
    auto *brand = new QLabel("TIVIATE", header); brand->setObjectName("brand");
    auto *sub = new QLabel("LIVE TV", header); sub->setObjectName("muted");
    playlistLabel_ = new QLabel("No playlist loaded", header); playlistLabel_->setObjectName("muted");
    auto *import = new QPushButton("＋  Add playlist", header);
    import->setStyleSheet("QPushButton{background:#123342;color:#16d9e3;font-weight:700;padding:10px 16px;} QPushButton:hover{background:#17495a;}");
    clock_ = new QLabel(header); clock_->setObjectName("muted");
    head->addWidget(brand); head->addSpacing(14); head->addWidget(sub); head->addStretch();
    head->addWidget(playlistLabel_); head->addSpacing(18); head->addWidget(clock_); head->addSpacing(16); head->addWidget(import);
    outer->addWidget(header);

    auto *body = new QHBoxLayout;
    body->setSpacing(0); body->setContentsMargins(0,0,0,0);
    auto *rail = new QFrame(root); rail->setObjectName("rail"); rail->setFixedWidth(76);
    auto *railLayout = new QVBoxLayout(rail); railLayout->setContentsMargins(8,18,8,18); railLayout->setSpacing(9);
    const QStringList navItems = {"◉","▤","⌕","▣","⚙"};
    const QStringList navTips = {"Live TV","Movies & Series","Search","Recordings","Settings"};
    for (int i=0;i<navItems.size();++i) {
        auto *b = new QToolButton(rail);
        b->setText(navItems[i] + "\\n" + navTips[i]);
        b->setToolTip(navTips[i]);
        b->setAccessibleName(navTips[i]);
        b->setToolButtonStyle(Qt::ToolButtonTextUnderIcon);
        b->setFixedSize(68,62);
        b->setFocusPolicy(Qt::StrongFocus);
        b->setStyleSheet(i==0 ? "QToolButton{background:#123342;color:#16d9e3;font-size:12px;}" : "QToolButton{font-size:12px;}");
        railLayout->addWidget(b);
        if(i==0) b->setChecked(true);
        if(i==0) connect(b,&QToolButton::clicked,this,[this]{status_->setText("Live TV guide");});
        else if(i==1) connect(b,&QToolButton::clicked,this,&MainWindow::showVodBrowser);
        else connect(b,&QToolButton::clicked,this,[this,tip=navTips[i]]{status_->setText(tip+" is not implemented yet.");});
    }
    railLayout->addStretch();
    auto *groupsFrame = new QFrame(root); groupsFrame->setObjectName("groups"); groupsFrame->setFixedWidth(232);
    auto *groupsLayout = new QVBoxLayout(groupsFrame); groupsLayout->setContentsMargins(14,20,14,16); groupsLayout->setSpacing(9);
    auto *groupHeading = new QLabel("YOUR TV",groupsFrame); groupHeading->setObjectName("muted");
    groupsLayout->addWidget(groupHeading);
    groups_ = new QListWidget(groupsFrame);
    groups_->addItems({"All channels","Favorites","Recent"});
    groups_->setCurrentRow(0);
    groupsLayout->addWidget(groups_,1);
    auto *groupFooter = new QLabel("PLAYLIST GROUPS",groupsFrame); groupFooter->setObjectName("muted");
    groupsLayout->addWidget(groupFooter);
    auto *groupList = new QListWidget(groupsFrame); groupList->setMaximumHeight(210);
    groupsLayout->addWidget(groupList);

    auto *content = new QWidget(root);
    auto *contentLayout = new QVBoxLayout(content);
    contentLayout->setContentsMargins(22,18,22,18); contentLayout->setSpacing(14);
    auto *titleRow = new QHBoxLayout;
    auto *title = new QLabel("TV Guide",content); title->setObjectName("sectionTitle");
    auto *vodButton = new QPushButton("Movies & Series", content);
    auto *epgButton = new QPushButton("Full EPG", content);
    auto *manageButton = new QPushButton("Manage playlists", content);
    auto *search = new QLineEdit(content); search->setPlaceholderText("Search channels…"); search->setMaximumWidth(210);
    titleRow->addWidget(title); titleRow->addStretch();
    titleRow->addWidget(vodButton); titleRow->addWidget(epgButton);
    titleRow->addWidget(manageButton); titleRow->addWidget(search);
    contentLayout->addLayout(titleRow);

    auto *split = new QSplitter(Qt::Vertical,content);
    auto *preview = new QFrame(content);
    auto *previewLayout = new QHBoxLayout(preview); previewLayout->setContentsMargins(0,0,0,0); previewLayout->setSpacing(16);
    auto *videoPanel = new QWidget(preview);
    auto *videoLayout = new QVBoxLayout(videoPanel);
    videoLayout->setContentsMargins(0,0,0,0);
    videoLayout->setSpacing(8);
    video_ = new QVideoWidget(videoPanel);
    video_->setMinimumHeight(190);
    video_->setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Expanding);
    auto *controls = new QHBoxLayout;
    auto *playPause = new QPushButton("▶  Play / Pause", videoPanel);
    playPauseButton_ = playPause;
    auto *stopPlayback = new QPushButton("■  Stop", videoPanel);
    auto *mute = new QPushButton("Mute", videoPanel);
    auto *fullscreen = new QPushButton("Fullscreen", videoPanel);
    auto *volume = new QSlider(Qt::Horizontal, videoPanel);
    volume->setRange(0,100);
    volume->setValue(100);
    volume->setMaximumWidth(150);
    controls->addWidget(playPause);
    controls->addWidget(stopPlayback);
    controls->addSpacing(8);
    controls->addWidget(mute);
    controls->addWidget(fullscreen);
    controls->addWidget(new QLabel("Volume", videoPanel));
    controls->addWidget(volume);
    controls->addStretch();
    videoLayout->addWidget(video_,1);
    videoLayout->addLayout(controls);
    auto *nowPanel = new QFrame(preview); nowPanel->setStyleSheet("QFrame{background:#0b1220;border:1px solid #1e2a44;border-radius:12px;}");
    auto *nowLayout = new QVBoxLayout(nowPanel); nowLayout->setContentsMargins(18,16,18,16);
    auto *live = new QLabel("●  NOW PLAYING",nowPanel); live->setStyleSheet("color:#3ddc84;font-weight:700;");
    nowTitle_ = new QLabel("Choose a channel",nowPanel); nowTitle_->setStyleSheet("font-size:22px;font-weight:700;");
    nowTitle_->setWordWrap(true);
    auto *hint = new QLabel("Select a channel in the guide to start watching.",nowPanel); hint->setObjectName("muted"); hint->setWordWrap(true);
    nowLayout->addWidget(live); nowLayout->addSpacing(8); nowLayout->addWidget(nowTitle_); nowLayout->addWidget(hint); nowLayout->addStretch();
    previewLayout->addWidget(videoPanel,2); previewLayout->addWidget(nowPanel,1);
    split->addWidget(preview);

    auto *guidePanel = new QWidget(content);
    auto *guideLayout = new QVBoxLayout(guidePanel); guideLayout->setContentsMargins(0,0,0,0);
    auto *guideCaption = new QLabel("CHANNELS  /  PROGRAMME GUIDE",guidePanel); guideCaption->setObjectName("muted");
    guideLayout->addWidget(guideCaption);
    guide_ = new QTableWidget(0,3,guidePanel);
    guide_->setHorizontalHeaderLabels({"CHANNEL","NOW","NEXT"});
    guide_->horizontalHeader()->setSectionResizeMode(0,QHeaderView::ResizeToContents);
    guide_->horizontalHeader()->setSectionResizeMode(1,QHeaderView::Stretch);
    guide_->horizontalHeader()->setSectionResizeMode(2,QHeaderView::Stretch);
    guide_->verticalHeader()->setVisible(false);
    guide_->setShowGrid(false); guide_->setAlternatingRowColors(false);
    guide_->setSelectionBehavior(QAbstractItemView::SelectRows);
    guide_->setEditTriggers(QAbstractItemView::NoEditTriggers);
    guide_->setContextMenuPolicy(Qt::CustomContextMenu);
    guide_->setIconSize(QSize(42,42));
    guide_->verticalHeader()->setDefaultSectionSize(58);
    guideLayout->addWidget(guide_,1);
    split->addWidget(guidePanel);
    split->setStretchFactor(0,1); split->setStretchFactor(1,3); split->setSizes({235,500});
    contentLayout->addWidget(split,1);

    status_ = new QLabel("Import an M3U/M3U8 playlist to populate your TV guide.",content);
    status_->setObjectName("muted");
    contentLayout->addWidget(status_);
    body->addWidget(rail); body->addWidget(groupsFrame); body->addWidget(content,1);
    outer->addLayout(body,1);
    setCentralWidget(root);

    // Network playlist requests are bounded by a transfer timeout below.
    network_ = new QNetworkAccessManager(this);
    player_ = new QMediaPlayer(this);
    audio_ = new QAudioOutput(this);
    vlc_ = new LibVlcPlayer();
    if (vlc_->available()) {
        vlc_->setVideoWidget(video_);
        status_->setText("libVLC playback backend ready.");
    } else {
        status_->setText("Qt Multimedia playback active. Install VLC/libVLC to enable the libVLC backend.");
    }
    player_->setAudioOutput(audio_);
    if (!vlc_ || !vlc_->available()) player_->setVideoOutput(video_);
    audio_->setVolume(1.0);
    connect(playPause,&QPushButton::clicked,this,[this, playPause]{
        if (vlc_ && vlc_->available()) {
            if (vlcPaused_) { vlc_->resume(); vlcPaused_ = false; playPause->setText("Ⅱ  Pause"); }
            else if (vlcActive_) { vlc_->pause(); vlcPaused_ = true; playPause->setText("▶  Play"); }
            else if (guide_->currentRow() >= 0) playSelected(guide_->currentRow());
        } else if(player_->playbackState()==QMediaPlayer::PlayingState) player_->pause();
        else player_->play();
    });
    connect(stopPlayback,&QPushButton::clicked,this,[this,playPause]{
        player_->stop();
        if (vlc_ && vlc_->available()) vlc_->stop();
        vlcActive_ = false; vlcPaused_ = false;
        playPause->setText("▶  Play");
    });
    connect(fullscreen,&QPushButton::clicked,this,[this]{
        if (isFullScreen()) showNormal(); else showFullScreen();
    });
    connect(vodButton,&QPushButton::clicked,this,&MainWindow::showVodBrowser);
    connect(epgButton,&QPushButton::clicked,this,&MainWindow::showFullEpg);
    connect(manageButton,&QPushButton::clicked,this,&MainWindow::manageSavedPlaylists);
    connect(mute,&QPushButton::clicked,this,[this,mute]{
        audio_->setMuted(!audio_->isMuted());
        if (vlc_ && vlc_->available()) vlc_->setMuted(audio_->isMuted());
        mute->setText(audio_->isMuted() ? "Unmute" : "Mute");
    });
    connect(volume,&QSlider::valueChanged,this,[this](int value){
        audio_->setVolume(value/100.0);
        if (vlc_ && vlc_->available()) vlc_->setVolume(value);
    });
    connect(player_,&QMediaPlayer::playbackStateChanged,this,[playPause](QMediaPlayer::PlaybackState state){
        playPause->setText(state==QMediaPlayer::PlayingState ? "Ⅱ  Pause" : "▶  Play");
    });

    connect(import,&QPushButton::clicked,this,&MainWindow::importPlaylist);
    // Keep every primary action reachable by mouse, keyboard and focus-based controller navigation.
    for (QWidget *widget : {static_cast<QWidget *>(vodButton), static_cast<QWidget *>(epgButton),
                            static_cast<QWidget *>(manageButton), static_cast<QWidget *>(import), static_cast<QWidget *>(fullscreen),
                            static_cast<QWidget *>(playPause), static_cast<QWidget *>(stopPlayback),
                            static_cast<QWidget *>(mute)}) {
        widget->setFocusPolicy(Qt::StrongFocus);
    }
    connect(guide_,&QTableWidget::cellDoubleClicked,this,[this](int row,int){playSelected(row);});
    connect(guide_,&QTableWidget::customContextMenuRequested,this,[this](const QPoint &point){
        const int row = guide_->rowAt(point.y());
        if (row < 0 || row >= channels_.size()) return;
        QMenu menu(this);
        const bool favorite = favoriteIds_.contains(channelKey(channels_.at(row)));
        QAction *favoriteAction = menu.addAction(favorite ? "Remove from favourites" : "Add to favourites");
        QAction *playAction = menu.addAction("Play channel");
        QAction *chosen = menu.exec(guide_->viewport()->mapToGlobal(point));
        if (chosen == favoriteAction) toggleFavorite(row);
        else if (chosen == playAction) playSelected(row);
    });
    connect(guide_,&QTableWidget::itemSelectionChanged,this,[this]{const int row=guide_->currentRow(); if(row>=0) nowTitle_->setText(channels_.value(row).name);});
    connect(search,&QLineEdit::textChanged,this,[this](const QString &text){
        for(int row=0;row<guide_->rowCount();++row) {
            const bool match=guide_->item(row,0)->text().contains(text,Qt::CaseInsensitive) ||
                guide_->item(row,0)->data(Qt::UserRole).toString().contains(text,Qt::CaseInsensitive);
            guide_->setRowHidden(row,!match);
        }
    });
    connect(groups_,&QListWidget::currentRowChanged,this,[this](int row){filterGroup(row);});
#ifdef TIVIATE_WITH_GAMEPAD
    // Standard gamepad mapping: A=play/pause, B=stop, X=fullscreen, Y=mute.
    // D-pad navigates channels and playlist groups; all actions also remain clickable.
    auto *gamepad = new QGamepad(0, this);
    connect(gamepad, &QGamepad::buttonAChanged, playPause, [playPause](bool pressed) {
        if (pressed) playPause->click();
    });
    connect(gamepad, &QGamepad::buttonBChanged, stopPlayback, [stopPlayback](bool pressed) {
        if (pressed) stopPlayback->click();
    });
    connect(gamepad, &QGamepad::buttonXChanged, fullscreen, [fullscreen](bool pressed) {
        if (pressed) fullscreen->click();
    });
    connect(gamepad, &QGamepad::buttonYChanged, mute, [mute](bool pressed) {
        if (pressed) mute->click();
    });
    connect(gamepad, &QGamepad::buttonUpChanged, guide_, [this](bool pressed) {
        if (!pressed || channels_.isEmpty()) return;
        const int row = qMax(0, guide_->currentRow() - 1);
        guide_->setCurrentCell(row, 0);
        guide_->setFocus();
    });
    connect(gamepad, &QGamepad::buttonDownChanged, guide_, [this](bool pressed) {
        if (!pressed || channels_.isEmpty()) return;
        const int row = qMin(channels_.size() - 1, qMax(0, guide_->currentRow()) + 1);
        guide_->setCurrentCell(row, 0);
        guide_->setFocus();
    });
    connect(gamepad, &QGamepad::buttonLeftChanged, groups_, [this](bool pressed) {
        if (pressed) groups_->setCurrentRow(qMax(0, groups_->currentRow() - 1));
    });
    connect(gamepad, &QGamepad::buttonRightChanged, groups_, [this](bool pressed) {
        if (pressed) groups_->setCurrentRow(qMin(groups_->count() - 1, groups_->currentRow() + 1));
    });
#endif


    // Keyboard shortcuts make the desktop player usable without relying on the mouse.
    auto *openShortcut = new QShortcut(QKeySequence::Open, this);
    connect(openShortcut, &QShortcut::activated, this, &MainWindow::importPlaylist);
    auto *playShortcut = new QShortcut(QKeySequence(Qt::Key_Space), this);
    connect(playShortcut, &QShortcut::activated, this, [this] {
        if (vlc_ && vlc_->available() && vlcActive_) {
            if (vlcPaused_) { vlc_->resume(); vlcPaused_ = false; }
            else { vlc_->pause(); vlcPaused_ = true; }
        } else if (player_->playbackState() == QMediaPlayer::PlayingState) {
            player_->pause();
        } else if (player_->playbackState() == QMediaPlayer::PausedState) {
            player_->play();
        } else if (!channels_.isEmpty() && guide_->currentRow() >= 0) {
            playSelected(guide_->currentRow());
        }
    });
    auto *fullscreenShortcut = new QShortcut(QKeySequence(Qt::Key_F11), this);
    connect(fullscreenShortcut, &QShortcut::activated, this, [this] {
        if (isFullScreen()) showNormal();
        else showFullScreen();
    });
    auto *escapeShortcut = new QShortcut(QKeySequence(Qt::Key_Escape), this);
    connect(escapeShortcut, &QShortcut::activated, this, [this] {
        if (isFullScreen()) showNormal();
    });
    auto *muteShortcut = new QShortcut(QKeySequence(Qt::CTRL | Qt::Key_M), this);
    connect(muteShortcut, &QShortcut::activated, this, [this, mute] {
        audio_->setMuted(!audio_->isMuted());
        if (vlc_ && vlc_->available()) vlc_->setMuted(audio_->isMuted());
        mute->setText(audio_->isMuted() ? "Unmute" : "Mute");
    });

    connect(player_,&QMediaPlayer::errorOccurred,this,[this](QMediaPlayer::Error,const QString &message){status_->setText("Playback error: "+message);});
    connect(player_,&QMediaPlayer::mediaStatusChanged,this,[this](QMediaPlayer::MediaStatus state){
        if(state==QMediaPlayer::LoadedMedia || state==QMediaPlayer::BufferedMedia) status_->setText("Stream loaded.");
    });
    auto *timer=new QTimer(this);
    connect(timer,&QTimer::timeout,this,[this]{
        const auto now = QDateTime::currentDateTime();
        clock_->setText(now.toString("ddd, d MMM  •  HH:mm"));
        if (now.time().second() == 0) updateGuideDisplay();
    });
    timer->start(1000);
    clock_->setText(QDateTime::currentDateTime().toString("ddd, d MMM  •  HH:mm"));
    if (!epgUrl_.isEmpty())
        QTimer::singleShot(1500, this, [this] { loadEpgFromUrl(epgUrl_); });
    auto *epgRefreshTimer = new QTimer(this);
    epgRefreshTimer->setInterval(6 * 60 * 60 * 1000);
    connect(epgRefreshTimer, &QTimer::timeout, this, [this] {
        if (!epgUrl_.isEmpty()) loadEpgFromUrl(epgUrl_);
    });
    epgRefreshTimer->start();
}
MainWindow::~MainWindow() {
    QSettings settings;
    settings.setValue("desktop/windowGeometry", saveGeometry());
    settings.sync();
    delete vlc_;
    vlc_ = nullptr;
}



void MainWindow::manageSavedPlaylists() {
    SavedPlaylistManager manager([this](const QJsonObject &source) {
        loadSavedPlaylist(source);
    }, this);
    manager.exec();
}

void MainWindow::loadSavedPlaylist(const QJsonObject &source) {
    const QString type = source.value("type").toString();
    const QString location = source.value("location").toString();
    const QString name = source.value("name").toString();
    if (type == "file") {
        QString error;
        const auto loaded = M3uPlaylist::load(location, &error);
        if (!error.isEmpty()) {
            QMessageBox::critical(this, "Saved playlist", error);
            return;
        }
        loadPlaylist(loaded, name);
        askForEpgUrl();
        return;
    }
    if (type == "xtream") {
        QSettings settings;
        settings.setValue("desktop/prefillXtreamServer", location);
        settings.setValue("desktop/prefillXtreamUsername", source.value("username").toString());
        importXtream();
        return;
    }
    if (type == "stalker") {
        QSettings settings;
        settings.setValue("desktop/prefillStalkerPortal", location);
        importStalker();
        return;
    }
    if (type != "url") {
        QMessageBox::warning(this, "Saved playlist", "This saved source type is not supported.");
        return;
    }

    bool accepted = false;
    const QString username = QInputDialog::getText(this, "Playlist authentication",
        "Username (leave blank if not required):", QLineEdit::Normal,
        source.value("username").toString(), &accepted);
    if (!accepted) return;
    QString password;
    if (!username.isEmpty()) {
        password = QInputDialog::getText(this, "Playlist authentication", "Password:",
            QLineEdit::Password, QString(), &accepted);
        if (!accepted) return;
    }
    const QUrl url(location);
    if (!url.isValid() || url.host().isEmpty() ||
        (url.scheme() != "http" && url.scheme() != "https")) {
        QMessageBox::warning(this, "Saved playlist", "The saved URL is no longer valid.");
        return;
    }
    QNetworkRequest request(url);
    request.setHeader(QNetworkRequest::UserAgentHeader, "Tiviate Desktop");
    if (!username.isEmpty())
        request.setRawHeader("Authorization", "Basic " + (username + ":" + password).toUtf8().toBase64());
    request.setTransferTimeout(30000);
    status_->setText("Refreshing saved playlist…");
    auto *reply = network_->get(request);
    connect(reply, &QNetworkReply::finished, this, [this, reply, name, url, username] {
        const auto error = reply->error();
        const QString message = reply->errorString();
        const QByteArray payload = reply->readAll();
        reply->deleteLater();
        if (error != QNetworkReply::NoError) {
            QMessageBox::warning(this, "Saved playlist", message);
            return;
        }
        QString parseError;
        const auto loaded = M3uPlaylist::parse(QString::fromUtf8(payload), &parseError);
        if (!parseError.isEmpty() || loaded.isEmpty()) {
            QMessageBox::warning(this, "Saved playlist",
                parseError.isEmpty() ? "The saved URL returned no channels." : parseError);
            return;
        }
        loadPlaylist(loaded, name.isEmpty() ? url.host() : name);
        askForEpgUrl();
    });
}

void MainWindow::showVodBrowser() {
    if (xtreamServer_.isEmpty() || xtreamUsername_.isEmpty() || xtreamPassword_.isEmpty()) {
        QMessageBox::information(this, "Movies & Series",
            "Connect an Xtream Codes playlist first. VOD is provided by the Xtream account.");
        return;
    }
    VodBrowser browser(xtreamServer_, xtreamUsername_, xtreamPassword_,
        [this](const QString &stream) {
            player_->stop();
            if (vlc_ && vlc_->available()) {
                vlcActive_ = vlc_->play(stream);
                vlcPaused_ = false;
                status_->setText(vlcActive_ ? "Opening VOD with libVLC."
                                            : "libVLC playback failed: " + vlc_->errorString());
            } else {
                player_->setSource(QUrl(stream));
                player_->play();
                status_->setText("Opening VOD stream…");
            }
        }, this);
    browser.exec();
}

void MainWindow::showFullEpg() {
    const int row = guide_->currentRow();
    if (row < 0 || row >= channels_.size()) {
        QMessageBox::information(this, "Full EPG", "Select a channel in the guide first.");
        return;
    }
    const Channel channel = channels_.at(row);
    QVector<EpgProgramme> programmes = epgPrograms_.value(channel.epgId);
    if (programmes.isEmpty()) {
        for (auto it = epgChannelAliases_.cbegin(); it != epgChannelAliases_.cend(); ++it) {
            const bool match = std::any_of(it.value().cbegin(), it.value().cend(),
                [&channel](const QString &alias) { return alias.compare(channel.name, Qt::CaseInsensitive) == 0; });
            if (match) { programmes = epgPrograms_.value(it.key()); break; }
        }
    }
    if (programmes.isEmpty()) {
        QMessageBox::information(this, "Full EPG",
            "No programmes matched this channel. Check the playlist's tvg-id or the XMLTV channel display names.");
        return;
    }
    QDialog dialog(this);
    dialog.setWindowTitle("TV schedule · " + channel.name);
    dialog.resize(850, 620);
    auto *layout = new QVBoxLayout(&dialog);
    auto *table = new QTableWidget(0, 4, &dialog);
    table->setHorizontalHeaderLabels({"DATE", "TIME", "PROGRAMME", "CATEGORY"});
    table->horizontalHeader()->setSectionResizeMode(0, QHeaderView::ResizeToContents);
    table->horizontalHeader()->setSectionResizeMode(1, QHeaderView::ResizeToContents);
    table->horizontalHeader()->setSectionResizeMode(2, QHeaderView::Stretch);
    table->horizontalHeader()->setSectionResizeMode(3, QHeaderView::ResizeToContents);
    table->setSelectionBehavior(QAbstractItemView::SelectRows);
    table->setEditTriggers(QAbstractItemView::NoEditTriggers);
    for (const auto &programme : programmes) {
        const int index = table->rowCount();
        table->insertRow(index);
        const QDateTime start = QDateTime::fromMSecsSinceEpoch(programme.startUtcMs).toLocalTime();
        const QDateTime stop = QDateTime::fromMSecsSinceEpoch(programme.stopUtcMs).toLocalTime();
        table->setItem(index, 0, new QTableWidgetItem(start.toString("ddd d MMM")));
        table->setItem(index, 1, new QTableWidgetItem(start.toString("HH:mm") + " – " + stop.toString("HH:mm")));
        auto *title = new QTableWidgetItem(programme.title);
        QString detail = programme.title;
        if (!programme.subtitle.isEmpty()) detail += "\\n" + programme.subtitle;
        if (!programme.description.isEmpty()) detail += "\\n\\n" + programme.description;
        title->setToolTip(detail);
        table->setItem(index, 2, title);
        table->setItem(index, 3, new QTableWidgetItem(programme.category));
    }
    layout->addWidget(table, 1);
    auto *hint = new QLabel("Hover over a programme for its description and subtitle.", &dialog);
    layout->addWidget(hint);
    auto *buttons = new QDialogButtonBox(QDialogButtonBox::Close, &dialog);
    connect(buttons, &QDialogButtonBox::rejected, &dialog, &QDialog::reject);
    layout->addWidget(buttons);
    dialog.exec();
}

void MainWindow::importPlaylist() {
    const QStringList sources = {"Local M3U/M3U8 file", "M3U/M3U8 URL", "Xtream Codes", "Stalker / Ministra portal"};
    bool accepted = false;
    const QString source = QInputDialog::getItem(this, "Add playlist", "Playlist source:", sources, 0, false, &accepted);
    if (!accepted) return;

    if (source == sources[2]) {
        importXtream();
        return;
    }
    if (source == sources[3]) {
        importStalker();
        return;
    }

    if (source == sources[0]) {
        const QString path = QFileDialog::getOpenFileName(this, "Add playlist", QString(),
                                                          "M3U playlists (*.m3u *.m3u8);;All files (*)");
        if (path.isEmpty()) return;
        QString error;
        const auto loaded = M3uPlaylist::load(path, &error);
        if (!error.isEmpty()) {
            QMessageBox::critical(this, "Playlist error", error);
            return;
        }
        loadPlaylist(loaded, QFileInfo(path).fileName());
        SavedPlaylistManager::remember("file", QFileInfo(path).fileName(), path);
        askForEpgUrl();
        return;
    }

    const QString address = QInputDialog::getText(this, "Add M3U URL", "Playlist URL:",
                                                   QLineEdit::Normal, "https://");
    if (address.trimmed().isEmpty()) return;
    const QUrl url(address.trimmed());
    if (!url.isValid() || (url.scheme() != "http" && url.scheme() != "https") || url.host().isEmpty()) {
        QMessageBox::warning(this, "Invalid URL", "Enter a valid HTTP or HTTPS playlist URL.");
        return;
    }

    // Some playlist hosts protect the M3U endpoint with HTTP Basic authentication.
    // Keep credentials out of the URL and only attach them to this HTTPS/HTTP request.
    const QString username = QInputDialog::getText(this, "Playlist authentication",
        "Username (leave blank if not required):", QLineEdit::Normal, QString(), &accepted);
    if (!accepted) return;
    QString password;
    if (!username.trimmed().isEmpty()) {
        password = QInputDialog::getText(this, "Playlist authentication", "Password:",
                                         QLineEdit::Password, QString(), &accepted);
        if (!accepted) return;
    }

    status_->setText("Downloading playlist…");
    QNetworkRequest request(url);
    request.setHeader(QNetworkRequest::UserAgentHeader, "Tiviate Desktop");
    if (!username.trimmed().isEmpty()) {
        const QByteArray credentials = (username + ":" + password).toUtf8().toBase64();
        request.setRawHeader("Authorization", "Basic " + credentials);
    }
    request.setTransferTimeout(30000);
    auto *reply = network_->get(request);
    connect(reply, &QNetworkReply::finished, this, [this, reply, url, username]() {
        const auto error = reply->error();
        const QString errorText = reply->errorString();
        const QByteArray payload = reply->readAll();
        reply->deleteLater();
        if (error != QNetworkReply::NoError) {
            status_->setText("Playlist download failed.");
            QMessageBox::critical(this, "Playlist download failed", errorText);
            return;
        }
        QString parseError;
        const auto loaded = M3uPlaylist::parse(QString::fromUtf8(payload), &parseError);
        if (!parseError.isEmpty()) {
            QMessageBox::critical(this, "Playlist error", parseError);
            return;
        }
        if (loaded.isEmpty()) {
            QMessageBox::warning(this, "Empty playlist", "The URL returned no valid M3U channels.");
            return;
        }
        loadPlaylist(loaded, url.host());
        SavedPlaylistManager::remember("url", url.host(), url.toString(), username);
        askForEpgUrl();
    });
}


void MainWindow::importXtream() {
    bool accepted = false;
    QSettings savedSettings;
    const QString defaultServer = savedSettings.value("desktop/prefillXtreamServer", "http://").toString();
    const QString defaultUser = savedSettings.value("desktop/prefillXtreamUsername").toString();
    savedSettings.remove("desktop/prefillXtreamServer");
    savedSettings.remove("desktop/prefillXtreamUsername");
    QString rawServer = QInputDialog::getText(this, "Xtream Codes", "Server URL (host and optional port):",
                                               QLineEdit::Normal, defaultServer, &accepted);
    if (!accepted || rawServer.trimmed().isEmpty()) return;
    QString normalized = rawServer.trimmed();
    if (!normalized.contains("://")) normalized.prepend("http://");
    QUrl parsedServer(normalized);
    if (!parsedServer.isValid() || parsedServer.host().isEmpty() ||
        (parsedServer.scheme() != "http" && parsedServer.scheme() != "https")) {
        QMessageBox::warning(this, "Invalid server", "Enter a valid HTTP or HTTPS server address.");
        return;
    }
    const QString server = parsedServer.scheme() + "://" + parsedServer.authority();
    const QString username = QInputDialog::getText(this, "Xtream Codes", "Username:", QLineEdit::Normal, defaultUser, &accepted);
    if (!accepted || username.trimmed().isEmpty()) return;
    const QString password = QInputDialog::getText(this, "Xtream Codes", "Password:", QLineEdit::Password, QString(), &accepted);
    if (!accepted || password.isEmpty()) return;

    QUrl api(server + "/player_api.php");
    QUrlQuery query;
    query.addQueryItem("username", username);
    query.addQueryItem("password", password);
    api.setQuery(query);
    QNetworkRequest request(api);
    request.setHeader(QNetworkRequest::UserAgentHeader, "Tiviate Desktop");
    request.setTransferTimeout(30000);
    status_->setText("Checking Xtream account…");
    auto *reply = network_->get(request);
    connect(reply, &QNetworkReply::finished, this, [this, reply, server, username, password]() {
        const auto networkError = reply->error();
        const QByteArray payload = reply->readAll();
        const QString errorText = reply->errorString();
        reply->deleteLater();
        if (networkError != QNetworkReply::NoError) {
            status_->setText("Xtream account check failed.");
            QMessageBox::critical(this, "Xtream connection failed", errorText);
            return;
        }
        QJsonParseError jsonError;
        const QJsonDocument doc = QJsonDocument::fromJson(payload, &jsonError);
        if (jsonError.error != QJsonParseError::NoError || !doc.isObject()) {
            QMessageBox::critical(this, "Xtream response error", "The server did not return a valid Xtream account response.");
            return;
        }
        const QJsonObject userInfo = doc.object().value("user_info").toObject();
        const QJsonValue authValue = userInfo.value("auth");
        const bool authorized = authValue.toVariant().toString() == "1" || authValue.toBool();
        const QString accountStatus = userInfo.value("status").toString();
        if (!authorized || accountStatus.compare("Disabled", Qt::CaseInsensitive) == 0 ||
            accountStatus.compare("Expired", Qt::CaseInsensitive) == 0) {
            QMessageBox::warning(this, "Xtream login rejected", "The provider did not authorize these credentials.");
            return;
        }
        xtreamServer_ = server;
        xtreamUsername_ = username;
        xtreamPassword_ = password;
        SavedPlaylistManager::remember("xtream", "Xtream · " + server, server, username);
        QStringList formats;
        for (const auto &value : userInfo.value("allowed_output_formats").toArray())
            formats << value.toString().toLower();
        status_->setText("Xtream login accepted. Loading live categories…");

        QUrl categoriesUrl(server + "/player_api.php");
        QUrlQuery categoriesQuery;
        categoriesQuery.addQueryItem("username", username);
        categoriesQuery.addQueryItem("password", password);
        categoriesQuery.addQueryItem("action", "get_live_categories");
        categoriesUrl.setQuery(categoriesQuery);
        QNetworkRequest categoriesRequest(categoriesUrl);
        categoriesRequest.setHeader(QNetworkRequest::UserAgentHeader, "Tiviate Desktop");
        categoriesRequest.setTransferTimeout(30000);
        auto *categoriesReply = network_->get(categoriesRequest);
        connect(categoriesReply, &QNetworkReply::finished, this,
                [this, categoriesReply, server, username, password, formats]() {
            QHash<QString, QString> categories;
            if (categoriesReply->error() == QNetworkReply::NoError) {
                const auto categoryDoc = QJsonDocument::fromJson(categoriesReply->readAll());
                if (categoryDoc.isArray()) {
                    for (const auto &item : categoryDoc.array()) {
                        const auto object = item.toObject();
                        const QString id = object.value("category_id").toVariant().toString();
                        const QString name = object.value("category_name").toString();
                        if (!id.isEmpty() && !name.isEmpty()) categories.insert(id, name);
                    }
                }
            }
            categoriesReply->deleteLater();
            fetchXtreamLive(server, username, password, formats, categories);
        });
    });
}

void MainWindow::fetchXtreamLive(const QString &server, const QString &username, const QString &password,
                                 const QStringList &formats, const QHash<QString, QString> &categories) {
    QUrl streamsUrl(server + "/player_api.php");
    QUrlQuery query;
    query.addQueryItem("username", username);
    query.addQueryItem("password", password);
    query.addQueryItem("action", "get_live_streams");
    streamsUrl.setQuery(query);
    QNetworkRequest request(streamsUrl);
    request.setHeader(QNetworkRequest::UserAgentHeader, "Tiviate Desktop");
    request.setRawHeader("Accept-Encoding", "gzip, deflate");
    request.setTransferTimeout(60000);
    status_->setText("Loading Xtream live channels…");
    auto *reply = network_->get(request);
    connect(reply, &QNetworkReply::finished, this, [this, reply, server, username, password, formats, categories]() {
        const auto networkError = reply->error();
        const QByteArray payload = reply->readAll();
        const QString errorText = reply->errorString();
        reply->deleteLater();
        if (networkError != QNetworkReply::NoError) {
            status_->setText("Could not load Xtream channels.");
            QMessageBox::critical(this, "Xtream channel error", errorText);
            return;
        }
        QJsonParseError jsonError;
        const QJsonDocument doc = QJsonDocument::fromJson(payload, &jsonError);
        if (jsonError.error != QJsonParseError::NoError || !doc.isArray()) {
            QMessageBox::critical(this, "Xtream response error", "The provider returned an invalid live-channel list.");
            return;
        }
        QString extension = formats.contains("m3u8") ? "m3u8" : "ts";
        if (!formats.isEmpty() && !formats.contains(extension)) extension = formats.first();
        const QString encodedUser = QString::fromLatin1(QUrl::toPercentEncoding(username));
        const QString encodedPassword = QString::fromLatin1(QUrl::toPercentEncoding(password));
        QVector<Channel> loaded;
        loaded.reserve(doc.array().size());
        for (const auto &value : doc.array()) {
            const QJsonObject item = value.toObject();
            const qint64 id = item.value("stream_id").toVariant().toLongLong();
            if (id <= 0) continue;
            Channel channel;
            channel.name = item.value("name").toString(QString("Channel %1").arg(id));
            channel.group = categories.value(item.value("category_id").toVariant().toString(), "Uncategorised");
            channel.logo = item.value("stream_icon").toString();
            channel.epgId = item.value("epg_channel_id").toString();
            channel.url = QString("%1/live/%2/%3/%4.%5").arg(server, encodedUser, encodedPassword)
                          .arg(id).arg(extension);
            loaded.push_back(channel);
        }
        if (loaded.isEmpty()) {
            QMessageBox::warning(this, "No live channels", "The Xtream account did not return any valid live channels.");
            return;
        }
        loadPlaylist(loaded, "Xtream · " + server);
        QUrl epgUrl(server + "/xmltv.php");
        QUrlQuery epgQuery;
        epgQuery.addQueryItem("username", username);
        epgQuery.addQueryItem("password", password);
        epgUrl.setQuery(epgQuery);
        loadEpgFromUrl(epgUrl.toString());
        status_->setText(QString("Loaded %1 live channels from Xtream. Loading provider TV guide…").arg(loaded.size()));
    });
}


void MainWindow::importStalker() {
    bool accepted = false;
    QSettings savedSettings;
    const QString defaultPortal = savedSettings.value("desktop/prefillStalkerPortal", "http://").toString();
    savedSettings.remove("desktop/prefillStalkerPortal");
    const QString portalInput = QInputDialog::getText(this, "Stalker / Ministra", "Portal URL (for example http://provider.example:8080/c/):",
                                                       QLineEdit::Normal, defaultPortal, &accepted);
    if (!accepted || portalInput.trimmed().isEmpty()) return;
    QString portal = portalInput.trimmed();
    if (!portal.contains("://")) portal.prepend("http://");
    const QUrl portalUrl(portal);
    if (!portalUrl.isValid() || portalUrl.host().isEmpty() ||
        (portalUrl.scheme() != "http" && portalUrl.scheme() != "https")) {
        QMessageBox::warning(this, "Invalid portal", "Enter a valid HTTP or HTTPS portal address.");
        return;
    }
    const QString macInput = QInputDialog::getText(this, "Stalker / Ministra", "Registered device MAC address:",
                                                    QLineEdit::Normal, QString(), &accepted);
    if (!accepted || macInput.trimmed().isEmpty()) return;
    QString mac = macInput.trimmed().toUpper();
    mac.remove(QRegularExpression("[:\\-.\\s]"));
    if (mac.size() != 12 || mac.contains(QRegularExpression("[^0-9A-F]"))) {
        QMessageBox::warning(this, "Invalid MAC address", "Enter the 12 hexadecimal characters of the MAC address registered with your provider.");
        return;
    }
    QStringList endpoints;
    QString base = portal;
    while (base.endsWith('/')) base.chop(1);
    if (base.endsWith("/c")) base.chop(2);
    if (base.endsWith("/stalker_portal")) endpoints << base + "/server/load.php";
    else endpoints << base + "/portal.php" << base + "/server/load.php" << base + "/stalker_portal/server/load.php";
    endpoints.removeDuplicates();

    auto tryEndpoint = std::make_shared<std::function<void(int)>>();
    *tryEndpoint = [this, portal, mac, endpoints, tryEndpoint](int index) {
        if (index >= endpoints.size()) {
            status_->setText("Stalker portal login failed.");
            QMessageBox::critical(this, "Stalker connection failed",
                                  "The portal could not complete a MAG handshake for this MAC address. Check the portal URL and the MAC registered by your provider.");
            return;
        }
        const QString endpoint = endpoints.at(index);
        const QString userAgent = "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3";
        QUrl handshakeUrl(endpoint);
        QUrlQuery handshakeQuery;
        handshakeQuery.addQueryItem("type", "stb");
        handshakeQuery.addQueryItem("action", "handshake");
        handshakeQuery.addQueryItem("token", "");
        handshakeQuery.addQueryItem("JsHttpRequest", "1-xml");
        handshakeUrl.setQuery(handshakeQuery);
        QNetworkRequest request(handshakeUrl);
        request.setHeader(QNetworkRequest::UserAgentHeader, userAgent);
        request.setRawHeader("X-User-Agent", "Model: MAG250; Link: WiFi");
        request.setRawHeader("Cookie", QString("mac=%1; stb_lang=en; timezone=Europe/Dublin").arg(mac).toUtf8());
        request.setRawHeader("Referer", portal.toUtf8());
        request.setTransferTimeout(20000);
        status_->setText(QString("Connecting to Stalker portal (%1/%2)…").arg(index + 1).arg(endpoints.size()));
        auto *reply = network_->get(request);
        connect(reply, &QNetworkReply::finished, this, [this, reply, endpoint, portal, mac, userAgent, tryEndpoint, index]() {
            const QByteArray payload = reply->readAll();
            const bool networkOk = reply->error() == QNetworkReply::NoError;
            reply->deleteLater();
            QString token;
            if (networkOk) {
                const auto doc = QJsonDocument::fromJson(payload);
                if (doc.isObject()) token = doc.object().value("js").toObject().value("token").toString();
            }
            if (token.isEmpty()) {
                (*tryEndpoint)(index + 1);
                return;
            }

            QUrl profileUrl(endpoint);
            QUrlQuery profileQuery;
            profileQuery.addQueryItem("type", "stb");
            profileQuery.addQueryItem("action", "get_profile");
            profileQuery.addQueryItem("hd", "1");
            profileQuery.addQueryItem("num_banks", "2");
            profileQuery.addQueryItem("stb_type", "MAG250");
            profileQuery.addQueryItem("image_version", "218");
            profileQuery.addQueryItem("video_out", "hdmi");
            profileQuery.addQueryItem("auth_second_step", "1");
            profileQuery.addQueryItem("hw_version", "1.7-BD-00");
            profileQuery.addQueryItem("not_valid_token", "0");
            profileQuery.addQueryItem("client_type", "STB");
            profileQuery.addQueryItem("api_signature", "262");
            profileQuery.addQueryItem("prehash", "0");
            profileQuery.addQueryItem("JsHttpRequest", "1-xml");
            profileUrl.setQuery(profileQuery);
            QNetworkRequest profileRequest(profileUrl);
            profileRequest.setHeader(QNetworkRequest::UserAgentHeader, userAgent);
            profileRequest.setRawHeader("X-User-Agent", "Model: MAG250; Link: WiFi");
            profileRequest.setRawHeader("Cookie", QString("mac=%1; stb_lang=en; timezone=Europe/Dublin").arg(mac).toUtf8());
            profileRequest.setRawHeader("Referer", portal.toUtf8());
            profileRequest.setRawHeader("Authorization", QString("Bearer %1").arg(token).toUtf8());
            profileRequest.setTransferTimeout(20000);
            auto *profileReply = network_->get(profileRequest);
            connect(profileReply, &QNetworkReply::finished, this, [this, profileReply, endpoint, portal, mac, userAgent, token, tryEndpoint, index]() {
                profileReply->readAll();
                const bool profileOk = profileReply->error() == QNetworkReply::NoError;
                profileReply->deleteLater();
                if (!profileOk) {
                    (*tryEndpoint)(index + 1);
                    return;
                }
                QUrl channelsUrl(endpoint);
                QUrlQuery channelsQuery;
                channelsQuery.addQueryItem("type", "itv");
                channelsQuery.addQueryItem("action", "get_all_channels");
                channelsQuery.addQueryItem("JsHttpRequest", "1-xml");
                channelsUrl.setQuery(channelsQuery);
                QNetworkRequest channelsRequest(channelsUrl);
                channelsRequest.setHeader(QNetworkRequest::UserAgentHeader, userAgent);
                channelsRequest.setRawHeader("X-User-Agent", "Model: MAG250; Link: WiFi");
                channelsRequest.setRawHeader("Cookie", QString("mac=%1; stb_lang=en; timezone=Europe/Dublin").arg(mac).toUtf8());
                channelsRequest.setRawHeader("Referer", portal.toUtf8());
                channelsRequest.setRawHeader("Authorization", QString("Bearer %1").arg(token).toUtf8());
                channelsRequest.setTransferTimeout(60000);
                status_->setText("Stalker authenticated. Loading channel list…");
                auto *channelsReply = network_->get(channelsRequest);
                connect(channelsReply, &QNetworkReply::finished, this, [this, channelsReply, portal, mac, endpoint, token, tryEndpoint, index]() {
                    const QByteArray channelsPayload = channelsReply->readAll();
                    const bool channelsOk = channelsReply->error() == QNetworkReply::NoError;
                    channelsReply->deleteLater();
                    const auto doc = QJsonDocument::fromJson(channelsPayload);
                    const QJsonArray data = doc.object().value("js").toObject().value("data").toArray();
                    QVector<Channel> loaded;
                    for (const auto &value : data) {
                        const auto item = value.toObject();
                        const QString command = item.value("cmd").toString();
                        if (command.isEmpty()) continue;
                        Channel channel;
                        channel.name = item.value("name").toString("Unnamed channel");
                        channel.group = item.value("tv_genre_id").toVariant().toString();
                        if (channel.group.isEmpty()) channel.group = "Stalker";
                        channel.logo = item.value("logo").toString();
                        channel.epgId = item.value("xmltv_id").toString();
                        channel.isStalker = true;
                        channel.stalkerCommand = command;
                        loaded.push_back(channel);
                    }
                    if (!channelsOk || loaded.isEmpty()) {
                        (*tryEndpoint)(index + 1);
                        return;
                    }
                    stalkerPortal_ = portal;
                    stalkerMac_ = mac;
                    stalkerEndpoint_ = endpoint;
                    stalkerToken_ = token;
                    loadPlaylist(loaded, "Stalker · " + QUrl(portal).host());
                    SavedPlaylistManager::remember("stalker", "Stalker · " + QUrl(portal).host(), portal);
                    status_->setText(QString("Loaded %1 Stalker channels. Stream links are requested when you play a channel.").arg(loaded.size()));
                });
            });
        });
    };
    (*tryEndpoint)(0);
}


void MainWindow::loadPlaylist(const QVector<Channel> &loaded, const QString &name) {
    if (loaded.isEmpty()) {
        QMessageBox::warning(this, "Empty playlist", "No valid channels were found in this playlist.");
        return;
    }
    channels_ = loaded;
    playlistName_ = name;
    playlistLabel_->setText(playlistName_);
    groups_->clear();
    groups_->addItems({"All channels", "Favorites", "Recent"});
    QStringList groupNames;
    for (const auto &channel : channels_)
        if (!channel.group.isEmpty() && !groupNames.contains(channel.group)) groupNames << channel.group;
    groups_->addItems(groupNames);

    guide_->setRowCount(channels_.size());
    for (int i = 0; i < channels_.size(); ++i) {
        const auto &channel = channels_[i];
        auto *nameItem = new QTableWidgetItem(channel.name);
        nameItem->setData(Qt::UserRole, channel.group);
        nameItem->setData(Qt::UserRole + 1, channelKey(channel));
        if (!channel.logo.isEmpty()) nameItem->setToolTip("Logo: " + channel.logo);
        guide_->setItem(i, 0, nameItem);
        refreshChannelRow(i);
        auto *now = new QTableWidgetItem("Programme information unavailable");
        now->setForeground(QColor("#8da2c0"));
        guide_->setItem(i, 1, now);
        auto *next = new QTableWidgetItem("—");
        next->setForeground(QColor("#8da2c0"));
        guide_->setItem(i, 2, next);
    }
    groups_->setCurrentRow(0);
    updateGuideDisplay();
    status_->setText(QString("Loaded %1 channels from %2").arg(channels_.size()).arg(playlistName_));
    nowTitle_->setText("Choose a channel");
}


void MainWindow::askForEpgUrl() {
    bool accepted = false;
    const QString address = QInputDialog::getText(this, "TV guide", "Optional XMLTV / EPG URL (leave blank to skip):",
                                                   QLineEdit::Normal, epgUrl_, &accepted);
    if (!accepted || address.trimmed().isEmpty()) return;
    const QUrl url(address.trimmed());
    if (!url.isValid() || (url.scheme() != "http" && url.scheme() != "https") || url.host().isEmpty()) {
        QMessageBox::warning(this, "Invalid EPG URL", "Enter a valid HTTP or HTTPS XMLTV address.");
        return;
    }
    loadEpgFromUrl(url.toString());
}

void MainWindow::loadEpgFromUrl(const QString &address) {
    const QUrl url(address);
    if (!url.isValid() || url.host().isEmpty()) return;
    epgUrl_ = address;
    QSettings settings;
    const QUrlQuery epgQuery(url);
    const bool containsCredentials = epgQuery.hasQueryItem("password") ||
        epgQuery.hasQueryItem("token") || epgQuery.hasQueryItem("api_key");
    if (containsCredentials) settings.remove("desktop/epgUrl");
    else settings.setValue("desktop/epgUrl", epgUrl_);
    QNetworkRequest request(url);
    request.setHeader(QNetworkRequest::UserAgentHeader, "Tiviate Desktop");
    request.setRawHeader("Accept-Encoding", "gzip, deflate");
    request.setTransferTimeout(60000);
    status_->setText("Downloading XMLTV programme guide…");
    auto *reply = network_->get(request);
    connect(reply, &QNetworkReply::finished, this, [this, reply]() {
        const auto networkError = reply->error();
        const QString errorText = reply->errorString();
        const QByteArray payload = reply->readAll();
        reply->deleteLater();
        if (networkError != QNetworkReply::NoError) {
            status_->setText("TV guide download failed.");
            QMessageBox::warning(this, "TV guide download failed", errorText);
            return;
        }
        parseEpg(payload);
    });
}

void MainWindow::parseEpg(const QByteArray &payload) {
    QXmlStreamReader xml(payload);
    QHash<QString, QVector<EpgProgramme>> parsed;
    QHash<QString, QStringList> aliases;
    const QRegularExpression datePattern("^(\\d{14})(?:\\s*([+-])(\\d{2})(\\d{2}))?");
    auto parseTime = [&datePattern](const QString &text) -> qint64 {
        const auto match = datePattern.match(text.trimmed());
        if (!match.hasMatch()) return 0;
        QDateTime value = QDateTime::fromString(match.captured(1), "yyyyMMddHHmmss");
        if (!value.isValid()) return 0;
        value.setTimeSpec(Qt::UTC);
        if (!match.captured(2).isEmpty()) {
            const int offset = (match.captured(3).toInt() * 60 + match.captured(4).toInt()) * 60;
            value = value.addSecs(match.captured(2) == "+" ? -offset : offset);
        }
        return value.toMSecsSinceEpoch();
    };

    while (!xml.atEnd()) {
        xml.readNext();
        if (!xml.isStartElement()) continue;
        if (xml.name() == QStringLiteral("channel")) {
            const QString id = xml.attributes().value("id").toString().trimmed();
            QStringList names;
            while (xml.readNextStartElement()) {
                if (xml.name() == QStringLiteral("display-name")) {
                    const QString name = xml.readElementText().trimmed();
                    if (!name.isEmpty() && !names.contains(name, Qt::CaseInsensitive)) names << name;
                } else {
                    xml.skipCurrentElement();
                }
            }
            if (!id.isEmpty()) aliases.insert(id, names);
            continue;
        }
        if (xml.name() != QStringLiteral("programme")) continue;

        const auto attributes = xml.attributes();
        const QString channelId = attributes.value("channel").toString().trimmed();
        const qint64 start = parseTime(attributes.value("start").toString());
        qint64 stop = parseTime(attributes.value("stop").toString());
        QString title;
        QString subtitle;
        QString description;
        QStringList categories;
        while (xml.readNextStartElement()) {
            if (xml.name() == QStringLiteral("title") && title.isEmpty())
                title = xml.readElementText().trimmed();
            else if (xml.name() == QStringLiteral("sub-title") && subtitle.isEmpty())
                subtitle = xml.readElementText().trimmed();
            else if (xml.name() == QStringLiteral("desc") && description.isEmpty())
                description = xml.readElementText().trimmed();
            else if (xml.name() == QStringLiteral("category")) {
                const QString category = xml.readElementText().trimmed();
                if (!category.isEmpty()) categories << category;
            } else {
                xml.skipCurrentElement();
            }
        }
        if (stop <= start && start > 0) stop = start + 3600000;
        if (!channelId.isEmpty() && start > 0 && stop > start && !title.isEmpty())
            parsed[channelId].push_back({start, stop, title, subtitle, description, categories.join(", ")});
    }
    if (xml.hasError()) {
        QMessageBox::warning(this, "Invalid TV guide", "The XMLTV file could not be fully parsed: " + xml.errorString());
        return;
    }
    for (auto it = parsed.begin(); it != parsed.end(); ++it)
        std::sort(it.value().begin(), it.value().end(),
                  [](const EpgProgramme &a, const EpgProgramme &b) { return a.startUtcMs < b.startUtcMs; });
    epgPrograms_ = parsed;
    epgChannelAliases_ = aliases;
    updateGuideDisplay();
    int total = 0;
    for (auto it = epgPrograms_.cbegin(); it != epgPrograms_.cend(); ++it) total += it.value().size();
    status_->setText(QString("TV guide loaded: %1 channels, %2 programmes.").arg(epgPrograms_.size()).arg(total));
}

void MainWindow::updateGuideDisplay() {
    const qint64 now = QDateTime::currentDateTimeUtc().toMSecsSinceEpoch();
    for (int row = 0; row < channels_.size() && row < guide_->rowCount(); ++row) {
        const auto &channel = channels_.at(row);
        QVector<EpgProgramme> programmes = epgPrograms_.value(channel.epgId);
        if (programmes.isEmpty() && !channel.epgId.isEmpty()) {
            for (auto it = epgPrograms_.cbegin(); it != epgPrograms_.cend(); ++it) {
                if (it.key().compare(channel.epgId, Qt::CaseInsensitive) == 0) {
                    programmes = it.value();
                    break;
                }
            }
        }
        if (programmes.isEmpty()) {
            for (auto it = epgChannelAliases_.cbegin(); it != epgChannelAliases_.cend(); ++it) {
                const bool aliasMatch = std::any_of(it.value().cbegin(), it.value().cend(),
                    [&channel](const QString &alias) { return alias.compare(channel.name, Qt::CaseInsensitive) == 0; });
                if (aliasMatch) { programmes = epgPrograms_.value(it.key()); break; }
            }
        }
        QString nowText = "Programme information unavailable";
        QString nextText = "—";
        for (int i = 0; i < programmes.size(); ++i) {
            const auto &programme = programmes.at(i);
            if (programme.startUtcMs <= now && programme.stopUtcMs > now) {
                nowText = programme.title;
                if (i + 1 < programmes.size()) nextText = programmes.at(i + 1).title;
                break;
            }
            if (programme.startUtcMs > now) {
                nextText = programme.title;
                break;
            }
        }
        if (guide_->item(row, 1)) guide_->item(row, 1)->setText(nowText);
        if (guide_->item(row, 2)) guide_->item(row, 2)->setText(nextText);
    }
}


void MainWindow::filterGroup(int row) {
    const QString group = row >= 3 && groups_->item(row) ? groups_->item(row)->text() : QString();
    for (int i = 0; i < guide_->rowCount(); ++i) {
        const QString key = channelKey(channels_.value(i));
        const QString channelGroup = guide_->item(i, 0)->data(Qt::UserRole).toString();
        bool visible = true;
        if (row == 1) visible = favoriteIds_.contains(key);
        else if (row == 2) visible = recentIds_.contains(key);
        else if (row >= 3) visible = channelGroup == group;
        guide_->setRowHidden(i, !visible);
    }
}

QString MainWindow::channelKey(const Channel &channel) const {
    return channel.isStalker ? QStringLiteral("stalker:") + channel.stalkerCommand
                             : QStringLiteral("url:") + channel.url;
}

void MainWindow::loadPersonalLists() {
    QSettings settings;
    favoriteIds_ = settings.value("personal/favorites").toStringList();
    recentIds_ = settings.value("personal/recent").toStringList();
}

void MainWindow::savePersonalLists() const {
    QSettings settings;
    settings.setValue("personal/favorites", favoriteIds_);
    settings.setValue("personal/recent", recentIds_);
    settings.sync();
}

void MainWindow::refreshChannelRow(int row) {
    if (row < 0 || row >= channels_.size() || !guide_->item(row, 0)) return;
    auto *item = guide_->item(row, 0);
    const bool favorite = favoriteIds_.contains(channelKey(channels_.at(row)));
    item->setText((favorite ? QStringLiteral("★  ") : QString()) + channels_.at(row).name);
    item->setToolTip(favorite ? "Favourite channel" : channels_.at(row).name);
}

void MainWindow::toggleFavorite(int row) {
    if (row < 0 || row >= channels_.size()) return;
    const QString key = channelKey(channels_.at(row));
    if (favoriteIds_.contains(key)) favoriteIds_.removeAll(key);
    else favoriteIds_.prepend(key);
    savePersonalLists();
    refreshChannelRow(row);
    if (groups_->currentRow() == 1) filterGroup(1);
    status_->setText(favoriteIds_.contains(key) ? "Added to favourites." : "Removed from favourites.");
}
void MainWindow::playSelected(int row) {
    if(row<0 || row>=channels_.size()) return;
    const auto &channel=channels_.at(row);
    const QString key = channelKey(channel);
    recentIds_.removeAll(key);
    recentIds_.prepend(key);
    while (recentIds_.size() > 100) recentIds_.removeLast();
    savePersonalLists();
    if (groups_->currentRow() == 2) filterGroup(2);
    nowTitle_->setText(channel.name);
    if (channel.isStalker) {
        playResolvedStalker(channel.stalkerCommand, row);
        return;
    }
    if (vlc_ && vlc_->available()) {
        player_->stop();
        vlcActive_ = vlc_->play(channel.url);
        vlcPaused_ = false;
        if (playPauseButton_) playPauseButton_->setText(vlcActive_ ? "Ⅱ  Pause" : "▶  Play");
        if (!vlcActive_) status_->setText("libVLC playback failed: " + vlc_->errorString());
        else status_->setText("Opening with libVLC: " + channel.name);
    } else {
        player_->setSource(QUrl(channel.url)); player_->play();
        status_->setText("Opening: "+channel.name);
    }
}

void MainWindow::playResolvedStalker(const QString &command, int row) {
    QUrl url(stalkerEndpoint_);
    QUrlQuery query;
    query.addQueryItem("type", "itv");
    query.addQueryItem("action", "create_link");
    query.addQueryItem("cmd", command);
    query.addQueryItem("series", "");
    query.addQueryItem("forced_storage", "undefined");
    query.addQueryItem("disable_ad", "0");
    query.addQueryItem("download", "0");
    query.addQueryItem("JsHttpRequest", "1-xml");
    url.setQuery(query);
    QNetworkRequest request(url);
    request.setHeader(QNetworkRequest::UserAgentHeader,
        "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3");
    request.setRawHeader("X-User-Agent", "Model: MAG250; Link: WiFi");
    request.setRawHeader("Cookie", QString("mac=%1; stb_lang=en; timezone=Europe/Dublin").arg(stalkerMac_).toUtf8());
    request.setRawHeader("Referer", stalkerPortal_.toUtf8());
    request.setRawHeader("Authorization", QString("Bearer %1").arg(stalkerToken_).toUtf8());
    request.setTransferTimeout(30000);
    status_->setText("Requesting a fresh Stalker stream link…");
    auto *reply = network_->get(request);
    connect(reply, &QNetworkReply::finished, this, [this, reply, row, command]() {
        const QByteArray payload = reply->readAll();
        const bool ok = reply->error() == QNetworkReply::NoError;
        const QString errorText = reply->errorString();
        reply->deleteLater();
        QString stream;
        if (ok) {
            const auto doc = QJsonDocument::fromJson(payload);
            QString returnedCommand = doc.object().value("js").toObject().value("cmd").toString();
            auto matches = QRegularExpression("(https?|rtsp|rtmp)://[^\\s]+").globalMatch(returnedCommand);
            while (matches.hasNext()) stream = matches.next().captured(0);
        }
        if (stream.isEmpty()) {
            auto matches = QRegularExpression("(https?|rtsp|rtmp)://[^\\s]+").globalMatch(command);
            while (matches.hasNext()) stream = matches.next().captured(0);
        }
        if (stream.isEmpty()) {
            status_->setText("Stalker did not return a playable stream link.");
            QMessageBox::warning(this, "Playback link unavailable", ok ? "The portal did not return a playable URL." : errorText);
            return;
        }
        if (vlc_ && vlc_->available()) {
            player_->stop();
            vlcActive_ = vlc_->play(stream);
            vlcPaused_ = false;
            if (playPauseButton_) playPauseButton_->setText(vlcActive_ ? "Ⅱ  Pause" : "▶  Play");
            status_->setText(vlcActive_ ? "Opening with libVLC: " + channels_.value(row).name
                                        : "libVLC playback failed: " + vlc_->errorString());
        } else {
            player_->setSource(QUrl(stream));
            player_->play();
            status_->setText("Opening: " + channels_.value(row).name);
        }
    });
}
