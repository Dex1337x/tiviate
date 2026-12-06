#include "mainwindow.h"
#include <QDateTime>
#include <QFileDialog>
#include <QFileInfo>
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
#include <QInputDialog>
#include <QMenu>
#include <QNetworkAccessManager>
#include <QNetworkReply>
#include <QNetworkRequest>
#include <QTemporaryFile>
#include <QSettings>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QUrlQuery>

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
    setStyleSheet(STYLE);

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
    auto *importMenu = new QMenu(import);
    auto *importFile = importMenu->addAction("From a file…");
    auto *importUrl = importMenu->addAction("From a playlist URL…");
    auto *importXtream = importMenu->addAction("From an Xtream Codes account…");
    import->setMenu(importMenu);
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
        auto *b = new QToolButton(rail); b->setText(navItems[i]); b->setToolTip(navTips[i]); b->setFixedSize(58,52);
        b->setStyleSheet(i==0 ? "QToolButton{background:#123342;color:#16d9e3;font-size:21px;}" : "QToolButton{font-size:21px;}");
        railLayout->addWidget(b);
        if(i==0) b->setChecked(true);
        if(i==0) connect(b,&QToolButton::clicked,this,[this]{status_->setText("Live TV guide");});
        else connect(b,&QToolButton::clicked,this,[this,tip=navTips[i]]{status_->setText(tip+" is part of the desktop roadmap.");});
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
    auto *search = new QLineEdit(content); search->setPlaceholderText("Search channels…"); search->setMaximumWidth(280);
    favoriteButton_ = new QPushButton("☆ Favorite", content);
    favoriteButton_->setToolTip("Add or remove the selected channel from Favorites");
    titleRow->addWidget(title); titleRow->addStretch(); titleRow->addWidget(search); titleRow->addWidget(favoriteButton_);
    contentLayout->addLayout(titleRow);

    auto *split = new QSplitter(Qt::Vertical,content);
    auto *preview = new QFrame(content);
    auto *previewLayout = new QHBoxLayout(preview); previewLayout->setContentsMargins(0,0,0,0); previewLayout->setSpacing(16);
    video_ = new QVideoWidget(preview); video_->setMinimumHeight(190); video_->setMaximumHeight(270);
    auto *nowPanel = new QFrame(preview); nowPanel->setStyleSheet("QFrame{background:#0b1220;border:1px solid #1e2a44;border-radius:12px;}");
    auto *nowLayout = new QVBoxLayout(nowPanel); nowLayout->setContentsMargins(18,16,18,16);
    auto *live = new QLabel("●  NOW PLAYING",nowPanel); live->setStyleSheet("color:#3ddc84;font-weight:700;");
    nowTitle_ = new QLabel("Choose a channel",nowPanel); nowTitle_->setStyleSheet("font-size:22px;font-weight:700;");
    nowTitle_->setWordWrap(true);
    auto *hint = new QLabel("Select a channel in the guide to start watching.",nowPanel); hint->setObjectName("muted"); hint->setWordWrap(true);
    nowLayout->addWidget(live); nowLayout->addSpacing(8); nowLayout->addWidget(nowTitle_); nowLayout->addWidget(hint); nowLayout->addStretch();
    previewLayout->addWidget(video_,2); previewLayout->addWidget(nowPanel,1);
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

    player_ = new QMediaPlayer(this);
    audio_ = new QAudioOutput(this);
    player_->setAudioOutput(audio_);
    player_->setVideoOutput(video_);

    connect(importFile,&QAction::triggered,this,&MainWindow::importPlaylist);
    connect(importUrl,&QAction::triggered,this,&MainWindow::importPlaylistUrl);
    connect(importXtream,&QAction::triggered,this,&MainWindow::importXtreamPlaylist);
    network_ = new QNetworkAccessManager(this);
    connect(guide_,&QTableWidget::cellClicked,this,[this](int row,int){playSelected(row);});
    connect(guide_,&QTableWidget::itemSelectionChanged,this,[this]{const int row=guide_->currentRow(); if(row>=0) nowTitle_->setText(channels_.value(row).name); updateFavoriteButton();});
    connect(favoriteButton_,&QPushButton::clicked,this,&MainWindow::toggleFavorite);
    connect(search,&QLineEdit::textChanged,this,[this](const QString &text){searchQuery_=text; applyFilters();});
    connect(groups_,&QListWidget::currentRowChanged,this,[this](int row){filterGroup(row);});
    QSettings settings("Tiviate","TiviateDesktop");
    favoriteUrls_=settings.value("favorites").toStringList();
    recentUrls_=settings.value("recent").toStringList();
    connect(player_,&QMediaPlayer::errorOccurred,this,[this](QMediaPlayer::Error,const QString &message){status_->setText("Playback error: "+message);});
    connect(player_,&QMediaPlayer::mediaStatusChanged,this,[this](QMediaPlayer::MediaStatus state){
        if(state==QMediaPlayer::LoadedMedia || state==QMediaPlayer::BufferedMedia) status_->setText("Stream loaded.");
    });
    auto *timer=new QTimer(this);
    connect(timer,&QTimer::timeout,this,[this]{clock_->setText(QDateTime::currentDateTime().toString("ddd, d MMM  •  HH:mm"));});
    timer->start(1000);
    clock_->setText(QDateTime::currentDateTime().toString("ddd, d MMM  •  HH:mm"));
}
void MainWindow::importPlaylist() {
    const QString path=QFileDialog::getOpenFileName(this,"Add playlist",QString(),"M3U playlists (*.m3u *.m3u8);;All files (*)");
    if(path.isEmpty()) return;
    QString error;
    auto loaded=M3uPlaylist::load(path,&error);
    if(!error.isEmpty()){QMessageBox::critical(this,"Playlist error",error);return;}
    applyPlaylist(loaded,QFileInfo(path).fileName());
}
void MainWindow::importPlaylistUrl() {
    bool accepted=false;
    const QString text=QInputDialog::getText(this,"Add playlist from URL","M3U/M3U8 playlist URL",QLineEdit::Normal,QString(),&accepted).trimmed();
    if(!accepted || text.isEmpty()) return;
    const QUrl url(text);
    if(!url.isValid() || (url.scheme()!=QStringLiteral("http") && url.scheme()!=QStringLiteral("https"))) {
        QMessageBox::warning(this,"Playlist URL","Enter a valid HTTP or HTTPS playlist URL.");
        return;
    }
    status_->setText("Downloading playlist…");
    auto *reply=network_->get(QNetworkRequest(url));
    connect(reply,&QNetworkReply::finished,this,[this,reply,url]{
        const QByteArray data=reply->readAll();
        const auto error=reply->error();
        const QString errorText=reply->errorString();
        reply->deleteLater();
        if(error!=QNetworkReply::NoError) {
            status_->setText("Playlist download failed.");
            QMessageBox::warning(this,"Playlist download",errorText);
            return;
        }
        QTemporaryFile temp;
        if(!temp.open() || temp.write(data)!=data.size() || !temp.flush()) {
            status_->setText("Could not read the downloaded playlist.");
            QMessageBox::warning(this,"Playlist error","The downloaded playlist could not be saved for parsing.");
            return;
        }
        QString parseError;
        auto loaded=M3uPlaylist::load(temp.fileName(),&parseError);
        if(!parseError.isEmpty() || loaded.isEmpty()) {
            status_->setText("The URL did not return a readable M3U playlist.");
            QMessageBox::warning(this,"Playlist error",parseError.isEmpty() ? "No channels were found in the playlist." : parseError);
            return;
        }
        for(auto &channel:loaded) {
            const QUrl stream(channel.url);
            if(stream.isRelative()) channel.url=url.resolved(stream).toString();
        }
        applyPlaylist(loaded,url.host());
    });
}
void MainWindow::importXtreamPlaylist() {
    bool accepted=false;
    const QString serverText=QInputDialog::getText(this,"Xtream Codes","Server URL (including port, if required)",QLineEdit::Normal,QString(),&accepted).trimmed();
    if(!accepted || serverText.isEmpty()) return;
    QUrl server(serverText);
    if(!server.isValid() || (server.scheme()!=QStringLiteral("http") && server.scheme()!=QStringLiteral("https")) || server.host().isEmpty()) {
        QMessageBox::warning(this,"Xtream Codes","Enter a valid HTTP or HTTPS server URL.");
        return;
    }
    const QString username=QInputDialog::getText(this,"Xtream Codes","Username",QLineEdit::Normal,QString(),&accepted).trimmed();
    if(!accepted || username.isEmpty()) return;
    const QString password=QInputDialog::getText(this,"Xtream Codes","Password",QLineEdit::Password,QString(),&accepted);
    if(!accepted || password.isEmpty()) return;

    QUrl apiUrl=server;
    QString apiPath=apiUrl.path();
    if(!apiPath.endsWith('/')) apiPath+='/';
    apiUrl.setPath(apiPath+QStringLiteral("player_api.php"));
    QUrlQuery query;
    query.addQueryItem(QStringLiteral("username"),username);
    query.addQueryItem(QStringLiteral("password"),password);
    query.addQueryItem(QStringLiteral("action"),QStringLiteral("get_live_streams"));
    apiUrl.setQuery(query);
    status_->setText("Loading live channels from your provider…");
    auto *reply=network_->get(QNetworkRequest(apiUrl));
    connect(reply,&QNetworkReply::finished,this,[this,reply,server,username,password]{
        const QByteArray data=reply->readAll();
        const auto networkError=reply->error();
        const QString errorText=reply->errorString();
        reply->deleteLater();
        if(networkError!=QNetworkReply::NoError) {
            status_->setText("Xtream Codes connection failed.");
            QMessageBox::warning(this,"Xtream Codes",errorText);
            return;
        }
        QJsonParseError parseError;
        const QJsonDocument document=QJsonDocument::fromJson(data,&parseError);
        if(parseError.error!=QJsonParseError::NoError || !document.isArray()) {
            status_->setText("The provider returned an unreadable channel list.");
            QMessageBox::warning(this,"Xtream Codes","The server did not return a valid live channel list. Check the URL and account details.");
            return;
        }
        QVector<Channel> loaded;
        const QJsonArray streams=document.array();
        loaded.reserve(streams.size());
        for(const auto &value:streams) {
            if(!value.isObject()) continue;
            const QJsonObject stream=value.toObject();
            const QString id=stream.value(QStringLiteral("stream_id")).toVariant().toString();
            const QString name=stream.value(QStringLiteral("name")).toString().trimmed();
            if(id.isEmpty() || name.isEmpty()) continue;
            QString extension=stream.value(QStringLiteral("container_extension")).toString().trimmed();
            if(extension.isEmpty()) extension=QStringLiteral("ts");
            QUrl streamUrl=server;
            QString streamPath=streamUrl.path();
            if(!streamPath.endsWith('/')) streamPath+='/';
            streamUrl.setPath(streamPath+QStringLiteral("live/%1/%2/%3.%4")
                .arg(QString::fromLatin1(QUrl::toPercentEncoding(username)),
                     QString::fromLatin1(QUrl::toPercentEncoding(password)),
                     id,
                     extension));
            streamUrl.setQuery(QString());
            Channel channel;
            channel.name=name;
            channel.url=streamUrl.toString(QUrl::FullyEncoded);
            channel.group=stream.value(QStringLiteral("category_name")).toString(QStringLiteral("Live TV"));
            channel.logo=stream.value(QStringLiteral("stream_icon")).toString();
            loaded.push_back(channel);
        }
        if(loaded.isEmpty()) {
            status_->setText("No live channels were returned.");
            QMessageBox::information(this,"Xtream Codes","The account returned no live channels.");
            return;
        }
        applyPlaylist(loaded,server.host()+" · "+username);
    });
}
void MainWindow::applyPlaylist(QVector<Channel> loaded,const QString &name) {
    channels_=std::move(loaded);
    playlistName_=name;
    groups_->clear(); groups_->addItems({"All channels","Favorites","Recent"});
    QStringList groupNames;
    for(const auto &channel:channels_) if(!channel.group.isEmpty() && !groupNames.contains(channel.group)) groupNames<<channel.group;
    groups_->addItems(groupNames);
    guide_->setRowCount(channels_.size());
    for(int i=0;i<channels_.size();++i){
        const auto &c=channels_[i];
        auto *name=new QTableWidgetItem(c.name);
        name->setData(Qt::UserRole,c.group);
        if(!c.logo.isEmpty()) name->setToolTip("Logo: "+c.logo);
        guide_->setItem(i,0,name);
        auto *now=new QTableWidgetItem("Programme information unavailable");
        now->setForeground(QColor("#8da2c0"));
        guide_->setItem(i,1,now);
        auto *next=new QTableWidgetItem("—");
        next->setForeground(QColor("#8da2c0"));
        guide_->setItem(i,2,next);
    }
    if(playlistLabel_) playlistLabel_->setText(QString("Loaded: %1").arg(playlistName_));
    status_->setText(QString("Loaded %1 channels from %2").arg(channels_.size()).arg(playlistName_));
    nowTitle_->setText("Choose a channel");
    applyFilters();
}
void MainWindow::filterGroup(int) { applyFilters(); }
void MainWindow::applyFilters() {
    const int selectedGroup=groups_->currentRow();
    const QString group=selectedGroup>=3 && groups_->item(selectedGroup) ? groups_->item(selectedGroup)->text() : QString();
    for(int i=0;i<guide_->rowCount();++i){
        if(i>=channels_.size()) { guide_->setRowHidden(i,true); continue; }
        const Channel &channel=channels_.at(i);
        const QString name=guide_->item(i,0)->text();
        const QString channelGroup=guide_->item(i,0)->data(Qt::UserRole).toString();
        bool groupMatch=true;
        if(selectedGroup==1) groupMatch=favoriteUrls_.contains(channel.url);
        else if(selectedGroup==2) groupMatch=recentUrls_.contains(channel.url);
        else if(selectedGroup>=3) groupMatch=channelGroup==group;
        const bool searchMatch=searchQuery_.isEmpty() || name.contains(searchQuery_,Qt::CaseInsensitive) || channelGroup.contains(searchQuery_,Qt::CaseInsensitive);
        guide_->setRowHidden(i,!(groupMatch && searchMatch));
    }
}
void MainWindow::toggleFavorite() {
    const int row=guide_->currentRow();
    if(row<0 || row>=channels_.size()) return;
    const QString url=channels_.at(row).url;
    if(favoriteUrls_.contains(url)) favoriteUrls_.removeAll(url); else favoriteUrls_.append(url);
    QSettings("Tiviate","TiviateDesktop").setValue("favorites",favoriteUrls_);
    updateFavoriteButton();
    applyFilters();
}
void MainWindow::updateFavoriteButton() {
    if(!favoriteButton_) return;
    const int row=guide_->currentRow();
    const bool saved=row>=0 && row<channels_.size() && favoriteUrls_.contains(channels_.at(row).url);
    favoriteButton_->setText(saved ? "★ Favorited" : "☆ Favorite");
}
void MainWindow::playSelected(int row) {
    if(row<0 || row>=channels_.size()) return;
    const auto &channel=channels_.at(row);
    player_->setSource(QUrl(channel.url)); player_->play();
    recentUrls_.removeAll(channel.url);
    recentUrls_.prepend(channel.url);
    while(recentUrls_.size()>50) recentUrls_.removeLast();
    QSettings("Tiviate","TiviateDesktop").setValue("recent",recentUrls_);
    nowTitle_->setText(channel.name);
    status_->setText("Opening: "+channel.name);
}
