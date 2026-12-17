# Baut PRoot (Termux-Fork, third_party/proot) samt talloc und PRoot-Loader.
#
# Ergebnis (ADR-014, ADR-017):
#   libproot.so         – PRoot selbst (PIE-Executable, kein dlopen-Ziel)
#   libproot-loader.so  – statischer, freistehender ELF-Loader; PRoot ersetzt
#                         jedes execve() im Gast durch execve() dieses Loaders.
# Beide landen in nativeLibraryDir, dem einzigen Ort, aus dem Apps mit
# targetSdk >= 29 execve() aufrufen dürfen. Gast-Binaries aus dem RootFS
# werden vom Loader nur per mmap(PROT_EXEC) eingeblendet, nie per execve().
#
# Die Datei ist auch ohne Android-Toolchain nutzbar (Host-Build für den
# End-to-End-Test in tools/runtime-e2e).
cmake_minimum_required(VERSION 3.22)
project(aetherproot LANGUAGES C ASM)

get_filename_component(AETHER_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../../.." ABSOLUTE)
set(PROOT_SRC "${AETHER_ROOT}/third_party/proot/src")
set(TALLOC_SRC "${AETHER_ROOT}/third_party/talloc")
file(READ "${AETHER_ROOT}/third_party/proot/UPSTREAM_COMMIT" PROOT_COMMIT)
string(STRIP "${PROOT_COMMIT}" PROOT_COMMIT)
string(SUBSTRING "${PROOT_COMMIT}" 0 12 PROOT_COMMIT_SHORT)

if(NOT CMAKE_LIBRARY_OUTPUT_DIRECTORY)
    set(CMAKE_LIBRARY_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}/out")
endif()

# --- Architekturwerte aus arch.h (wie im Upstream-GNUmakefile) --------------

set(_target_flag "")
if(CMAKE_C_COMPILER_TARGET)
    set(_target_flag "--target=${CMAKE_C_COMPILER_TARGET}")
endif()
foreach(def LOADER_ADDRESS HAS_POKEDATA_WORKAROUND LOADER_ARCH_CFLAGS)
    execute_process(
        COMMAND ${CMAKE_C_COMPILER} ${_target_flag} -E -dM -DNO_LIBC_HEADER "${PROOT_SRC}/arch.h"
        OUTPUT_VARIABLE _defs RESULT_VARIABLE _rc)
    if(NOT _rc EQUAL 0)
        message(FATAL_ERROR "arch.h konnte nicht ausgewertet werden")
    endif()
    set(PROOT_${def} "")
    if(_defs MATCHES "#define ${def} ([^\n]*)")
        set(PROOT_${def} "${CMAKE_MATCH_1}")
    endif()
endforeach()
if(NOT PROOT_LOADER_ADDRESS)
    message(FATAL_ERROR "LOADER_ADDRESS für diese Architektur unbekannt")
endif()
message(STATUS "PRoot ${PROOT_COMMIT_SHORT}: LOADER_ADDRESS=${PROOT_LOADER_ADDRESS} "
               "POKEDATA_WORKAROUND=${PROOT_HAS_POKEDATA_WORKAROUND}")

# --- talloc (LGPL-3.0-or-later), statisch ----------------------------------
add_library(talloc STATIC "${TALLOC_SRC}/talloc.c")
target_include_directories(talloc PUBLIC "${TALLOC_SRC}")
target_compile_definitions(talloc PRIVATE
    TALLOC_BUILD_VERSION_MAJOR=2 TALLOC_BUILD_VERSION_MINOR=4 TALLOC_BUILD_VERSION_RELEASE=2)
target_compile_options(talloc PRIVATE -O2 -Wno-unused-parameter)
set_target_properties(talloc PROPERTIES POSITION_INDEPENDENT_CODE ON)

# --- build.h (sonst vom GNUmakefile per Feature-Test erzeugt) ---------------
# process_vm_readv/writev: bionic ab API 23, glibc ab 2.15.
# seccomp-Filter: Kernel >= 3.5, auf allen Android-16-Geräten vorhanden.
set(PROOT_GENERATED "${CMAKE_CURRENT_BINARY_DIR}/generated")
file(WRITE "${PROOT_GENERATED}/build.h.in"
"/* Generiert von runtime/prootnative/src/main/cpp/CMakeLists.txt */
#ifndef BUILD_H
#define BUILD_H
#undef VERSION
#define VERSION \"aether-${PROOT_COMMIT_SHORT}\"
#define HAVE_PROCESS_VM
#define HAVE_SECCOMP_FILTER
#endif /* BUILD_H */
")
configure_file("${PROOT_GENERATED}/build.h.in" "${PROOT_GENERATED}/build.h" COPYONLY)

# --- Loader: statisch, ohne libc, feste Ladeadresse --------------------------
add_executable(proot-loader "${PROOT_SRC}/loader/loader.c" "${PROOT_SRC}/loader/assembly.S")
target_include_directories(proot-loader PRIVATE "${PROOT_SRC}" "${PROOT_GENERATED}")
target_compile_definitions(proot-loader PRIVATE _FILE_OFFSET_BITS=64 _GNU_SOURCE)
separate_arguments(_loader_arch_cflags UNIX_COMMAND "${PROOT_LOADER_ARCH_CFLAGS}")
target_compile_options(proot-loader PRIVATE -O2 -fPIC -ffreestanding -fno-stack-protector
    -Wall -Wextra ${_loader_arch_cflags})
target_link_options(proot-loader PRIVATE -static -nostdlib
    "LINKER:--build-id=none"
    "LINKER:-Ttext=${PROOT_LOADER_ADDRESS}"
    "LINKER:-z,noexecstack"
    # Die NDK-Toolchain linkt mit --gc-sections; pokedata_workaround wird im
    # Loader nirgends referenziert (PRoot springt es von außen an) und würde
    # sonst entfernt.
    "LINKER:--no-gc-sections")
if(CMAKE_C_COMPILER_ID STREQUAL "Clang")
    # lld legt sonst Text und Rodata in ein Segment; der Loader braucht
    # getrennte Segmente (siehe Upstream-GNUmakefile, "NDK r29+").
    target_link_options(proot-loader PRIVATE "LINKER:--rosegment")
endif()
set_target_properties(proot-loader PROPERTIES
    OUTPUT_NAME "libproot-loader.so"
    SUFFIX ""
    POSITION_INDEPENDENT_CODE OFF
    RUNTIME_OUTPUT_DIRECTORY "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}")

# --- PRoot -----------------------------------------------------------------
set(PROOT_SOURCES
    cli/cli.c cli/proot.c cli/note.c
    execve/enter.c execve/exit.c execve/shebang.c execve/elf.c execve/ldso.c
    execve/auxv.c execve/aoxp.c
    path/binding.c path/glue.c path/canon.c path/f2fs-bug.c path/path.c path/proc.c path/temp.c
    syscall/seccomp.c syscall/syscall.c syscall/chain.c syscall/enter.c syscall/exit.c
    syscall/sysnum.c syscall/socket.c syscall/heap.c syscall/rlimit.c syscall/pipe_shadow.c
    syscall/netlink_fds.c
    tracee/tracee.c tracee/mem.c tracee/reg.c tracee/event.c tracee/seccomp.c tracee/statx.c
    ptrace/ptrace.c ptrace/user.c ptrace/wait.c
    extension/extension.c
    extension/ashmem_memfd/ashmem_memfd.c
    extension/kompat/kompat.c
    extension/fake_id0/chown.c extension/fake_id0/getsockopt.c extension/fake_id0/sendmsg.c
    extension/fake_id0/socket.c extension/fake_id0/open.c extension/fake_id0/unlink.c
    extension/fake_id0/rename.c extension/fake_id0/chmod.c extension/fake_id0/utimensat.c
    extension/fake_id0/access.c extension/fake_id0/exec.c extension/fake_id0/link.c
    extension/fake_id0/symlink.c extension/fake_id0/mk.c extension/fake_id0/stat.c
    extension/fake_id0/helper_functions.c extension/fake_id0/fake_id0.c
    extension/hidden_files/hidden_files.c
    extension/mountinfo/mountinfo.c
    extension/port_switch/port_switch.c
    extension/loopback_bind/loopback_bind.c
    extension/sysvipc/sysvipc.c extension/sysvipc/sysvipc_msg.c
    extension/sysvipc/sysvipc_sem.c extension/sysvipc/sysvipc_shm.c
    extension/link2symlink/link2symlink.c
    extension/fix_symlink_size/fix_symlink_size.c)
list(TRANSFORM PROOT_SOURCES PREPEND "${PROOT_SRC}/")

if(PROOT_HAS_POKEDATA_WORKAROUND)
    # Offset des Symbols pokedata_workaround relativ zu _start im Loader.
    # Upstream erzeugt das mit readelf+gawk; hier mit nm und CMake-Arithmetik.
    if(NOT CMAKE_NM)
        message(FATAL_ERROR "nm wird für loader-info.c benötigt")
    endif()
    set(LOADER_INFO_C "${PROOT_GENERATED}/loader-info.c")
    add_custom_command(
        OUTPUT "${LOADER_INFO_C}"
        COMMAND ${CMAKE_COMMAND} -DNM=${CMAKE_NM} -DLOADER=$<TARGET_FILE:proot-loader>
                -DOUTPUT=${LOADER_INFO_C} -P "${CMAKE_CURRENT_SOURCE_DIR}/loader-info.cmake"
        DEPENDS proot-loader "${CMAKE_CURRENT_SOURCE_DIR}/loader-info.cmake"
        COMMENT "Erzeuge loader-info.c"
        VERBATIM)
    list(APPEND PROOT_SOURCES "${LOADER_INFO_C}")
endif()

add_executable(proot ${PROOT_SOURCES})
add_dependencies(proot proot-loader)
target_include_directories(proot PRIVATE "${PROOT_GENERATED}" "${PROOT_SRC}")
target_compile_definitions(proot PRIVATE
    _FILE_OFFSET_BITS=64 _GNU_SOURCE
    # Loader wird nicht eingebettet: PRoot findet ihn über PROOT_LOADER
    # (ProotCommandBuilder setzt die Variable). Der Fallback-Pfad wird nie benutzt.
    "PROOT_UNBUNDLE_LOADER=\"/nonexistent-aether-loader\""
    # wie im Termux-Paket: ARG_MAX fehlt in bionic-Headern
    ARG_MAX=131072)
target_compile_options(proot PRIVATE -O2 -Wall -Wextra
    # Reproduzierbarkeit: Der Build-Ordner (generated/) trägt einen pfadabhängigen Hash.
    "-ffile-prefix-map=${CMAKE_BINARY_DIR}=cmake-build"
    -Wno-unused-parameter -Wno-sign-compare -Wno-missing-field-initializers)
target_link_libraries(proot PRIVATE talloc)
target_link_options(proot PRIVATE -pie "LINKER:-z,noexecstack")
if(ANDROID)
    target_link_options(proot PRIVATE "LINKER:-z,max-page-size=16384")
endif()
set_target_properties(proot PROPERTIES
    OUTPUT_NAME "libproot.so"
    SUFFIX ""
    C_STANDARD 11
    POSITION_INDEPENDENT_CODE ON
    RUNTIME_OUTPUT_DIRECTORY "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}")
