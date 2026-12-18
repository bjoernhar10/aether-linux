# GPU-Werkzeuge der App (ADR-044), beide als ausführbare PIE-Programme mit Dateinamen lib*.so
# (nur nativeLibraryDir darf execve(), siehe runtime/nativeprobe):
#   libaethergpuinfo.so  Geräteanalyse: EGL, OpenGL ES (Rendertest), Vulkan, AHardwareBuffer
#   libaethervirgl.so    VirGL-vtest-Server: virglrenderer 1.3.0 auf dem Android-GLES-Treiber;
#                        Mesa im Gast (GALLIUM_DRIVER=virpipe) rendert darüber auf der GPU.
cmake_minimum_required(VERSION 3.22)
project(aethergpu LANGUAGES C)

find_package(Python3 REQUIRED COMPONENTS Interpreter)

set(TP "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../third_party")
set(EPOXY "${TP}/libepoxy")
set(VIRGL "${TP}/virglrenderer")
set(GEN "${CMAKE_CURRENT_BINARY_DIR}/gen")
file(MAKE_DIRECTORY "${GEN}/epoxy")

set(COMMON_LINK -pie -Wl,-z,max-page-size=16384 -Wl,-z,noexecstack)

# ---- Geräteanalyse -------------------------------------------------------------------
add_executable(aethergpuinfo aether_gpuinfo.c)
target_link_libraries(aethergpuinfo PRIVATE EGL GLESv3 nativewindow dl)

# ---- libepoxy 1.5.10 (MIT): Dispatch-Tabellen aus den Khronos-Registern erzeugen -----
foreach(api gl egl)
  add_custom_command(
    OUTPUT "${GEN}/${api}_generated_dispatch.c" "${GEN}/epoxy/${api}_generated.h"
    COMMAND Python3::Interpreter "${EPOXY}/src/gen_dispatch.py" --source --header
            --outputdir "${GEN}" "${EPOXY}/registry/${api}.xml"
    COMMAND ${CMAKE_COMMAND} -E rename "${GEN}/${api}_generated.h" "${GEN}/epoxy/${api}_generated.h"
    DEPENDS "${EPOXY}/src/gen_dispatch.py" "${EPOXY}/registry/${api}.xml"
    VERBATIM)
endforeach()
file(WRITE "${GEN}/config.h" "#pragma once\n#define ENABLE_EGL 1\n#define ENABLE_GLX 0\n#define ENABLE_X11 0\n#define HAVE_KHRPLATFORM_H\n")
add_library(epoxy STATIC
  "${EPOXY}/src/dispatch_common.c" "${EPOXY}/src/dispatch_egl.c"
  "${GEN}/gl_generated_dispatch.c" "${GEN}/egl_generated_dispatch.c")
target_include_directories(epoxy PUBLIC "${EPOXY}/include" "${GEN}" PRIVATE "${EPOXY}/src")
target_compile_options(epoxy PRIVATE -w)

# ---- virglrenderer 1.3.0 (MIT) mit vtest-Server --------------------------------------
set(VS "${VIRGL}/src")
add_executable(aethervirgl
  ${VS}/gallium/auxiliary/cso_cache/cso_cache.c ${VS}/gallium/auxiliary/cso_cache/cso_hash.c
  ${VS}/gallium/auxiliary/tgsi/tgsi_build.c ${VS}/gallium/auxiliary/tgsi/tgsi_dump.c
  ${VS}/gallium/auxiliary/tgsi/tgsi_info.c ${VS}/gallium/auxiliary/tgsi/tgsi_iterate.c
  ${VS}/gallium/auxiliary/tgsi/tgsi_parse.c ${VS}/gallium/auxiliary/tgsi/tgsi_sanity.c
  ${VS}/gallium/auxiliary/tgsi/tgsi_scan.c ${VS}/gallium/auxiliary/tgsi/tgsi_strings.c
  ${VS}/gallium/auxiliary/tgsi/tgsi_text.c ${VS}/gallium/auxiliary/tgsi/tgsi_util.c
  ${VS}/gallium/auxiliary/util/u_debug_describe.c ${VS}/gallium/auxiliary/util/u_format.c
  ${VS}/gallium/auxiliary/util/u_hash_table.c ${VS}/gallium/auxiliary/util/u_texture.c
  ${VIRGL}/generated/u_format_table.c
  ${VS}/mesa/util/anon_file.c ${VS}/mesa/util/bitscan.c ${VS}/mesa/util/hash_table.c
  ${VS}/mesa/util/os_file.c ${VS}/mesa/util/os_misc.c ${VS}/mesa/util/ralloc.c
  ${VS}/mesa/util/u_cpu_detect.c ${VS}/mesa/util/u_debug.c ${VS}/mesa/util/u_math.c
  ${VS}/virgl_context.c ${VS}/virgl_fence.c ${VS}/virgl_resource.c ${VS}/virgl_util.c ${VS}/virglrenderer.c
  ${VS}/vrend/iov.c ${VS}/vrend/vrend_blitter.c ${VS}/vrend/vrend_debug.c ${VS}/vrend/vrend_decode.c
  ${VS}/vrend/vrend_formats.c ${VS}/vrend/vrend_object.c ${VS}/vrend/vrend_renderer.c
  ${VS}/vrend/vrend_shader.c ${VS}/vrend/vrend_tweaks.c ${VS}/vrend/vrend_winsys.c
  ${VIRGL}/vtest/threadpool.c ${VIRGL}/vtest/util.c ${VIRGL}/vtest/vtest_main.c
  ${VIRGL}/vtest/vtest_renderer.c ${VIRGL}/vtest/vtest_server.c ${VIRGL}/vtest/vtest_shm.c
  aether_egl.c)
target_include_directories(aethervirgl PRIVATE
  "${CMAKE_CURRENT_SOURCE_DIR}" "${CMAKE_CURRENT_SOURCE_DIR}/android-compat"
  "${VIRGL}/generated" "${VS}" "${VS}/gallium/include" "${VS}/gallium/auxiliary"
  "${VS}/gallium/auxiliary/util" "${VS}/mesa" "${VS}/mesa/compat" "${VS}/mesa/pipe" "${VS}/mesa/util"
  "${VS}/vrend" "${VS}/venus" "${VS}/drm" "${VS}/drm/drm-uapi" "${VIRGL}/vtest")
target_compile_definitions(aethervirgl PRIVATE AETHER_ANDROID_EGL HAVE_CONFIG_H=1 _GNU_SOURCE)
target_compile_options(aethervirgl PRIVATE -imacros "${VIRGL}/generated/config.h" -std=gnu11 -O2
  -fvisibility=hidden -fno-strict-aliasing -Wno-unused-parameter -Wno-sign-compare
  -Wno-missing-field-initializers -Wno-unused-function -Wno-unused-variable)
target_link_libraries(aethervirgl PRIVATE epoxy log m dl)

foreach(t aethergpuinfo aethervirgl)
  set_target_properties(${t} PROPERTIES
    OUTPUT_NAME "lib${t}.so" SUFFIX "" C_STANDARD 11 POSITION_INDEPENDENT_CODE ON
    RUNTIME_OUTPUT_DIRECTORY "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}")
  target_link_options(${t} PRIVATE ${COMMON_LINK})
endforeach()
target_compile_options(aethergpuinfo PRIVATE -Wall -Wextra -Werror -O2)
