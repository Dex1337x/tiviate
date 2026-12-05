#include "vodbrowser.h"

#include <QComboBox>
#include <QDialogButtonBox>
#include <QHeaderView>
#include <QHBoxLayout>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QLabel>
#include <QMessageBox>
#include <QNetworkReply>
#include <QNetworkRequest>
#include <QPushButton>
#include <QTabWidget>
#include <QTableWidget>
#include <QSignalBlocker>
#include <QVBoxLayout>
#include <QUrl>
#include <QUrlQuery>
#include <algorithm>
#include <utility>

namespace {
QString pathSegment(const QString &value) {
    return QString::fromLatin1(QUrl::toPercentEncoding(value));
}
QString objectText(const QJsonObject &object, const QString &key) {
    return object.value(key).toVariant().toString();
}
}

VodBrowser::VodBrowser(const QString &server, const QString &username, const QString &password,
                       std::function<void(const QString &)> playStream, QWidget *parent)
    : QDialog(parent), server_(server), username_(username), password_(password),
      network_(new QNetworkAccessManager(this)), playStream_(std::move(playStream)) {
    setWindowTitle(QStringLiteral("Tiviate · Movies & Series"));
    resize(1050, 700);
    auto *layout = new QVBoxLayout(this);
    auto *tabs = new QTabWidget(this);

    auto makePage = [this](bool isSeries) {
        auto *page = new QWidget(this);
        auto *box = new QVBoxLayout(page);
        auto *row = new QHBoxLayout;
        auto *category = new QComboBox(page);
        category->addItem(QStringLiteral("All categories"), QString());
        auto *refresh = new QPushButton(QStringLiteral("Refresh"), page);
        row->addWidget(new QLabel(QStringLiteral("Category:"), page));
        row->addWidget(category, 1);
        row->addWidget(refresh);
        auto *table = new QTableWidget(0, 3, page);
        table->setHorizontalHeaderLabels({QStringLiteral("TITLE"), QStringLiteral("YEAR / RATING"), QStringLiteral("CATEGORY")});
        table->horizontalHeader()->setSectionResizeMode(0, QHeaderView::Stretch);
        table->horizontalHeader()->setSectionResizeMode(1, QHeaderView::ResizeToContents);
        table->horizontalHeader()->setSectionResizeMode(2, QHeaderView::ResizeToContents);
        table->verticalHeader()->setVisible(false);
        table->setSelectionBehavior(QAbstractItemView::SelectRows);
        table->setEditTriggers(QAbstractItemView::NoEditTriggers);
        table->setSortingEnabled(true);
        box->addLayout(row);
        box->addWidget(table, 1);
        if (isSeries) { seriesCategory_ = category; series_ = table; }
        else { movieCategory_ = category; movies_ = table; }
        connect(category, &QComboBox::currentIndexChanged, this, [this, isSeries](int) { loadItems(isSeries); });
        connect(refresh, &QPushButton::clicked, this, [this, isSeries] { loadCategories(isSeries); });
        connect(table, &QTableWidget::cellDoubleClicked, this, [this, isSeries](int row, int) {
            QTableWidget *source = isSeries ? series_ : movies_;
            const QJsonObject item = QJsonDocument::fromJson(source->item(row, 0)->data(Qt::UserRole).toString().toUtf8()).object();
            if (isSeries) showSeriesDetails(item); else showMovieDetails(item);
        });
        return page;
    };
    tabs->addTab(makePage(false), QStringLiteral("Movies"));
    tabs->addTab(makePage(true), QStringLiteral("Series"));
    layout->addWidget(tabs, 1);
    status_ = new QLabel(QStringLiteral("Choose a category or refresh to load your library."), this);
    layout->addWidget(status_);
    auto *close = new QDialogButtonBox(QDialogButtonBox::Close, this);
    connect(close, &QDialogButtonBox::rejected, this, &QDialog::reject);
    layout->addWidget(close);
    loadCategories(false);
    loadCategories(true);
}

QString VodBrowser::apiUrl(const QString &action, const QString &id) const {
    QUrl url(server_ + QStringLiteral("/player_api.php"));
    QUrlQuery query;
    query.addQueryItem(QStringLiteral("username"), username_);
    query.addQueryItem(QStringLiteral("password"), password_);
    query.addQueryItem(QStringLiteral("action"), action);
    if (!id.isEmpty()) {
        query.addQueryItem(action == QStringLiteral("get_vod_info") ? QStringLiteral("vod_id") : QStringLiteral("series_id"), id);
    }
    url.setQuery(query);
    return url.toString(QUrl::FullyEncoded);
}

void VodBrowser::loadCategories(bool isSeries) {
    const QString action = isSeries ? QStringLiteral("get_series_categories") : QStringLiteral("get_vod_categories");
    QNetworkRequest request(QUrl(apiUrl(action)));
    request.setHeader(QNetworkRequest::UserAgentHeader, QStringLiteral("Tiviate Desktop"));
    request.setTransferTimeout(30000);
    auto *reply = network_->get(request);
    connect(reply, &QNetworkReply::finished, this, [this, reply, isSeries] {
        const auto error = reply->error();
        const QString message = reply->errorString();
        const auto doc = QJsonDocument::fromJson(reply->readAll());
        reply->deleteLater();
        if (error != QNetworkReply::NoError || !doc.isArray()) {
            showError(QStringLiteral("Could not load VOD categories: ") + message);
            return;
        }
        QComboBox *combo = isSeries ? seriesCategory_ : movieCategory_;
        const QSignalBlocker blocker(combo);
        combo->clear();
        combo->addItem(QStringLiteral("All categories"), QString());
        for (const auto &value : doc.array()) {
            const auto item = value.toObject();
            const QString id = objectText(item, QStringLiteral("category_id"));
            const QString name = item.value(QStringLiteral("category_name")).toString();
            if (!id.isEmpty() && !name.isEmpty()) combo->addItem(name, id);
        }
        loadItems(isSeries);
    });
}

void VodBrowser::loadItems(bool isSeries) {
    QComboBox *combo = isSeries ? seriesCategory_ : movieCategory_;
    QTableWidget *table = isSeries ? series_ : movies_;
    const QString action = isSeries ? QStringLiteral("get_series") : QStringLiteral("get_vod_streams");
    QUrl url(apiUrl(action));
    if (!combo->currentData().toString().isEmpty()) {
        QUrlQuery query(url);
        query.addQueryItem(QStringLiteral("category_id"), combo->currentData().toString());
        url.setQuery(query);
    }
    status_->setText(isSeries ? QStringLiteral("Loading series…") : QStringLiteral("Loading movies…"));
    QNetworkRequest request(url);
    request.setHeader(QNetworkRequest::UserAgentHeader, QStringLiteral("Tiviate Desktop"));
    request.setTransferTimeout(60000);
    auto *reply = network_->get(request);
    connect(reply, &QNetworkReply::finished, this, [this, reply, table, isSeries] {
        const auto error = reply->error();
        const QString message = reply->errorString();
        const auto doc = QJsonDocument::fromJson(reply->readAll());
        reply->deleteLater();
        if (error != QNetworkReply::NoError || !doc.isArray()) {
            showError(QStringLiteral("Could not load VOD library: ") + message);
            return;
        }
        table->setSortingEnabled(false);
        table->setRowCount(0);
        for (const auto &value : doc.array()) {
            const QJsonObject item = value.toObject();
            const QString id = objectText(item, isSeries ? QStringLiteral("series_id") : QStringLiteral("stream_id"));
            if (id.isEmpty()) continue;
            const int row = table->rowCount();
            table->insertRow(row);
            const QString title = item.value(QStringLiteral("name")).toString(id);
            auto *name = new QTableWidgetItem(title);
            name->setData(Qt::UserRole, QString::fromUtf8(QJsonDocument(item).toJson(QJsonDocument::Compact)));
            table->setItem(row, 0, name);
            const QString year = item.value(QStringLiteral("year")).toString();
            const QString rating = item.value(QStringLiteral("rating")).toVariant().toString();
            table->setItem(row, 1, new QTableWidgetItem(year + (year.isEmpty() || rating.isEmpty() ? QString() : QStringLiteral(" · ")) + rating));
            table->setItem(row, 2, new QTableWidgetItem(objectText(item, QStringLiteral("category_id"))));
        }
        table->setSortingEnabled(true);
        status_->setText(QStringLiteral("Loaded %1 %2. Double-click an item for details.")
                         .arg(table->rowCount()).arg(isSeries ? QStringLiteral("series") : QStringLiteral("movies")));
    });
}

void VodBrowser::showMovieDetails(const QJsonObject &movie) {
    const QString id = objectText(movie, QStringLiteral("stream_id"));
    QUrl url(apiUrl(QStringLiteral("get_vod_info"), id));
    QNetworkRequest request(url);
    request.setTransferTimeout(30000);
    auto *reply = network_->get(request);
    connect(reply, &QNetworkReply::finished, this, [this, reply, movie, id] {
        const auto doc = QJsonDocument::fromJson(reply->readAll());
        const bool ok = reply->error() == QNetworkReply::NoError;
        const QString error = reply->errorString();
        reply->deleteLater();
        if (!ok) { showError(QStringLiteral("Could not load movie details: ") + error); return; }
        const QJsonObject root = doc.object();
        const QJsonObject info = root.value(QStringLiteral("info")).toObject();
        QString text = movie.value(QStringLiteral("name")).toString();
        const QString plot = info.value(QStringLiteral("plot")).toString();
        const QString genre = info.value(QStringLiteral("genre")).toString();
        const QString cast = info.value(QStringLiteral("cast")).toString();
        const QString director = info.value(QStringLiteral("director")).toString();
        const QString year = info.value(QStringLiteral("releasedate")).toString().left(4);
        text += QStringLiteral("\n\n") + plot;
        if (!genre.isEmpty()) text += QStringLiteral("\n\nGenre: ") + genre;
        if (!year.isEmpty()) text += QStringLiteral("\nYear: ") + year;
        if (!director.isEmpty()) text += QStringLiteral("\nDirector: ") + director;
        if (!cast.isEmpty()) text += QStringLiteral("\nCast: ") + cast;
        const auto choice = QMessageBox::question(this, QStringLiteral("Movie details"), text + QStringLiteral("\n\nPlay this movie now?"));
        if (choice != QMessageBox::Yes) return;
        QString ext = movie.value(QStringLiteral("container_extension")).toString(QStringLiteral("mp4"));
        if (ext.isEmpty()) ext = QStringLiteral("mp4");
        const QString stream = server_ + QStringLiteral("/movie/") + pathSegment(username_) + QLatin1Char('/') +
            pathSegment(password_) + QLatin1Char('/') + id + QLatin1Char('.') + ext;
        if (playStream_) playStream_(stream);
    });
}

void VodBrowser::showSeriesDetails(const QJsonObject &series) {
    const QString id = objectText(series, QStringLiteral("series_id"));
    QNetworkRequest request(QUrl(apiUrl(QStringLiteral("get_series_info"), id)));
    request.setTransferTimeout(30000);
    auto *reply = network_->get(request);
    connect(reply, &QNetworkReply::finished, this, [this, reply, series, id] {
        const auto doc = QJsonDocument::fromJson(reply->readAll());
        const bool ok = reply->error() == QNetworkReply::NoError;
        const QString error = reply->errorString();
        reply->deleteLater();
        if (!ok || !doc.isObject()) { showError(QStringLiteral("Could not load series episodes: ") + error); return; }
        const QJsonObject root = doc.object();
        const QJsonObject info = root.value(QStringLiteral("info")).toObject();
        QDialog dialog(this);
        dialog.setWindowTitle(series.value(QStringLiteral("name")).toString());
        dialog.resize(780, 560);
        auto *layout = new QVBoxLayout(&dialog);
        const QString plot = info.value(QStringLiteral("plot")).toString();
        auto *description = new QLabel(plot, &dialog);
        description->setWordWrap(true);
        layout->addWidget(description);
        auto *table = new QTableWidget(0, 3, &dialog);
        table->setHorizontalHeaderLabels({QStringLiteral("SEASON"), QStringLiteral("EPISODE"), QStringLiteral("TITLE")});
        table->horizontalHeader()->setSectionResizeMode(2, QHeaderView::Stretch);
        table->setSelectionBehavior(QAbstractItemView::SelectRows);
        table->setEditTriggers(QAbstractItemView::NoEditTriggers);
        layout->addWidget(table, 1);
        auto appendEpisode = [table](int season, const QJsonObject &episode) {
            const int row = table->rowCount();
            table->insertRow(row);
            table->setItem(row, 0, new QTableWidgetItem(QString::number(season)));
            table->setItem(row, 1, new QTableWidgetItem(objectText(episode, QStringLiteral("episode_num"))));
            auto *title = new QTableWidgetItem(episode.value(QStringLiteral("title")).toString(QStringLiteral("Episode")));
            title->setData(Qt::UserRole, QString::fromUtf8(QJsonDocument(episode).toJson(QJsonDocument::Compact)));
            table->setItem(row, 2, title);
        };
        const QJsonValue episodesValue = root.value(QStringLiteral("episodes"));
        if (episodesValue.isObject()) {
            const QJsonObject seasons = episodesValue.toObject();
            for (auto seasonIt = seasons.begin(); seasonIt != seasons.end(); ++seasonIt)
                for (const auto &episodeValue : seasonIt.value().toArray())
                    appendEpisode(seasonIt.key().toInt(), episodeValue.toObject());
        } else if (episodesValue.isArray()) {
            int season = 1;
            for (const auto &seasonValue : episodesValue.toArray()) {
                for (const auto &episodeValue : seasonValue.toArray())
                    appendEpisode(season, episodeValue.toObject());
                ++season;
            }
        }
        connect(table, &QTableWidget::cellDoubleClicked, &dialog, [this, table, id](int row, int) {
            const QJsonObject episode = QJsonDocument::fromJson(table->item(row, 2)->data(Qt::UserRole).toString().toUtf8()).object();
            const QString episodeId = objectText(episode, QStringLiteral("id"));
            QString ext = episode.value(QStringLiteral("container_extension")).toString(QStringLiteral("mp4"));
            if (ext.isEmpty()) ext = QStringLiteral("mp4");
            const QString stream = server_ + QStringLiteral("/series/") + pathSegment(username_) + QLatin1Char('/') +
                pathSegment(password_) + QLatin1Char('/') + episodeId + QLatin1Char('.') + ext;
            if (playStream_) playStream_(stream);
        });
        auto *hint = new QLabel(QStringLiteral("Double-click an episode to play it."), &dialog);
        layout->addWidget(hint);
        dialog.exec();
    });
}

void VodBrowser::showError(const QString &message) {
    status_->setText(message);
    QMessageBox::warning(this, QStringLiteral("VOD"), message);
}
