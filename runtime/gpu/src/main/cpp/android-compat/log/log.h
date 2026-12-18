/* Aether Linux: Ersatz für den AOSP-internen Header <log/log.h> (nur NDK-API). */
#pragma once
#include <android/log.h>
#define LOG_PRI(prio, tag, ...) __android_log_print(prio, tag, __VA_ARGS__)
