# Toolchain file: Arm Toolchain for Embedded (LLVM, picolibc), the second compiler.
set(CMAKE_SYSTEM_NAME Generic)
set(CMAKE_SYSTEM_PROCESSOR cortex-m0)
set(CMAKE_TRY_COMPILE_TARGET_TYPE STATIC_LIBRARY)

set(ATFE_BIN "$ENV{ATFE_HOME}/bin")
set(CMAKE_C_COMPILER "${ATFE_BIN}/clang")
set(CMAKE_CXX_COMPILER "${ATFE_BIN}/clang++")
set(CMAKE_OBJCOPY "${ATFE_BIN}/llvm-objcopy")
set(SMOKE_SIZE "${ATFE_BIN}/llvm-size")
set(CMAKE_C_COMPILER_TARGET armv6m-none-eabi)
set(CMAKE_CXX_COMPILER_TARGET armv6m-none-eabi)

set(SMOKE_CPU_FLAGS "-mcpu=cortex-m0 -mthumb -mfloat-abi=soft")
set(CMAKE_C_FLAGS_INIT "${SMOKE_CPU_FLAGS} -ffunction-sections -fdata-sections")
set(CMAKE_CXX_FLAGS_INIT "${SMOKE_CPU_FLAGS} -ffunction-sections -fdata-sections")
set(CMAKE_EXE_LINKER_FLAGS_INIT "-fuse-ld=lld -Wl,--gc-sections")
