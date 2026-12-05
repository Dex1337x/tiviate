#pragma once

#include <QDialog>
#include <QJsonObject>
#include <functional>

class QListWidget;

class SavedPlaylistManager : public QDialog {
    Q_OBJECT
public:
    explicit SavedPlaylistManager(std::function<void(const QJsonObject &)> onLoad,
                                  QWidget *parent = nullptr);
    static void remember(const QString &type, const QString &name,
                         const QString &location, const QString &username = {});

private:
    void reload();
    void addFile();
    void addUrl();
    void removeSelected();
    void loadSelected();

    QListWidget *list_{};
    std::function<void(const QJsonObject &)> onLoad_;
};
