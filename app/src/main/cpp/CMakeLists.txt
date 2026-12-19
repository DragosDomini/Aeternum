cmake_minimum_required(VERSION 3.22.1)

project(crossworlds)

add_library(
    crossworlds
    SHARED
    native-lib.cpp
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

target_link_libraries(
    crossworlds
    ${android-lib}
    ${log-lib}
    ${glesv2-lib}
)
