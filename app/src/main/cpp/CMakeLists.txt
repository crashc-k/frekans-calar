cmake_minimum_required(VERSION 3.22)
project(frekans LANGUAGES C CXX)

set(LAME_DIR ${CMAKE_CURRENT_SOURCE_DIR}/third_party/lame)

# LAME (LGPL) ayrı bir paylaşımlı kitaplıktır: libmp3lame.so, dinamik bağlanır.
file(GLOB LAME_SOURCES ${LAME_DIR}/libmp3lame/*.c)
add_library(mp3lame SHARED ${LAME_SOURCES})
target_include_directories(mp3lame
    PUBLIC ${LAME_DIR}/include
    PRIVATE ${LAME_DIR} ${LAME_DIR}/libmp3lame)
target_compile_definitions(mp3lame PRIVATE HAVE_CONFIG_H)
target_compile_options(mp3lame PRIVATE -O2 -w)

# Signalsmith Stretch / Linear (MIT), yalnız başlık dosyaları.
add_library(frekans SHARED lame_jni.cpp stretch_jni.cpp)
target_include_directories(frekans PRIVATE
    third_party/signalsmith-stretch
    third_party/signalsmith-linear/include)
target_compile_features(frekans PRIVATE cxx_std_17)
target_compile_options(frekans PRIVATE -O3)
target_link_libraries(frekans mp3lame)
