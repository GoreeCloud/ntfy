cmake_minimum_required(VERSION 3.26)
project(GoreeCloudNotify VERSION 0.1.0 LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

find_package(Qt6 6.12 REQUIRED COMPONENTS Quick QuickControls2 Network DBus Widgets)
qt_standard_project_setup(REQUIRES 6.12)

qt_add_executable(goreecloud-notify
    src/main.cpp
    src/NotifyClient.h
    src/NotifyClient.cpp
)

set_source_files_properties(qml/GoreeTokens.qml PROPERTIES QT_QML_SINGLETON_TYPE TRUE)
qt_add_qml_module(goreecloud-notify
    URI GoreeCloud.Notify
    VERSION 1.0
    QML_FILES
        qml/Main.qml
        qml/GoreeTokens.qml
)

target_link_libraries(goreecloud-notify PRIVATE
    Qt6::Quick
    Qt6::QuickControls2
    Qt6::Network
    Qt6::DBus
    Qt6::Widgets
)

install(TARGETS goreecloud-notify
    BUNDLE DESTINATION .
    RUNTIME DESTINATION bin
)

# An installable desktop entry without bundling Qt or unverified brand assets.
install(FILES packaging/org.goreecloud.Notify.desktop
    DESTINATION share/applications)

# Qualification-only executable; never installed or distributed.
option(NOTIFY_NATIVE_TESTS "Build isolated native protocol qualification harness" OFF)
if(NOTIFY_NATIVE_TESTS)
    qt_add_executable(notify-native-tls-fixture
        tests/NativeTlsFixture.cpp
        src/NotifyClient.h
        src/NotifyClient.cpp
    )
    target_include_directories(notify-native-tls-fixture PRIVATE src)
    target_link_libraries(notify-native-tls-fixture PRIVATE Qt6::Network Qt6::DBus)
endif()
