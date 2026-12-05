cmake_minimum_required(VERSION 3.21)
project(TiviateDesktop VERSION 0.1.0 LANGUAGES CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_AUTOMOC ON)
find_package(Qt6 6.5 REQUIRED COMPONENTS Widgets Multimedia MultimediaWidgets Network)
find_package(Qt6 6.5 QUIET COMPONENTS Gamepad)
qt_add_executable(tiviate-desktop
    src/main.cpp
    src/mainwindow.cpp
    src/mainwindow.h
    src/m3uplaylist.cpp
    src/m3uplaylist.h
    src/libvlcplayer.cpp
    src/libvlcplayer.h
    src/vodbrowser.cpp
    src/vodbrowser.h
    src/savedplaylistmanager.cpp
    src/savedplaylistmanager.h
)
target_link_libraries(tiviate-desktop PRIVATE
    Qt6::Widgets Qt6::Multimedia Qt6::MultimediaWidgets Qt6::Network
)
if(TARGET Qt6::Gamepad)
    target_link_libraries(tiviate-desktop PRIVATE Qt6::Gamepad)
    target_compile_definitions(tiviate-desktop PRIVATE TIVIATE_WITH_GAMEPAD=1)
endif()
include(CTest)
if(BUILD_TESTING)
    add_executable(tiviate-m3u-tests
        tests/m3uplaylist_test.cpp
        src/m3uplaylist.cpp
        src/m3uplaylist.h
    )
    target_link_libraries(tiviate-m3u-tests PRIVATE Qt6::Core)
    target_include_directories(tiviate-m3u-tests PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/src)
    add_test(NAME m3u-playlist-parser COMMAND tiviate-m3u-tests)
endif()

install(TARGETS tiviate-desktop RUNTIME DESTINATION bin)
