cmake_minimum_required(VERSION 3.22)
project(termux C)

# Unverändertes termux.c aus third_party (createSubprocess, setPtyWindowSize,
# waitFor, close). Flags wie upstream, aber mit dem NDK-Standard-Stack-Schutz
# (-fstack-protector-strong) statt upstream -fno-stack-protector: die Bibliothek
# läuft im App-Prozess, die Kosten sind vernachlässigbar.
set(TERMUX_JNI "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../third_party/termux-terminal/terminal-emulator/src/main/jni/termux.c")
add_library(termux SHARED "${TERMUX_JNI}")
set_target_properties(termux PROPERTIES C_STANDARD 11)
target_compile_options(termux PRIVATE -Wall -Wextra -Werror -Os)
target_link_options(termux PRIVATE -Wl,--gc-sections -Wl,-z,max-page-size=16384)
