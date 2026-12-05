#include "libvlcplayer.h"

#include <QByteArray>
#include <QCoreApplication>
#include <QStringList>

#ifdef Q_OS_WIN
#include <windows.h>
#endif

LibVlcPlayer::LibVlcPlayer() {
#ifdef Q_OS_WIN
    qputenv("VLC_PLUGIN_PATH", (QCoreApplication::applicationDirPath() + "/plugins").toLocal8Bit());
#endif
    load();
}

bool LibVlcPlayer::load() {
#ifdef Q_OS_WIN
    const QStringList candidates = {QStringLiteral("libvlc.dll")};
#elif defined(Q_OS_MACOS)
    const QStringList candidates = {QStringLiteral("libvlc.dylib"), QStringLiteral("VLC")};
#else
    const QStringList candidates = {QStringLiteral("libvlc.so.5"), QStringLiteral("libvlc.so")};
#endif
    for (const QString &candidate : candidates) {
        library_.setFileName(candidate);
        if (library_.load()) break;
    }
    if (!library_.isLoaded()) {
        error_ = QStringLiteral("VLC is not installed or libVLC could not be found.");
        return false;
    }

#define VLC_SYMBOL(member, symbol) \
    member = reinterpret_cast<decltype(member)>(library_.resolve(symbol)); \
    if (!member) { error_ = QStringLiteral("Missing libVLC symbol: %1").arg(QStringLiteral(symbol)); return false; }
    VLC_SYMBOL(instanceNew_, "libvlc_new")
    VLC_SYMBOL(instanceRelease_, "libvlc_release")
    VLC_SYMBOL(playerNew_, "libvlc_media_player_new")
    VLC_SYMBOL(playerRelease_, "libvlc_media_player_release")
    VLC_SYMBOL(mediaNewLocation_, "libvlc_media_new_location")
    VLC_SYMBOL(mediaRelease_, "libvlc_media_release")
    VLC_SYMBOL(playerSetMedia_, "libvlc_media_player_set_media")
    VLC_SYMBOL(playerPlay_, "libvlc_media_player_play")
    VLC_SYMBOL(playerPause_, "libvlc_media_player_pause")
    VLC_SYMBOL(playerStop_, "libvlc_media_player_stop")
    VLC_SYMBOL(playerSetVolume_, "libvlc_audio_set_volume")
    VLC_SYMBOL(playerSetMute_, "libvlc_audio_set_mute")
#ifdef Q_OS_WIN
    VLC_SYMBOL(playerSetHwnd_, "libvlc_media_player_set_hwnd")
#elif defined(Q_OS_LINUX)
    VLC_SYMBOL(playerSetXwindow_, "libvlc_media_player_set_xwindow")
#elif defined(Q_OS_MACOS)
    VLC_SYMBOL(playerSetNSObject_, "libvlc_media_player_set_nsobject")
#endif
#undef VLC_SYMBOL

    const char *args[] = {"--no-video-title-show", "--quiet"};
    instance_ = instanceNew_(2, args);
    if (!instance_) {
        error_ = QStringLiteral("libVLC could not create a playback instance.");
        return false;
    }
    player_ = playerNew_(instance_);
    if (!player_) {
        instanceRelease_(instance_);
        instance_ = nullptr;
        error_ = QStringLiteral("libVLC could not create a media player.");
        return false;
    }
    return true;
}

void LibVlcPlayer::setVideoWidget(QWidget *widget) {
    videoWidget_ = widget;
    if (!player_ || !videoWidget_) return;
    videoWidget_->setAttribute(Qt::WA_NativeWindow, true);
    const WId id = videoWidget_->winId();
#ifdef Q_OS_WIN
    if (playerSetHwnd_) playerSetHwnd_(player_, reinterpret_cast<void *>(id));
#elif defined(Q_OS_LINUX)
    if (playerSetXwindow_) playerSetXwindow_(player_, static_cast<unsigned int>(id));
#elif defined(Q_OS_MACOS)
    if (playerSetNSObject_) playerSetNSObject_(player_, reinterpret_cast<void *>(id));
#endif
}

bool LibVlcPlayer::play(const QString &url) {
    if (!player_ || url.trimmed().isEmpty()) return false;
    if (videoWidget_) setVideoWidget(videoWidget_);
    const QByteArray encoded = url.toUtf8();
    void *media = mediaNewLocation_(instance_, encoded.constData());
    if (!media) {
        error_ = QStringLiteral("libVLC rejected the media URL.");
        return false;
    }
    playerSetMedia_(player_, media);
    mediaRelease_(media);
    if (playerPlay_(player_) != 0) {
        error_ = QStringLiteral("libVLC could not start playback.");
        return false;
    }
    error_.clear();
    return true;
}

void LibVlcPlayer::pause() { if (player_) playerPause_(player_); }
void LibVlcPlayer::resume() { if (player_) playerPlay_(player_); }
void LibVlcPlayer::stop() { if (player_) playerStop_(player_); }
void LibVlcPlayer::setVolume(int volume) { if (player_) playerSetVolume_(player_, qBound(0, volume, 100)); }
void LibVlcPlayer::setMuted(bool muted) { if (player_) playerSetMute_(player_, muted ? 1 : 0); }

LibVlcPlayer::~LibVlcPlayer() {
    if (player_) {
        playerStop_(player_);
        playerRelease_(player_);
        player_ = nullptr;
    }
    if (instance_) {
        instanceRelease_(instance_);
        instance_ = nullptr;
    }
    if (library_.isLoaded()) library_.unload();
}
