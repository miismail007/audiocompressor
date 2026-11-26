cmake_minimum_required(VERSION 3.22.1)
project(voicecompressor C)

# LAME 3.100 encoder only (no mpglib decoder, no frontend), vendored unmodified
# from https://sourceforge.net/projects/lame/files/lame/3.100/ (LGPL, see lame/COPYING).
file(GLOB LAME_SOURCES ${CMAKE_CURRENT_SOURCE_DIR}/lame/libmp3lame/*.c)

add_library(mp3lame STATIC ${LAME_SOURCES})
target_include_directories(mp3lame
    PUBLIC  ${CMAKE_CURRENT_SOURCE_DIR}/lame/include
    PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/lame/android
            ${CMAKE_CURRENT_SOURCE_DIR}/lame/libmp3lame)
# lame/android/config.h replaces the autoconf-generated config.h.
target_compile_definitions(mp3lame PRIVATE HAVE_CONFIG_H=1)
target_compile_options(mp3lame PRIVATE -O2 -w)

add_library(voicecompressor SHARED lame_jni.c)
target_link_libraries(voicecompressor PRIVATE mp3lame m)
target_compile_options(voicecompressor PRIVATE -O2 -Wall -Werror)
# 16 KB page alignment, required for apps targeting Android 15+ devices with 16 KB pages.
target_link_options(voicecompressor PRIVATE "-Wl,-z,max-page-size=16384")
