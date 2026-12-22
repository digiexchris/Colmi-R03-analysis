# JNI library built from the same smoke core the host and firmware builds use.
cmake_minimum_required(VERSION 3.28)
project(smoke_jni LANGUAGES CXX)

set(SMOKE_CORE_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../../core)
add_library(smoke_jni SHARED jni.cpp ${SMOKE_CORE_DIR}/add.cpp)
target_include_directories(smoke_jni PRIVATE ${SMOKE_CORE_DIR})
