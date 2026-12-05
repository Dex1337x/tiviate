#pragma once

#include <QLibrary>
#include <QString>
#include <QWidget>

class LibVlcPlayer {
public:
    LibVlcPlayer();
    ~LibVlcPlayer();
    LibVlcPlayer(const LibVlcPlayer &) = delete;
    LibVlcPlayer &operator=(const LibVlcPlayer &) = delete;

    bool available() const { return player_ != nullptr; }
    QString errorString() const { return error_; }
    void setVideoWidget(QWidget *widget);
    bool play(const QString &url);
    void pause();
    void resume();
    void stop();
    void setVolume(int volume);
    void setMuted(bool muted);

private:
    bool load();
    QLibrary library_;
    void *instance_{};
    void *player_{};
    QWidget *videoWidget_{};
    QString error_;

    using InstanceNew = void *(*)(int, const char *const *);
    using InstanceRelease = void (*)(void *);
    using PlayerNew = void *(*)(void *);
    using PlayerRelease = void (*)(void *);
    using MediaNewLocation = void *(*)(void *, const char *);
    using MediaRelease = void (*)(void *);
    using PlayerSetMedia = void (*)(void *, void *);
    using PlayerPlay = int (*)(void *);
    using PlayerPause = void (*)(void *);
    using PlayerStop = void (*)(void *);
    using PlayerSetVolume = int (*)(void *, int);
    using PlayerSetMute = void (*)(void *, int);
    using PlayerSetHwnd = void (*)(void *, void *);
    using PlayerSetXwindow = void (*)(void *, unsigned int);
    using PlayerSetNSObject = void (*)(void *, void *);

    InstanceNew instanceNew_{};
    InstanceRelease instanceRelease_{};
    PlayerNew playerNew_{};
    PlayerRelease playerRelease_{};
    MediaNewLocation mediaNewLocation_{};
    MediaRelease mediaRelease_{};
    PlayerSetMedia playerSetMedia_{};
    PlayerPlay playerPlay_{};
    PlayerPause playerPause_{};
    PlayerStop playerStop_{};
    PlayerSetVolume playerSetVolume_{};
    PlayerSetMute playerSetMute_{};
    PlayerSetHwnd playerSetHwnd_{};
    PlayerSetXwindow playerSetXwindow_{};
    PlayerSetNSObject playerSetNSObject_{};
};
