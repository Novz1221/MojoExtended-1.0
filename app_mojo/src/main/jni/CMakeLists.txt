
cmake_minimum_required(VERSION 3.22.1)

# Use ccache when available, without caching a machine-specific program lookup.
find_program(CCACHE_PROGRAM ccache NO_CACHE)
if(CCACHE_PROGRAM)
    set(CMAKE_C_COMPILER_LAUNCHER "${CCACHE_PROGRAM}")
    set(CMAKE_CXX_COMPILER_LAUNCHER "${CCACHE_PROGRAM}")
    message(STATUS "Using ccache: ${CCACHE_PROGRAM}")
endif()

# Folder mojoexec, glfw, dan sdl di sini dulunya symlink ke folder submodule di root repo.
# Kalau symlink hilang (folder kosong), pakai folder root langsung.
set(MOJO_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../..")
foreach(dep mojoexec glfw sdl)
    if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/${dep}/CMakeLists.txt")
        set(DEP_DIR_${dep} "${CMAKE_CURRENT_SOURCE_DIR}/${dep}")
    else()
        set(DEP_DIR_${dep} "${MOJO_ROOT}/${dep}")
    endif()
endforeach()

# ------ MojoExec ------

add_subdirectory("${DEP_DIR_mojoexec}" mojoexec)

# ------   GLFW   ------

set(GLFW_BUILD_WAYLAND  OFF CACHE BOOL "" FORCE)
set(GLFW_BUILD_X11      OFF CACHE BOOL "" FORCE)
set(GLFW_BUILD_ANDROID  ON  CACHE BOOL "" FORCE)
set(GLFW_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(GLFW_BUILD_TESTS    OFF CACHE BOOL "" FORCE)
set(GLFW_INSTALL        OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS   ON  CACHE BOOL "" FORCE)

add_subdirectory("${DEP_DIR_glfw}" glfw)

target_compile_options(glfw PRIVATE -Wno-nullability-completeness)

# ------   SDL   ------

set(SDL_SHARED       ON CACHE BOOL "" FORCE)
set(SDL_VIDEO        ON CACHE BOOL "" FORCE)
set(SDL_AUDIO		 ON CACHE BOOL "" FORCE)
set(SDL_STATIC       OFF CACHE BOOL "" FORCE)
set(SDL_CAMERA		 OFF CACHE BOOL "" FORCE)
set(SDL_TESTS		 OFF CACHE BOOL "" FORCE)
set(SDL_EXAMPLES	 OFF CACHE BOOL "" FORCE)
set(SDL3_MAINPROJECT OFF CACHE BOOL "" FORCE)
add_subdirectory("${DEP_DIR_sdl}" sdl)
target_link_libraries(SDL3-shared PRIVATE mojoexec)

# ----------------------

project("MojoLauncher")

# ------ mojocore (Rust) ------
# Opsional: kalau cargo atau target Rust Android tidak ada, bagian ini dilewati dan
# aplikasi memakai implementasi Java (RustCore.available == false).

if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(RUST_TARGET aarch64-linux-android)
elseif(ANDROID_ABI STREQUAL "armeabi-v7a")
    set(RUST_TARGET armv7-linux-androideabi)
elseif(ANDROID_ABI STREQUAL "x86_64")
    set(RUST_TARGET x86_64-linux-android)
elseif(ANDROID_ABI STREQUAL "x86")
    set(RUST_TARGET i686-linux-android)
endif()

find_program(CARGO_EXE cargo HINTS "$ENV{HOME}/.cargo/bin" "$ENV{CARGO_HOME}/bin")
find_program(RUSTC_EXE rustc HINTS "$ENV{HOME}/.cargo/bin" "$ENV{CARGO_HOME}/bin")
set(RUST_OK FALSE)
if(RUST_TARGET AND CARGO_EXE AND RUSTC_EXE)
    execute_process(COMMAND ${RUSTC_EXE} --print target-libdir --target ${RUST_TARGET}
            OUTPUT_VARIABLE RUST_LIBDIR OUTPUT_STRIP_TRAILING_WHITESPACE ERROR_QUIET)
    file(GLOB RUST_STD "${RUST_LIBDIR}/libstd-*")
    if(RUST_STD)
        set(RUST_OK TRUE)
    endif()
endif()

if(RUST_OK)
    set(MOJOCORE_DIR "${MOJO_ROOT}/app_mojo/src/main/rust/mojocore")
    if(NOT EXISTS "${MOJOCORE_DIR}/Cargo.toml")
        set(MOJOCORE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../rust/mojocore")
    endif()
    set(RUST_OUT "${CMAKE_CURRENT_BINARY_DIR}/rust")
    set(RUST_LIB "${RUST_OUT}/${RUST_TARGET}/release/libmojocore.a")
    file(GLOB_RECURSE RUST_SRC "${MOJOCORE_DIR}/src/*.rs")
    add_custom_command(
            OUTPUT "${RUST_LIB}"
            COMMAND ${CMAKE_COMMAND} -E env "CARGO_TARGET_DIR=${RUST_OUT}"
                    ${CARGO_EXE} build --release --target ${RUST_TARGET}
                    --manifest-path "${MOJOCORE_DIR}/Cargo.toml"
            DEPENDS ${RUST_SRC} "${MOJOCORE_DIR}/Cargo.toml"
            COMMENT "cargo build mojocore (${RUST_TARGET})"
            VERBATIM)
    add_custom_target(mojocore_rust DEPENDS "${RUST_LIB}")

    add_library(mojocore_rs STATIC IMPORTED)
    set_target_properties(mojocore_rs PROPERTIES IMPORTED_LOCATION "${RUST_LIB}")

    add_library(mojocore SHARED mojocore_jni.c mojort_abi.c)
    add_dependencies(mojocore mojocore_rust)
    # staticlib yang sama juga berisi loader (butuh glue ABI dan mojoexec), jadi ikut ditautkan
    target_link_libraries(mojocore PRIVATE mojocore_rs log dl m mojoexec)
    include("${CMAKE_CURRENT_SOURCE_DIR}/frame_pacing.cmake")

    # crate terpisah untuk AWT: JNI_OnLoad-nya tidak boleh ikut masuk ke libmojort
    set(MOJOAWT_DIR "${MOJO_ROOT}/app_mojo/src/main/rust/mojoawt")
    if(NOT EXISTS "${MOJOAWT_DIR}/Cargo.toml")
        set(MOJOAWT_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../rust/mojoawt")
    endif()
    set(RUST_AWT_OUT "${CMAKE_CURRENT_BINARY_DIR}/rust_awt")
    set(RUST_AWT_LIB "${RUST_AWT_OUT}/${RUST_TARGET}/release/libmojoawt.a")
    file(GLOB_RECURSE RUST_AWT_SRC "${MOJOAWT_DIR}/src/*.rs")
    add_custom_command(
            OUTPUT "${RUST_AWT_LIB}"
            COMMAND ${CMAKE_COMMAND} -E env "CARGO_TARGET_DIR=${RUST_AWT_OUT}"
                    ${CARGO_EXE} build --release --target ${RUST_TARGET}
                    --manifest-path "${MOJOAWT_DIR}/Cargo.toml"
            DEPENDS ${RUST_AWT_SRC} ${RUST_SRC} "${MOJOAWT_DIR}/Cargo.toml"
            COMMENT "cargo build mojoawt (${RUST_TARGET})"
            VERBATIM)
    add_custom_target(mojoawt_rust DEPENDS "${RUST_AWT_LIB}")
    add_library(mojoawt_rs STATIC IMPORTED)
    set_target_properties(mojoawt_rs PROPERTIES IMPORTED_LOCATION "${RUST_AWT_LIB}")
    message(STATUS "mojocore (Rust) aktif untuk ${RUST_TARGET}")
else()
    message(STATUS "mojocore (Rust) dilewati: cargo/target Rust tidak tersedia untuk ${ANDROID_ABI}")
endif()

# libmojort: loader JVM, hook, logger, ELF hinter. Default: versi Rust (src/main/rust/mojocore).
# Kalau Rust tidak tersedia, atau set MOJO_C_NATIVE=ON, dipakai kode C lama.
option(MOJO_C_NATIVE "Pakai kode C lama untuk libmojort" OFF)

if(RUST_OK AND NOT MOJO_C_NATIVE)
    add_library(mojort SHARED mojort_abi.c)
    add_dependencies(mojort mojocore_rust)
    target_link_libraries(mojort PRIVATE
            -Wl,--whole-archive mojocore_rs -Wl,--no-whole-archive
            log dl m mojoexec)
    message(STATUS "libmojort: versi Rust")
else()
    add_library(mojort SHARED
            jvm_hooks/emui_iterator_fix_hook.c
            jvm_hooks/java_exec_hooks.c
            jvm_hooks/lwjgl_dlopen_hook.c
            jre_launcher/jre_launcher.c
            jre_launcher/native_library_hook.c
            jre_launcher/elf_hinter.c
            jre_launcher/abort_wait.c
            utils.c
            stdio_is.c
            minibridge.c
    )
    target_include_directories(mojort PRIVATE .)
    target_link_libraries(mojort PRIVATE log mojoexec)
    message(STATUS "libmojort: versi C")
endif()

if(RUST_OK AND NOT MOJO_C_NATIVE)
    # versi Rust (src/main/rust/mojoawt); pemetaan keycode tetap di C karena memakai konstanta header NDK
    add_library(mojoawt SHARED mojoawt_abi.c awt/awt_mapper.c)
    add_dependencies(mojoawt mojoawt_rust)
    target_link_libraries(mojoawt PRIVATE
            -Wl,--whole-archive mojoawt_rs -Wl,--no-whole-archive
            android log dl)
    message(STATUS "libmojoawt: versi Rust")
else()
    add_library(mojoawt SHARED
            awt/awt.c
            awt/awt_window.c
            awt/awt_util.c
            awt/awt_input.c
            awt/awt_clipboard.c
            awt/awt_mapper.c
    )
    target_link_libraries(mojoawt PRIVATE android log)
    message(STATUS "libmojoawt: versi C")
endif()

add_library(awt_headless SHARED 
	awt_xawt/dummy.c
)

add_library(awt_xawt SHARED
        awt_xawt/xawt_fake.c
)
target_link_libraries(awt_xawt PRIVATE awt_headless)
