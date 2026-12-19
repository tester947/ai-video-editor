cmake_minimum_required(VERSION 3.22.1)
project(toonmaker_native C CXX)

set(CMAKE_CXX_STANDARD 17)

# whisper.cpp (MIT) for on-device English speech-to-text.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(WHISPER_SDL2 OFF CACHE BOOL "" FORCE)
set(WHISPER_CURL OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
# Pinned git submodule at third_party/whisper.cpp (run: git submodule update --init).
set(WHISPER_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/whisper.cpp)
if (NOT EXISTS ${WHISPER_DIR}/CMakeLists.txt)
    message(FATAL_ERROR "whisper.cpp missing: run 'git submodule update --init'")
endif()
add_subdirectory(${WHISPER_DIR} whisper EXCLUDE_FROM_ALL)

add_library(toonmaker_whisper SHARED whisper_jni.cpp)
target_link_libraries(toonmaker_whisper whisper log android)
# Keep the statically linked ggml private so it never clashes with llama.cpp's ggml in the same process.
target_link_options(toonmaker_whisper PRIVATE "-Wl,--exclude-libs,ALL")
if (NOT CMAKE_BUILD_TYPE STREQUAL "Debug")
    target_compile_options(toonmaker_whisper PRIVATE -O3)
endif()
