#pragma once
#include "m3uplaylist.h"
#include "libvlcplayer.h"
#include "savedplaylistmanager.h"
#include <QMainWindow>
#include <QJsonObject>
#include <QMediaPlayer>
#include <QAudioOutput>
#include <QNetworkAccessManager>
#include <QHash>
#include <QVector>
#ifdef TIVIATE_WITH_GAMEPAD
#include <QGamepad>
#endif

class QListWidget;
class QLabel;
class QTableWidget;
class QVideoWidget;
class QPushButton;

struct EpgProgramme {
    qint64 startUtcMs{};
    qint64 stopUtcMs{};
    QString title;
    QString subtitle;
    QString description;
    QString category;
};

class MainWindow : public QMainWindow {
    Q_OBJECT
public:
    explicit MainWindow(QWidget *parent = nullptr);
    ~MainWindow() override;
private:
    void importPlaylist();
    void importXtream();
    void importStalker();
    void showVodBrowser();
    void showFullEpg();
    void manageSavedPlaylists();
    void loadSavedPlaylist(const QJsonObject &source);
    void playResolvedStalker(const QString &command, int row);
    void askForEpgUrl();
    void loadEpgFromUrl(const QString &url);
    void parseEpg(const QByteArray &payload);
    void updateGuideDisplay();
    void fetchXtreamLive(const QString &server, const QString &username, const QString &password,
                         const QStringList &formats, const QHash<QString, QString> &categories);
    void loadPlaylist(const QVector<Channel> &channels, const QString &name);
    void playSelected(int row);
    void filterGroup(int row);
    QString channelKey(const Channel &channel) const;
    void toggleFavorite(int row);
    void refreshChannelRow(int row);
    void loadPersonalLists();
    void savePersonalLists() const;
    QVector<Channel> channels_;
    QString playlistName_;
    QListWidget *groups_{};
    QLabel *status_{};
    QLabel *clock_{};
    QLabel *nowTitle_{};
    QLabel *playlistLabel_{};
    QTableWidget *guide_{};
    QVideoWidget *video_{};
    QPushButton *playPauseButton_{};
    QMediaPlayer *player_{};
    QAudioOutput *audio_{};
    LibVlcPlayer *vlc_{};
    bool vlcActive_{false};
    bool vlcPaused_{false};
    QString xtreamServer_;
    QString xtreamUsername_;
    QString xtreamPassword_;
    QHash<QString, QStringList> epgChannelAliases_;
    QString epgUrl_;
    QNetworkAccessManager *network_{};
    QString stalkerPortal_;
    QString stalkerMac_;
    QString stalkerEndpoint_;
    QString stalkerToken_;
    QHash<QString, QVector<EpgProgramme>> epgPrograms_;
    QStringList favoriteIds_;
    QStringList recentIds_;
};
