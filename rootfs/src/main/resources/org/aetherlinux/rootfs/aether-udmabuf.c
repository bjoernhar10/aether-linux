/* Aether Linux: /dev/udmabuf für Prozesse ohne Kernel-udmabuf (GPL-2.0-or-later).
 *
 * KWin 6.8 rendert ohne GPU nur mit Mesa llvmpipe auf einem "Software-Gerät", und das gibt
 * es nur, wenn /dev/udmabuf existiert (KWin GpuManager). udmabuf macht aus einem memfd einen
 * dma-buf; KWin und llvmpipe greifen auf den Speicher aber ausschließlich per mmap zu. Android
 * gibt Apps kein /dev/udmabuf. Diese Bibliothek (LD_PRELOAD, nur in der Plasma-Sitzung) bildet
 * das Gerät nach: open("/dev/udmabuf") liefert /dev/null, UDMABUF_CREATE liefert ein Duplikat
 * des memfd (gleicher Speicher, mmap-bar), DMA_BUF_IOCTL_SYNC auf einem memfd ist ein No-op.
 * Keine Grafik wird simuliert – gerendert wird von llvmpipe in echten Speicher.
 */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/stat.h>
#include <unistd.h>

struct udmabuf_create { uint32_t memfd, flags; uint64_t offset, size; };
struct udmabuf_create_item { uint32_t memfd, pad; uint64_t offset, size; };
struct udmabuf_create_list { uint32_t flags, count; struct udmabuf_create_item list[]; };
struct dma_buf_sync { uint64_t flags; };
#define UDMABUF_FLAGS_CLOEXEC 0x01
#define UDMABUF_CREATE _IOW('u', 0x42, struct udmabuf_create)
#define UDMABUF_CREATE_LIST _IOW('u', 0x43, struct udmabuf_create_list)
#define DMA_BUF_IOCTL_SYNC _IOW('b', 0, struct dma_buf_sync)
#define DEVICE "/dev/udmabuf"

static int fake_fd = -1;

static int is_memfd(int fd)
{
	char link[64], target[64];
	snprintf(link, sizeof(link), "/proc/self/fd/%d", fd);
	ssize_t n = readlink(link, target, sizeof(target) - 1);
	return n > 6 && strncmp(target, "/memfd:", 7) == 0;
}

static int open_device(int flags)
{
	int (*real_open)(const char *, int, ...) = (int (*)(const char *, int, ...)) dlsym(RTLD_NEXT, "open");
	int fd = real_open("/dev/null", O_RDWR | (flags & O_CLOEXEC));
	if (fd >= 0) fake_fd = fd;
	return fd;
}

static int is_device(const char *path) { return path && strcmp(path, DEVICE) == 0; }

#define OPEN_WRAPPER(name, ...) \
	int name(const char *path, int flags, ...) { \
		mode_t mode = 0; \
		if (flags & (O_CREAT | O_TMPFILE)) { va_list ap; va_start(ap, flags); mode = va_arg(ap, mode_t); va_end(ap); } \
		if (is_device(path)) return open_device(flags); \
		int (*real)(const char *, int, ...) = (int (*)(const char *, int, ...)) dlsym(RTLD_NEXT, #name); \
		return real(path, flags, mode); \
	}
OPEN_WRAPPER(open)
OPEN_WRAPPER(open64)

#define OPENAT_WRAPPER(name) \
	int name(int dirfd, const char *path, int flags, ...) { \
		mode_t mode = 0; \
		if (flags & (O_CREAT | O_TMPFILE)) { va_list ap; va_start(ap, flags); mode = va_arg(ap, mode_t); va_end(ap); } \
		if (is_device(path)) return open_device(flags); \
		int (*real)(int, const char *, int, ...) = (int (*)(int, const char *, int, ...)) dlsym(RTLD_NEXT, #name); \
		return real(dirfd, path, flags, mode); \
	}
OPENAT_WRAPPER(openat)
OPENAT_WRAPPER(openat64)

int ioctl(int fd, unsigned long request, ...)
{
	va_list ap;
	va_start(ap, request);
	void *arg = va_arg(ap, void *);
	va_end(ap);
	if (fd >= 0 && fd == fake_fd && request == UDMABUF_CREATE) {
		const struct udmabuf_create *c = arg;
		if (c->offset != 0 || !is_memfd((int) c->memfd)) { errno = EINVAL; return -1; }
		return fcntl((int) c->memfd, (c->flags & UDMABUF_FLAGS_CLOEXEC) ? F_DUPFD_CLOEXEC : F_DUPFD, 0);
	}
	if (fd >= 0 && fd == fake_fd && request == UDMABUF_CREATE_LIST) {
		const struct udmabuf_create_list *l = arg;
		/* Nur ein Stück ab Offset 0 lässt sich als memfd darstellen. */
		if (l->count != 1 || l->list[0].offset != 0 || !is_memfd((int) l->list[0].memfd)) { errno = EINVAL; return -1; }
		return fcntl((int) l->list[0].memfd, (l->flags & UDMABUF_FLAGS_CLOEXEC) ? F_DUPFD_CLOEXEC : F_DUPFD, 0);
	}
	if (request == DMA_BUF_IOCTL_SYNC && is_memfd(fd)) return 0; /* CPU-Speicher: nichts zu synchronisieren */
	int (*real_ioctl)(int, unsigned long, ...) = (int (*)(int, unsigned long, ...)) dlsym(RTLD_NEXT, "ioctl");
	return real_ioctl(fd, request, arg);
}

