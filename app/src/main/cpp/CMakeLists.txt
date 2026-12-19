cmake_minimum_required(VERSION 3.22.1)

project(crossworlds)

include_directories(
    ${CMAKE_CURRENT_SOURCE_DIR}
    ${CMAKE_CURRENT_SOURCE_DIR}/butterscotch
)

add_library(
    crossworlds
    SHARED
    native-lib.cpp
    butterscotch/butterscotch.c
    butterscotch/wad_loader.c
    butterscotch/vm_engine.c
    butterscotch/egl_renderer.c
)

find_library(
    android-lib
    android
)

find_library(
    log-lib
    log
)

find_library(
    glesv2-lib
    GLESv2
)

find_library(
    egl-lib
    EGL
)

target_link_libraries(
    crossworlds
    ${android-lib}
    ${log-lib}
    ${glesv2-lib}
    ${egl-lib}
    m
)

