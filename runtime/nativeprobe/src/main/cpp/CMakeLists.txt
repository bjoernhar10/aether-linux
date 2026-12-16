# Baut aether-probe (tools/probe/aether-probe.c) als ausführbares PIE-Programm.
#
# Android extrahiert nur Dateien der Form lib*.so nach nativeLibraryDir –
# dem einzigen Ort, aus dem Apps mit targetSdk >= 29 execve() aufrufen dürfen
# (docs/FEASIBILITY.md §3). Das Programm ist deshalb ein Executable mit dem
# Dateinamen libaetherprobe.so; es wird nie per dlopen()/System.loadLibrary geladen.
cmake_minimum_required(VERSION 3.22)
project(aetherprobe LANGUAGES C)

set(PROBE_SOURCE "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../tools/probe/aether-probe.c")

add_executable(aetherprobe "${PROBE_SOURCE}")
set_target_properties(aetherprobe PROPERTIES
    OUTPUT_NAME "libaetherprobe.so"
    SUFFIX ""
    C_STANDARD 11
    C_STANDARD_REQUIRED ON
    POSITION_INDEPENDENT_CODE ON
    # AGP sammelt die Artefakte aus dem Bibliotheks-Ausgabeverzeichnis ein.
    RUNTIME_OUTPUT_DIRECTORY "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}"
)
target_compile_options(aetherprobe PRIVATE -Wall -Wextra -Werror -O2)
# 16-KB-Seitenkompatibilität (Android 15+), PIE, keine ausführbaren Stacks.
target_link_options(aetherprobe PRIVATE -pie -Wl,-z,max-page-size=16384 -Wl,-z,noexecstack)
