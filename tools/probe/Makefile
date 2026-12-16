# Aether Linux — Machbarkeits-Sonde
#
#   make host        # nativer Build für den Entwicklungsrechner
#   make aarch64     # statischer ARM64-Build (glibc), testbar mit qemu-aarch64
#   make android     # ARM64-Build mit Android-NDK (NDK=/pfad/zum/ndk)
#
# Der Android-Build heißt bewusst libaetherprobe.so: Nur Dateien in
# nativeLibraryDir dürfen von Apps mit targetSdk >= 29 per execve()
# gestartet werden (siehe docs/FEASIBILITY.md, Abschnitt W^X).

CFLAGS ?= -O2 -Wall -Wextra -std=c11
OUT    ?= build
NDK    ?=
API    ?= 29

.PHONY: all host aarch64 android test-host test-aarch64 clean

all: host

$(OUT):
	mkdir -p $(OUT)

host: | $(OUT)
	$(CC) $(CFLAGS) -o $(OUT)/aether-probe-host aether-probe.c

aarch64: | $(OUT)
	aarch64-linux-gnu-gcc $(CFLAGS) -static -o $(OUT)/aether-probe-aarch64 aether-probe.c

android: | $(OUT)
	@test -n "$(NDK)" || (echo "NDK=/pfad/zum/android-ndk setzen" && false)
	$(NDK)/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android$(API)-clang \
		$(CFLAGS) -fPIE -pie -Wl,-z,max-page-size=16384 \
		-o $(OUT)/libaetherprobe.so aether-probe.c

test-host: host
	mkdir -p $(OUT)/work && $(OUT)/aether-probe-host $(OUT)/work

test-aarch64: aarch64
	mkdir -p $(OUT)/work && qemu-aarch64-static $(OUT)/aether-probe-aarch64 $(OUT)/work

clean:
	rm -rf $(OUT)
