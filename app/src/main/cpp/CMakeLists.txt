cmake_minimum_required(VERSION 3.22)
project(cappuccino CXX)

set(ENGINE_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../engine/src)

add_library(cappuccino SHARED
    jni.cpp
    ${ENGINE_DIR}/face.cpp
    ${ENGINE_DIR}/fill.cpp
    ${ENGINE_DIR}/liquify.cpp
    ${ENGINE_DIR}/human.cpp
    ${ENGINE_DIR}/human_data.cpp
    ${ENGINE_DIR}/model3d.cpp
    ${ENGINE_DIR}/papers.cpp
    ${ENGINE_DIR}/photo.cpp
    ${ENGINE_DIR}/people.cpp
    ${ENGINE_DIR}/clothes.cpp
    ${ENGINE_DIR}/growth.cpp
    ${ENGINE_DIR}/things.cpp
    ${ENGINE_DIR}/renderer.cpp
    ${ENGINE_DIR}/sketch3d.cpp
    ${ENGINE_DIR}/stroke.cpp
    ${ENGINE_DIR}/town.cpp)

target_include_directories(cappuccino PRIVATE ${ENGINE_DIR})
target_compile_options(cappuccino PRIVATE -Wall -Wextra -O2)
target_link_libraries(cappuccino PRIVATE GLESv3 log)
