#pragma once

#include <QDialog>
#include <QNetworkAccessManager>
#include <QJsonObject>
#include <functional>

class QComboBox;
class QTableWidget;
class QLabel;

class VodBrowser : public QDialog {
    Q_OBJECT
public:
    VodBrowser(const QString &server, const QString &username, const QString &password,
               std::function<void(const QString &)> playStream, QWidget *parent = nullptr);

private:
    QString apiUrl(const QString &action, const QString &id = {}) const;
    void loadCategories(bool series);
    void loadItems(bool series);
    void showMovieDetails(const QJsonObject &movie);
    void showSeriesDetails(const QJsonObject &series);
    void showError(const QString &message);

    QString server_;
    QString username_;
    QString password_;
    QNetworkAccessManager *network_{};
    QComboBox *movieCategory_{};
    QComboBox *seriesCategory_{};
    QTableWidget *movies_{};
    QTableWidget *series_{};
    QLabel *status_{};
    std::function<void(const QString &)> playStream_;
};
