# JNI-Bibliothek für Pseudo-Terminals (echte Shared Library, per
# System.loadLibrary geladen – im Gegensatz zu libproot.so).
cmake_minimum_required(VERSION 3.22)
project(aetherpty LANGUAGES C)

add_library(aetherpty SHARED aether_pty.c)
target_compile_options(aetherpty PRIVATE -Wall -Wextra -Werror -O2)
target_link_options(aetherpty PRIVATE "LINKER:-z,max-page-size=16384" "LINKER:-z,noexecstack")
target_link_libraries(aetherpty PRIVATE log)
