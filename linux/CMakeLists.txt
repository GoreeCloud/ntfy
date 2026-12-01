cmake_minimum_required(VERSION 3.26)
project(GoreeCloudNotify VERSION 0.1.0 LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

find_package(Qt6 6.12 REQUIRED COMPONENTS Quick QuickControls2 Network DBus Widgets Concurrent)
qt_standard_project_setup(REQUIRES 6.12)
find_package(PkgConfig REQUIRED)
pkg_check_modules(SECRET REQUIRED IMPORTED_TARGET libsecret-1)

qt_add_executable(goreecloud-notify
    src/main.cpp
    src/ProfileStore.cpp
    src/ProfileStore.h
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
    Qt6::Concurrent
    PkgConfig::SECRET
)

install(TARGETS goreecloud-notify
    BUNDLE DESTINATION .
    RUNTIME DESTINATION bin
)

qt_add_resources(goreecloud-notify "notify_identity"
    PREFIX "/notify"
    FILES assets/org.goreecloud.Notify.png
)
install(FILES assets/org.goreecloud.Notify.png DESTINATION share/icons/hicolor/512x512/apps)
install(FILES assets/org.goreecloud.Notify.svg DESTINATION share/icons/hicolor/scalable/apps)

# Installable desktop entry and canonical product identity.
install(FILES packaging/org.goreecloud.Notify.desktop
    DESTINATION share/applications)

install(FILES ../LICENSE ../README.md DESTINATION share/doc/goreecloud-notify)
install(FILES ../docs/protocol.md ../docs/gc-ui-MIT.txt ../docs/brand-identity.md DESTINATION share/doc/goreecloud-notify)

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

if(NOTIFY_NATIVE_TESTS)
    qt_add_executable(notify-keyring-fixture
        tests/KeyringFixture.cpp src/ProfileStore.cpp src/ProfileStore.h)
    target_include_directories(notify-keyring-fixture PRIVATE src)
    target_link_libraries(notify-keyring-fixture PRIVATE Qt6::Core Qt6::Concurrent PkgConfig::SECRET)
endif()
