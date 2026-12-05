#include "mainwindow.h"
#include <QApplication>
int main(int argc, char *argv[]) {
    QApplication app(argc, argv);
    QApplication::setApplicationName("Tiviate Desktop");
    QApplication::setOrganizationName("Tiviate");
    MainWindow window;
    window.show();
    return app.exec();
}
