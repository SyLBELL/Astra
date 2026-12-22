cmake_minimum_required(VERSION 3.18)
project(astra_native LANGUAGES CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
add_library(astra_native SHARED
    jni.cpp common.cpp astro.cpp dng.cpp core.cpp stack.cpp trail.cpp)
target_compile_options(astra_native PRIVATE -O3 -Wall)
find_library(log-lib log)
target_link_libraries(astra_native ${log-lib})
