#include "savedplaylistmanager.h"

#include <QFileDialog>
#include <QFileInfo>
#include <QUrl>
#include <QUrlQuery>
#include <QRegularExpression>
#include <QLineEdit>
#include <QInputDialog>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QListWidget>
#include <QMessageBox>
#include <QPushButton>
#include <QSettings>
#include <QHBoxLayout>
#include <QVBoxLayout>

namespace {
QJsonArray savedSources() {
    QSettings settings;
    const QByteArray bytes = settings.value("desktop/savedPlaylists").toByteArray();
    const auto doc = QJsonDocument::fromJson(bytes);
    return doc.isArray() ? doc.array() : QJsonArray{};
}
void writeSources(const QJsonArray &sources) {
    QSettings settings;
    settings.setValue("desktop/savedPlaylists", QJsonDocument(sources).toJson(QJsonDocument::Compact));
    settings.sync();
}
}

SavedPlaylistManager::SavedPlaylistManager(std::function<void(const QJsonObject &)> onLoad, QWidget *parent)
    : QDialog(parent), onLoad_(std::move(onLoad)) {
    setWindowTitle("Manage saved playlists");
    resize(620, 440);
    auto *layout = new QVBoxLayout(this);
    list_ = new QListWidget(this);
    list_->setSelectionMode(QAbstractItemView::SingleSelection);
    layout->addWidget(list_, 1);
    auto *actions = new QHBoxLayout;
    auto *addFileButton = new QPushButton("Add local file", this);
    auto *addUrlButton = new QPushButton("Add URL", this);
    auto *loadButton = new QPushButton("Load", this);
    auto *removeButton = new QPushButton("Remove", this);
    auto *closeButton = new QPushButton("Close", this);
    actions->addWidget(addFileButton);
    actions->addWidget(addUrlButton);
    actions->addStretch();
    actions->addWidget(loadButton);
    actions->addWidget(removeButton);
    actions->addWidget(closeButton);
    layout->addLayout(actions);
    connect(addFileButton, &QPushButton::clicked, this, &SavedPlaylistManager::addFile);
    connect(addUrlButton, &QPushButton::clicked, this, &SavedPlaylistManager::addUrl);
    connect(loadButton, &QPushButton::clicked, this, &SavedPlaylistManager::loadSelected);
    connect(removeButton, &QPushButton::clicked, this, &SavedPlaylistManager::removeSelected);
    connect(closeButton, &QPushButton::clicked, this, &QDialog::accept);
    connect(list_, &QListWidget::itemDoubleClicked, this, [this] { loadSelected(); });
    reload();
}

void SavedPlaylistManager::remember(const QString &type, const QString &name,
                                    const QString &location, const QString &username) {
    if (type.isEmpty() || location.isEmpty()) return;
    if (type == "url") {
        const QUrl parsed(location);
        const QUrlQuery query(parsed);
        const QStringList sensitiveKeys = {"password", "pass", "token", "auth", "authorization", "key", "api_key"};
        for (const QString &key : sensitiveKeys)
            if (query.hasQueryItem(key)) return;
        if (!parsed.userName().isEmpty() || !parsed.password().isEmpty()) return;
    }
    QJsonArray sources = savedSources();
    for (int i = 0; i < sources.size(); ++i) {
        const auto item = sources.at(i).toObject();
        if (item.value("type").toString() == type &&
            item.value("location").toString() == location) {
            QJsonObject updated = item;
            updated.insert("name", name);
            updated.insert("username", username);
            sources.replace(i, updated);
            writeSources(sources);
            return;
        }
    }
    QJsonObject item;
    item.insert("type", type);
    item.insert("name", name);
    item.insert("location", location);
    item.insert("username", username);
    sources.append(item);
    writeSources(sources);
}

void SavedPlaylistManager::reload() {
    list_->clear();
    const QJsonArray sources = savedSources();
    for (const auto &value : sources) {
        const QJsonObject item = value.toObject();
        const QString type = item.value("type").toString();
        const QString name = item.value("name").toString();
        auto *entry = new QListWidgetItem(QString("%1   ·   %2").arg(name, type.toUpper()), list_);
        entry->setData(Qt::UserRole, QString::fromUtf8(QJsonDocument(item).toJson(QJsonDocument::Compact)));
    }
}

void SavedPlaylistManager::addFile() {
    const QString path = QFileDialog::getOpenFileName(this, "Save playlist", {},
        "M3U playlists (*.m3u *.m3u8);;All files (*)");
    if (path.isEmpty()) return;
    const QString name = QInputDialog::getText(this, "Playlist name", "Name:",
        QLineEdit::Normal, QFileInfo(path).completeBaseName());
    if (name.trimmed().isEmpty()) return;
    remember("file", name.trimmed(), path);
    reload();
}

void SavedPlaylistManager::addUrl() {
    const QString url = QInputDialog::getText(this, "Save playlist URL", "M3U/M3U8 URL:",
        QLineEdit::Normal, "https://");
    if (url.trimmed().isEmpty()) return;
    const QString name = QInputDialog::getText(this, "Playlist name", "Name:",
        QLineEdit::Normal, QUrl(url).host());
    if (name.trimmed().isEmpty()) return;
    const QUrl parsed(url.trimmed());
    const QUrlQuery query(parsed);
    const QStringList sensitiveKeys = {"password", "pass", "token", "auth", "authorization", "key", "api_key"};
    for (const QString &key : sensitiveKeys) {
        if (query.hasQueryItem(key) || !parsed.userName().isEmpty() || !parsed.password().isEmpty()) {
            QMessageBox::warning(this, "Cannot save URL",
                "This playlist URL contains credentials or an access token. It will not be saved to application settings.");
            return;
        }
    }
    remember("url", name.trimmed(), url.trimmed());
    reload();
}

void SavedPlaylistManager::removeSelected() {
    if (!list_->currentItem()) return;
    const QJsonObject selected = QJsonDocument::fromJson(list_->currentItem()->data(Qt::UserRole).toString().toUtf8()).object();
    QJsonArray sources = savedSources();
    QJsonArray kept;
    for (const auto &value : sources) {
        const auto item = value.toObject();
        if (item.value("type") != selected.value("type") ||
            item.value("location") != selected.value("location")) kept.append(item);
    }
    writeSources(kept);
    reload();
}

void SavedPlaylistManager::loadSelected() {
    if (!list_->currentItem()) return;
    if (onLoad_) onLoad_(QJsonDocument::fromJson(list_->currentItem()->data(Qt::UserRole).toString().toUtf8()).object());
    accept();
}
