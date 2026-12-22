# Smoke project for the dev container self-tests: proves the toolchains can
# build host tests and a Cortex-M0 firmware image. Not project code.
cmake_minimum_required(VERSION 3.28)
project(smoke LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_EXPORT_COMPILE_COMMANDS ON)
set(CMAKE_CXX_SCAN_FOR_MODULES OFF)

set(SMOKE_WARNINGS -Wall -Wextra -Wpedantic -Wconversion -Wsign-conversion
    -Wshadow -Wold-style-cast -Werror)
set(SMOKE_FREESTANDING -fno-exceptions -fno-rtti -fno-threadsafe-statics)

add_library(smoke_core STATIC core/add.cpp)
target_include_directories(smoke_core PUBLIC core)
target_compile_options(smoke_core PRIVATE ${SMOKE_WARNINGS} ${SMOKE_FREESTANDING})

if(SMOKE_SEEDED)
    # Deliberately bad code for the analyser tests; never part of the other builds.
    add_library(smoke_seeded STATIC seeded/violation.cpp)
    target_compile_options(smoke_seeded PRIVATE -w)
endif()

if(CMAKE_CROSSCOMPILING)
    add_executable(smoke_fw fw/startup.cpp fw/main.cpp)
    set_target_properties(smoke_fw PROPERTIES SUFFIX ".elf")
    target_link_libraries(smoke_fw PRIVATE smoke_core)
    target_compile_options(smoke_fw PRIVATE ${SMOKE_WARNINGS} ${SMOKE_FREESTANDING})
    target_link_options(smoke_fw PRIVATE
        -T${CMAKE_CURRENT_SOURCE_DIR}/fw/cortex_m0.ld -nostartfiles
        -Wl,-Map=$<TARGET_FILE_DIR:smoke_fw>/smoke_fw.map)
    add_custom_command(TARGET smoke_fw POST_BUILD
        COMMAND ${CMAKE_OBJCOPY} -O binary $<TARGET_FILE:smoke_fw> $<TARGET_FILE_DIR:smoke_fw>/smoke_fw.bin
        COMMAND ${SMOKE_SIZE} $<TARGET_FILE:smoke_fw> > $<TARGET_FILE_DIR:smoke_fw>/smoke_fw.size.txt
        VERBATIM)
else()
    enable_testing()
    find_package(GTest REQUIRED)
    add_executable(smoke_test test/add_test.cpp)
    target_link_libraries(smoke_test PRIVATE smoke_core GTest::gtest_main)
    target_compile_options(smoke_test PRIVATE ${SMOKE_WARNINGS})
    include(GoogleTest)
    gtest_discover_tests(smoke_test)
endif()
