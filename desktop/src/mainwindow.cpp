#include "mainwindow.h"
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
    titleRow->addWidget(title); titleRow->addStretch(); titleRow->addWidget(search);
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

    // Network playlist requests are bounded by a transfer timeout below.
    network_ = new QNetworkAccessManager(this);
    player_ = new QMediaPlayer(this);
    audio_ = new QAudioOutput(this);
    player_->setAudioOutput(audio_);
    player_->setVideoOutput(video_);

    connect(import,&QPushButton::clicked,this,&MainWindow::importPlaylist);
    connect(guide_,&QTableWidget::cellDoubleClicked,this,[this](int row,int){playSelected(row);});
    connect(guide_,&QTableWidget::itemSelectionChanged,this,[this]{const int row=guide_->currentRow(); if(row>=0) nowTitle_->setText(channels_.value(row).name);});
    connect(search,&QLineEdit::textChanged,this,[this](const QString &text){
        for(int row=0;row<guide_->rowCount();++row) {
            const bool match=guide_->item(row,0)->text().contains(text,Qt::CaseInsensitive) ||
                guide_->item(row,0)->data(Qt::UserRole).toString().contains(text,Qt::CaseInsensitive);
            guide_->setRowHidden(row,!match);
        }
    });
    connect(groups_,&QListWidget::currentRowChanged,this,[this](int row){filterGroup(row);});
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
    const QStringList sources = {"Local M3U/M3U8 file", "M3U/M3U8 URL", "Xtream Codes"};
    bool accepted = false;
    const QString source = QInputDialog::getItem(this, "Add playlist", "Playlist source:", sources, 0, false, &accepted);
    if (!accepted) return;

    if (source == sources[2]) {
        importXtream();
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

    status_->setText("Downloading playlist…");
    QNetworkRequest request(url);
    request.setHeader(QNetworkRequest::UserAgentHeader, "Tiviate Desktop");
    request.setTransferTimeout(30000);
    auto *reply = network_->get(request);
    connect(reply, &QNetworkReply::finished, this, [this, reply, url]() {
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
    });
}


void MainWindow::importXtream() {
    bool accepted = false;
    QString rawServer = QInputDialog::getText(this, "Xtream Codes", "Server URL (host and optional port):",
                                               QLineEdit::Normal, "http://", &accepted);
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
    const QString username = QInputDialog::getText(this, "Xtream Codes", "Username:", QLineEdit::Normal, QString(), &accepted);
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
            channel.url = QString("%1/live/%2/%3/%4.%5").arg(server, encodedUser, encodedPassword)
                          .arg(id).arg(extension);
            loaded.push_back(channel);
        }
        if (loaded.isEmpty()) {
            QMessageBox::warning(this, "No live channels", "The Xtream account did not return any valid live channels.");
            return;
        }
        loadPlaylist(loaded, "Xtream · " + server);
        status_->setText(QString("Loaded %1 live channels from Xtream.").arg(loaded.size()));
    });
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
        if (!channel.logo.isEmpty()) nameItem->setToolTip("Logo: " + channel.logo);
        guide_->setItem(i, 0, nameItem);
        auto *now = new QTableWidgetItem("Programme information unavailable");
        now->setForeground(QColor("#8da2c0"));
        guide_->setItem(i, 1, now);
        auto *next = new QTableWidgetItem("—");
        next->setForeground(QColor("#8da2c0"));
        guide_->setItem(i, 2, next);
    }
    groups_->setCurrentRow(0);
    status_->setText(QString("Loaded %1 channels from %2").arg(channels_.size()).arg(playlistName_));
    nowTitle_->setText("Choose a channel");
}

void MainWindow::filterGroup(int row) {
    const QString group=row>=3 ? groups_->item(row)->text() : QString();
    for(int i=0;i<guide_->rowCount();++i){
        const QString channelGroup=guide_->item(i,0)->data(Qt::UserRole).toString();
        guide_->setRowHidden(i,row>=3 && channelGroup!=group);
    }
}
void MainWindow::playSelected(int row) {
    if(row<0 || row>=channels_.size()) return;
    const auto &channel=channels_.at(row);
    player_->setSource(QUrl(channel.url)); player_->play();
    nowTitle_->setText(channel.name);
    status_->setText("Opening: "+channel.name);
}
