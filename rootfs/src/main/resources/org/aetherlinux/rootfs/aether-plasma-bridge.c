/* Aether Linux: RFB-Brücke für die KDE-Plasma-Sitzung (GPL-3.0-or-later).
 *
 * KWin läuft ohne GPU mit dem virtuellen Backend (ADR-043). Sein Bild gibt es nur über KWins
 * eigene Schnittstellen; diese Brücke macht daraus einen RFB-Server auf einem Unix-Socket, den
 * der Desktop-Viewer der App unverändert benutzt (wie bei Xvnc):
 *
 *   Bild:    org.kde.KWin.ScreenShot2.CaptureScreen (Rohdaten über eine Pipe) → RFB Raw, nur
 *            geänderte 64×64-Kacheln; ohne Änderung wird die Abfragerate gesenkt.
 *   Eingabe: KWin EIS (org.kde.KWin.EIS.RemoteDesktop.connectToEIS, libei): absoluter Zeiger,
 *            Tasten/Rad, Tastatur als Keysyms (EI-Text-Fähigkeit) – KWin ordnet sie dem
 *            eingestellten Tastaturlayout zu.
 *   Zugang:  Unix-Socket 0600 im privaten Display-Verzeichnis + VNC-Passwort (wie Xvnc).
 *
 *   Größe:   SetDesktopSize → kscreen-doctor (eigener Modus am virtuellen Ausgang); ändert KWin
 *            die Größe, meldet die Brücke sie per ExtendedDesktopSize/DesktopSize (ADR-045).
 *   Ablage:  Klipper (org.kde.klipper, D-Bus) ↔ RFB Extended Clipboard (UTF-8, zlib).
 *   Bild per Shared Memory: kündigt der Client die Pseudo-Kodierung AETHER_SHM an, liegt das Bild
 *            in fb.shm neben dem Socket (0600); Rechtecke kommen dann ohne Pixeldaten. Der Client
 *            liest sie, bevor er das nächste Update anfordert; erst danach schreibt die Brücke.
 *
 * Aufruf: aether-plasma-bridge SOCKET PASSWORTDATEI AUSGABE FPS SKALIERUNG
 * Ein Client zur Zeit.
 */
#define _GNU_SOURCE
#define OPENSSL_API_COMPAT 0x10100000L /* DES nur für das VNC-Altverfahren */
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <libei.h>
#include <openssl/des.h>
#include <openssl/rand.h>
#include <poll.h>
#include <signal.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <dirent.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#include <sys/wait.h>
#include <systemd/sd-bus.h>
#include <time.h>
#include <unistd.h>
#include <zlib.h>

#define TILE 64
#define ENC_DESKTOP_SIZE (-223)
#define ENC_EXTENDED_DESKTOP_SIZE (-308)
#define ENC_EXTENDED_CLIPBOARD ((int32_t) 0xC0A1E5CE)
#define ENC_AETHER_SHM ((int32_t) 0x41455301) /* privat: Pixel liegen in fb.shm */
#define CLIP_MAX (10u << 20)
#define EXT_TEXT 1u
#define EXT_CAPS (1u << 24)
#define EXT_REQUEST (1u << 25)
#define EXT_PEEK (1u << 26)
#define EXT_NOTIFY (1u << 27)
#define EXT_PROVIDE (1u << 28)
#define BTN_LEFT 0x110
#define BTN_RIGHT 0x111
#define BTN_MIDDLE 0x112

static void logf_(const char *fmt, ...)
{
	va_list ap;
	va_start(ap, fmt);
	fputs("[aether-plasma-bridge] ", stderr);
	vfprintf(stderr, fmt, ap);
	fputc('\n', stderr);
	va_end(ap);
}

static uint64_t now_ms(void)
{
	struct timespec ts;
	clock_gettime(CLOCK_MONOTONIC, &ts);
	return (uint64_t) ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}

/* ---- Ein-/Ausgabe ------------------------------------------------------------------ */

static int read_full(int fd, void *buf, size_t len)
{
	uint8_t *p = buf;
	while (len > 0) {
		ssize_t n = read(fd, p, len);
		if (n < 0 && errno == EINTR) continue;
		if (n <= 0) return -1;
		p += n;
		len -= (size_t) n;
	}
	return 0;
}

static int write_full(int fd, const void *buf, size_t len)
{
	const uint8_t *p = buf;
	while (len > 0) {
		ssize_t n = write(fd, p, len);
		if (n < 0 && errno == EINTR) continue;
		if (n <= 0) return -1;
		p += n;
		len -= (size_t) n;
	}
	return 0;
}

static void put16(uint8_t *p, uint16_t v) { p[0] = v >> 8; p[1] = v; }
static void put32(uint8_t *p, uint32_t v) { p[0] = v >> 24; p[1] = v >> 16; p[2] = v >> 8; p[3] = v; }
static uint16_t get16(const uint8_t *p) { return (uint16_t) (p[0] << 8 | p[1]); }
static uint32_t get32(const uint8_t *p) { return (uint32_t) p[0] << 24 | (uint32_t) p[1] << 16 | (uint32_t) p[2] << 8 | p[3]; }

/* ---- VNC-Authentifizierung (DES mit bitgespiegelten Schlüsselbytes) --------------- */

static uint8_t reverse_bits(uint8_t b)
{
	b = (uint8_t) ((b & 0xF0) >> 4 | (b & 0x0F) << 4);
	b = (uint8_t) ((b & 0xCC) >> 2 | (b & 0x33) << 2);
	return (uint8_t) ((b & 0xAA) >> 1 | (b & 0x55) << 1);
}

static void des_block(const uint8_t key_raw[8], const uint8_t in[8], uint8_t out[8], int enc)
{
	DES_cblock key;
	DES_key_schedule ks;
	for (int i = 0; i < 8; i++) key[i] = reverse_bits(key_raw[i]);
	DES_set_key_unchecked(&key, &ks);
	DES_ecb_encrypt((const_DES_cblock *) in, (DES_cblock *) out, &ks, enc);
}

/* Passwortdatei im Format von vncpasswd -f (mit festem Schlüssel verschlüsselt). */
static int load_password(const char *path, uint8_t password[8])
{
	static const uint8_t fixed[8] = { 23, 82, 107, 6, 35, 78, 88, 7 };
	uint8_t enc[8];
	int fd = open(path, O_RDONLY | O_CLOEXEC);
	if (fd < 0) return -1;
	int r = read_full(fd, enc, 8);
	close(fd);
	if (r < 0) return -1;
	des_block(fixed, enc, password, DES_DECRYPT);
	return 0;
}

/* ---- KWin: Bild über ScreenShot2 ------------------------------------------------- */

struct frame {
	uint32_t width, height, stride, format;
	uint8_t *data;
	size_t size;
};

static int read_reply_dict(sd_bus_message *m, struct frame *f)
{
	int r = sd_bus_message_enter_container(m, 'a', "{sv}");
	if (r < 0) return r;
	while ((r = sd_bus_message_enter_container(m, 'e', "sv")) > 0) {
		const char *key;
		if ((r = sd_bus_message_read(m, "s", &key)) < 0) return r;
		uint32_t *target = NULL;
		if (!strcmp(key, "width")) target = &f->width;
		else if (!strcmp(key, "height")) target = &f->height;
		else if (!strcmp(key, "stride")) target = &f->stride;
		else if (!strcmp(key, "format")) target = &f->format;
		if (target) {
			if ((r = sd_bus_message_read(m, "v", "u", target)) < 0) return r;
		} else if ((r = sd_bus_message_skip(m, "v")) < 0) {
			return r;
		}
		if ((r = sd_bus_message_exit_container(m)) < 0) return r;
	}
	if (r < 0) return r;
	return sd_bus_message_exit_container(m);
}

static int capture(sd_bus *bus, const char *output, int native, struct frame *f)
{
	sd_bus_error error = SD_BUS_ERROR_NULL;
	sd_bus_message *call = NULL, *reply = NULL;
	int fds[2], r;
	if (pipe2(fds, O_CLOEXEC) < 0) return -errno;
	r = sd_bus_message_new_method_call(bus, &call, "org.kde.KWin.ScreenShot2", "/org/kde/KWin/ScreenShot2",
					   "org.kde.KWin.ScreenShot2", "CaptureScreen");
	if (r >= 0) r = sd_bus_message_append(call, "s", output);
	if (r >= 0) r = sd_bus_message_append(call, "a{sv}", 2, "include-cursor", "b", 1, "native-resolution", "b", native);
	if (r >= 0) r = sd_bus_message_append(call, "h", fds[1]);
	if (r >= 0) r = sd_bus_call(bus, call, 10 * 1000 * 1000, &error, &reply);
	close(fds[1]);
	if (r < 0) {
		logf_("CaptureScreen: %s", error.message ? error.message : strerror(-r));
		goto out;
	}
	struct frame meta = { 0 };
	if ((r = read_reply_dict(reply, &meta)) < 0) goto out;
	size_t size = (size_t) meta.stride * meta.height;
	if (meta.width == 0 || meta.height == 0 || meta.stride < meta.width * 4 || size > (64u << 20)) {
		r = -EPROTO;
		goto out;
	}
	if (size != f->size) {
		free(f->data);
		f->data = malloc(size);
		f->size = f->data ? size : 0;
		if (!f->data) { r = -ENOMEM; goto out; }
	}
	f->width = meta.width; f->height = meta.height; f->stride = meta.stride; f->format = meta.format;
	r = read_full(fds[0], f->data, size) < 0 ? -EIO : 0;
out:
	close(fds[0]);
	sd_bus_message_unref(call);
	sd_bus_message_unref(reply);
	sd_bus_error_free(&error);
	return r;
}

/* ---- KWin: Eingabe über EIS ---------------------------------------------------------- */

struct input {
	struct ei *ei;
	struct ei_device *absolute, *text, *keyboard;
	uint32_t sequence;
	int buttons;
	double scale; /* physische Pixel je logischem Pixel (EIS-Regionen sind logisch) */
};

static int connect_eis(sd_bus *bus, struct input *in)
{
	sd_bus_error error = SD_BUS_ERROR_NULL;
	sd_bus_message *reply = NULL;
	int fd = -1, cookie = 0;
	int r = sd_bus_call_method(bus, "org.kde.KWin", "/org/kde/KWin/EIS/RemoteDesktop", "org.kde.KWin.EIS.RemoteDesktop",
				   "connectToEIS", &error, &reply, "i", 1 | 2 | 4);
	if (r >= 0) r = sd_bus_message_read(reply, "hi", &fd, &cookie);
	if (r < 0) {
		logf_("connectToEIS: %s", error.message ? error.message : strerror(-r));
		sd_bus_error_free(&error);
		sd_bus_message_unref(reply);
		return r;
	}
	fd = fcntl(fd, F_DUPFD_CLOEXEC, 3);
	sd_bus_message_unref(reply);
	in->ei = ei_new_sender(NULL);
	ei_configure_name(in->ei, "Aether Linux");
	r = ei_setup_backend_fd(in->ei, fd);
	if (r < 0) logf_("ei_setup_backend_fd: %s", strerror(-r));
	return r;
}

static void handle_ei(struct input *in)
{
	struct ei_event *e;
	ei_dispatch(in->ei);
	while ((e = ei_get_event(in->ei)) != NULL) {
		struct ei_device *d = ei_event_get_device(e);
		switch (ei_event_get_type(e)) {
		case EI_EVENT_SEAT_ADDED:
			ei_seat_bind_capabilities(ei_event_get_seat(e), EI_DEVICE_CAP_POINTER_ABSOLUTE, EI_DEVICE_CAP_BUTTON,
						  EI_DEVICE_CAP_SCROLL, EI_DEVICE_CAP_KEYBOARD, EI_DEVICE_CAP_TEXT, NULL);
			break;
		case EI_EVENT_DEVICE_ADDED:
			if (ei_device_has_capability(d, EI_DEVICE_CAP_POINTER_ABSOLUTE) && !in->absolute) in->absolute = ei_device_ref(d);
			if (ei_device_has_capability(d, EI_DEVICE_CAP_TEXT) && !in->text) in->text = ei_device_ref(d);
			if (ei_device_has_capability(d, EI_DEVICE_CAP_KEYBOARD) && !in->keyboard) in->keyboard = ei_device_ref(d);
			break;
		case EI_EVENT_DEVICE_RESUMED:
			ei_device_start_emulating(d, ++in->sequence);
			break;
		case EI_EVENT_DEVICE_REMOVED:
			if (d == in->absolute) { ei_device_unref(in->absolute); in->absolute = NULL; }
			if (d == in->text) { ei_device_unref(in->text); in->text = NULL; }
			if (d == in->keyboard) { ei_device_unref(in->keyboard); in->keyboard = NULL; }
			break;
		case EI_EVENT_DISCONNECT:
			logf_("EIS getrennt");
			break;
		default:
			break;
		}
		ei_event_unref(e);
	}
}

static void pointer_event(struct input *in, int mask, int x, int y)
{
	struct ei_device *d = in->absolute;
	if (!d) return;
	uint64_t t = ei_now(in->ei);
	ei_device_pointer_motion_absolute(d, x / in->scale, y / in->scale);
	static const struct { int bit; uint32_t code; } buttons[] = { { 1, BTN_LEFT }, { 2, BTN_MIDDLE }, { 4, BTN_RIGHT } };
	for (size_t i = 0; i < sizeof(buttons) / sizeof(buttons[0]); i++) {
		int was = in->buttons & buttons[i].bit, is = mask & buttons[i].bit;
		if (was != is) ei_device_button_button(d, buttons[i].code, is != 0);
	}
	/* Rad: Bit 3/4 hoch/runter, 5/6 links/rechts – je Druck eine Raste (120). */
	if ((mask & 8) && !(in->buttons & 8)) ei_device_scroll_discrete(d, 0, -120);
	if ((mask & 16) && !(in->buttons & 16)) ei_device_scroll_discrete(d, 0, 120);
	if ((mask & 32) && !(in->buttons & 32)) ei_device_scroll_discrete(d, -120, 0);
	if ((mask & 64) && !(in->buttons & 64)) ei_device_scroll_discrete(d, 120, 0);
	in->buttons = mask;
	ei_device_frame(d, t);
}

static void key_event(struct input *in, uint32_t keysym, int down)
{
	if (!in->text) return; /* ohne Text-Fähigkeit keine Zuordnung Keysym → Taste */
	ei_device_text_keysym(in->text, keysym, down != 0);
	ei_device_frame(in->text, ei_now(in->ei));
}

/* ---- RFB-Server ------------------------------------------------------------------ */

struct client {
	int fd;
	int rshift, gshift, bshift, big_endian;
	int want_update, incremental;
	uint8_t *last; /* zuletzt gesendetes Bild im Client-Format (bei SHM: die gemeinsame Datei) */
	uint32_t width, height;
	int eds, ds, ext_clip, shm;  /* vom Client angekündigte Kodierungen */
	int announce_size;          /* (Extended)DesktopSize im nächsten Update senden */
	char *clip_pending;         /* Linux-Text, auf dessen Anforderung (EXT_REQUEST) der Client wartet */
};

static char shm_path[PATH_MAX];
static size_t shm_size;

/* Bildpuffer: bei SHM die Datei fb.shm, sonst Heap. */
static uint8_t *alloc_last(struct client *c)
{
	size_t size = (size_t) c->width * c->height * 4;
	if (!c->shm) return calloc(1, size);
	int fd = open(shm_path, O_RDWR | O_CREAT | O_CLOEXEC | O_NOFOLLOW, 0600);
	if (fd < 0 || ftruncate(fd, (off_t) size) < 0) { if (fd >= 0) close(fd); c->shm = 0; return calloc(1, size); }
	void *p = mmap(NULL, size, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
	close(fd);
	if (p == MAP_FAILED) { c->shm = 0; return calloc(1, size); }
	memset(p, 0, size);
	shm_size = size;
	return p;
}

static void free_last(struct client *c)
{
	if (!c->last) return;
	if (c->shm) munmap(c->last, shm_size); else free(c->last);
	c->last = NULL;
}

static int rfb_handshake(struct client *c, const uint8_t password[8], const struct frame *f)
{
	uint8_t buf[64], challenge[16], response[16], expected[16];
	if (write_full(c->fd, "RFB 003.008\n", 12) < 0 || read_full(c->fd, buf, 12) < 0) return -1;
	if (memcmp(buf, "RFB 003.008\n", 12) != 0) return -1;
	buf[0] = 1; buf[1] = 2; /* nur VNC-Authentifizierung */
	if (write_full(c->fd, buf, 2) < 0 || read_full(c->fd, buf, 1) < 0 || buf[0] != 2) return -1;
	if (RAND_bytes(challenge, sizeof(challenge)) != 1) return -1;
	if (write_full(c->fd, challenge, 16) < 0 || read_full(c->fd, response, 16) < 0) return -1;
	des_block(password, challenge, expected, DES_ENCRYPT);
	des_block(password, challenge + 8, expected + 8, DES_ENCRYPT);
	if (CRYPTO_memcmp(expected, response, 16) != 0) {
		static const char reason[] = "Authentication failed";
		put32(buf, 1); put32(buf + 4, sizeof(reason) - 1);
		write_full(c->fd, buf, 8); write_full(c->fd, reason, sizeof(reason) - 1);
		return -1;
	}
	put32(buf, 0);
	if (write_full(c->fd, buf, 4) < 0 || read_full(c->fd, buf, 1) < 0) return -1; /* ClientInit */
	static const char name[] = "Aether Linux – KDE Plasma";
	uint8_t init[24];
	put16(init, (uint16_t) f->width); put16(init + 2, (uint16_t) f->height);
	/* Servervorschlag: 32 bpp, Tiefe 24, Little Endian, True Color, R<<16 G<<8 B */
	init[4] = 32; init[5] = 24; init[6] = 0; init[7] = 1;
	put16(init + 8, 255); put16(init + 10, 255); put16(init + 12, 255);
	init[14] = 16; init[15] = 8; init[16] = 0; memset(init + 17, 0, 3);
	put32(init + 20, sizeof(name) - 1);
	if (write_full(c->fd, init, 24) < 0 || write_full(c->fd, name, sizeof(name) - 1) < 0) return -1;
	c->rshift = 16; c->gshift = 8; c->bshift = 0; c->big_endian = 0;
	c->width = f->width; c->height = f->height;
	return 0;
}

/* Wandelt eine Zeile von KWins Format ins Client-Format (32 bpp). */
static void convert_row(const struct client *c, const uint8_t *src, uint32_t format, uint8_t *dst, uint32_t n)
{
	for (uint32_t i = 0; i < n; i++, src += 4, dst += 4) {
		uint32_t r, g, b;
		if (format >= 16 && format <= 18) { r = src[0]; g = src[1]; b = src[2]; } /* RGBX/RGBA8888 */
		else { b = src[0]; g = src[1]; r = src[2]; }                               /* (A)RGB32, Little Endian */
		uint32_t p = r << c->rshift | g << c->gshift | b << c->bshift;
		/* Unbenutztes Byte = 0xFF: der Client übernimmt die Pixel dann unverändert als ARGB. */
		if (c->rshift <= 16 && c->gshift <= 16 && c->bshift <= 16) p |= 0xFF000000u;
		if (c->big_endian) { dst[0] = p >> 24; dst[1] = p >> 16; dst[2] = p >> 8; dst[3] = p; }
		else { dst[0] = p; dst[1] = p >> 8; dst[2] = p >> 16; dst[3] = p >> 24; }
	}
}

/* Sendet geänderte Kacheln; liefert die Zahl gesendeter Kacheln oder -1. */
static int send_update(struct client *c, const struct frame *f, int full)
{
	uint32_t w = c->width < f->width ? c->width : f->width, h = c->height < f->height ? c->height : f->height;
	size_t row = (size_t) c->width * 4;
	if (!c->last) c->last = alloc_last(c);
	if (!c->last) return -1;
	uint32_t tiles_x = (w + TILE - 1) / TILE, tiles_y = (h + TILE - 1) / TILE;
	uint8_t *changed = calloc((size_t) tiles_x * tiles_y, 1);
	uint8_t *line = malloc(row);
	if (!changed || !line) { free(changed); free(line); return -1; }
	int count = 0;
	for (uint32_t y = 0; y < h; y++) {
		convert_row(c, f->data + (size_t) y * f->stride, f->format, line, w);
		uint8_t *old = c->last + (size_t) y * row;
		for (uint32_t tx = 0; tx < tiles_x; tx++) {
			uint32_t x0 = tx * TILE, n = (x0 + TILE > w ? w - x0 : TILE) * 4;
			if (full || memcmp(old + x0 * 4, line + x0 * 4, n) != 0) {
				uint8_t *flag = &changed[(y / TILE) * tiles_x + tx];
				if (!*flag) { *flag = 1; count++; }
				memcpy(old + x0 * 4, line + x0 * 4, n);
			}
		}
	}
	free(line);
	if (count == 0 && !c->announce_size) { free(changed); return 0; }
	int sizes = c->announce_size && (c->eds || c->ds);
	uint8_t head[4] = { 0, 0 };
	put16(head + 2, (uint16_t) (count + sizes));
	int r = write_full(c->fd, head, 4);
	if (r == 0 && sizes) {
		/* ExtendedDesktopSize: Grund 0 (Server), Status 0, ein Bildschirm (ID 0) */
		uint8_t eds[12 + 4 + 16] = { 0 };
		put16(eds + 4, (uint16_t) c->width); put16(eds + 6, (uint16_t) c->height);
		put32(eds + 8, (uint32_t) (c->eds ? ENC_EXTENDED_DESKTOP_SIZE : ENC_DESKTOP_SIZE));
		eds[12] = 1;
		put16(eds + 16 + 8, (uint16_t) c->width); put16(eds + 16 + 10, (uint16_t) c->height);
		r = write_full(c->fd, eds, c->eds ? sizeof(eds) : 12);
	}
	c->announce_size = 0;
	for (uint32_t ty = 0; r == 0 && ty < tiles_y; ty++) {
		for (uint32_t tx = 0; r == 0 && tx < tiles_x; tx++) {
			if (!changed[ty * tiles_x + tx]) continue;
			uint32_t x0 = tx * TILE, y0 = ty * TILE;
			uint32_t tw = x0 + TILE > w ? w - x0 : TILE, th = y0 + TILE > h ? h - y0 : TILE;
			uint8_t rect[12];
			put16(rect, (uint16_t) x0); put16(rect + 2, (uint16_t) y0);
			put16(rect + 4, (uint16_t) tw); put16(rect + 6, (uint16_t) th);
			put32(rect + 8, c->shm ? (uint32_t) ENC_AETHER_SHM : 0); /* SHM oder Raw */
			r = write_full(c->fd, rect, 12);
			for (uint32_t y = y0; r == 0 && !c->shm && y < y0 + th; y++)
				r = write_full(c->fd, c->last + (size_t) y * row + x0 * 4, (size_t) tw * 4);
		}
	}
	free(changed);
	return r == 0 ? count : -1;
}

/* ---- Größenänderung über kscreen-doctor --------------------------------------------- */

static const char *resize_output;
static uint32_t pending_w, pending_h, mode_w, mode_h;
static pid_t resize_pid;

static void resize_request(uint32_t w, uint32_t h)
{
	if (w < 320 || h < 240 || w > 8192 || h > 8192) return;
	pending_w = w & ~1u; pending_h = h & ~1u; /* gerade Größen */
}

/* Startet kscreen-doctor, wenn eine Größe ansteht und kein Lauf mehr aktiv ist. */
static void resize_run(void)
{
	if (!pending_w || (resize_pid > 0 && kill(resize_pid, 0) == 0)) return;
	uint32_t w = pending_w, h = pending_h;
	pending_w = pending_h = 0;
	if (w == mode_w && h == mode_h) return;
	const char *xdg = getenv("XDG_RUNTIME_DIR");
	char display[64] = "";
	DIR *d = xdg ? opendir(xdg) : NULL;
	for (struct dirent *e; d && (e = readdir(d)) != NULL;)
		if (!strncmp(e->d_name, "wayland-", 8) && !strchr(e->d_name, '.') && strlen(e->d_name) < sizeof(display)) {
			strcpy(display, e->d_name);
			break;
		}
	if (d) closedir(d);
	if (!display[0]) { logf_("Größenänderung: kein Wayland-Socket"); return; }
	char cmd[512];
	/* Neuen Modus anlegen und wählen; den vorigen eigenen Modus wieder entfernen. */
	int n = snprintf(cmd, sizeof(cmd),
		"kscreen-doctor output.%1$s.addCustomMode.%2$u.%3$u.60000.full >/dev/null 2>&1; "
		"kscreen-doctor output.%1$s.mode.%2$ux%3$u@60",
		resize_output, w, h);
	if (mode_w && n > 0 && (size_t) n < sizeof(cmd))
		snprintf(cmd + n, sizeof(cmd) - (size_t) n, " && kscreen-doctor output.%s.removeCustomMode.%u.%u.60000 >/dev/null 2>&1",
			 resize_output, mode_w, mode_h);
	pid_t pid = fork();
	if (pid == 0) {
		setenv("QT_QPA_PLATFORM", "wayland", 1);
		setenv("WAYLAND_DISPLAY", display, 1);
		execl("/bin/sh", "sh", "-c", cmd, (char *) NULL);
		_exit(127);
	}
	if (pid > 0) { resize_pid = pid; mode_w = w; mode_h = h; logf_("Größe %ux%u angefordert", w, h); }
}

/* ---- Zwischenablage: Klipper ↔ Extended Clipboard ------------------------------------ */

static sd_bus *clip_bus;
static char *clip_last; /* zuletzt synchronisierter Text (gegen Ping-Pong) */
static int clip_expecting; /* an Klipper gegeben, dort noch nicht gelesen: abweichende Antworten sind veraltet */

static void clip_remember(const char *text)
{
	free(clip_last);
	clip_last = strdup(text);
}

static void clip_to_klipper(const char *text)
{
	if (clip_last && !strcmp(clip_last, text)) return;
	clip_remember(text);
	clip_expecting = 1;
	logf_("Zwischenablage: Client → Klipper (%zu Bytes)", strlen(text));
	sd_bus_error error = SD_BUS_ERROR_NULL;
	if (sd_bus_call_method(clip_bus, "org.kde.klipper", "/klipper", "org.kde.klipper.klipper", "setClipboardContents",
			       &error, NULL, "s", text) < 0)
		logf_("Klipper: %s", error.message ? error.message : "nicht erreichbar");
	sd_bus_error_free(&error);
}

static void clip_from_latin1(const uint8_t *data, uint32_t size)
{
	char *utf8 = malloc((size_t) size * 2 + 1), *o = utf8;
	if (!utf8) return;
	for (uint32_t i = 0; i < size; i++) {
		if (data[i] < 0x80) *o++ = (char) data[i];
		else { *o++ = (char) (0xC0 | data[i] >> 6); *o++ = (char) (0x80 | (data[i] & 0x3F)); }
	}
	*o = 0;
	clip_to_klipper(utf8);
	free(utf8);
}

static int clip_write_ext(struct client *c, uint32_t flags, const uint8_t *body, uint32_t len)
{
	uint8_t head[12] = { 3 };
	put32(head + 4, (uint32_t) -(int32_t) (4 + len));
	put32(head + 8, flags);
	if (write_full(c->fd, head, 12) < 0) return -1;
	return len ? write_full(c->fd, body, len) : 0;
}

static void clip_send_caps(struct client *c)
{
	uint8_t limit[4];
	put32(limit, CLIP_MAX);
	clip_write_ext(c, EXT_CAPS | EXT_TEXT | EXT_REQUEST | EXT_PEEK | EXT_NOTIFY | EXT_PROVIDE, limit, 4);
}

static void clip_ext_message(struct client *c, const uint8_t *data, uint32_t size)
{
	if (size < 4) return;
	uint32_t flags = get32(data);
	if (flags & EXT_CAPS) return;
	if ((flags & EXT_NOTIFY) && (flags & EXT_TEXT)) { clip_write_ext(c, EXT_REQUEST | EXT_TEXT, NULL, 0); return; }
	if ((flags & EXT_REQUEST) && (flags & EXT_TEXT) && c->clip_pending) {
		/* Antwort: zlib( u32 Länge + Text mit CRLF und NUL ) */
		size_t n = strlen(c->clip_pending);
		uint8_t *raw = malloc(4 + n * 2 + 1);
		if (!raw) return;
		size_t k = 4;
		for (size_t i = 0; i < n; i++) {
			if (c->clip_pending[i] == '\n' && (i == 0 || c->clip_pending[i - 1] != '\r')) raw[k++] = '\r';
			raw[k++] = (uint8_t) c->clip_pending[i];
		}
		raw[k++] = 0;
		put32(raw, (uint32_t) (k - 4));
		uLongf zlen = compressBound(k);
		uint8_t *z = malloc(zlen);
		if (z && compress(z, &zlen, raw, k) == Z_OK) clip_write_ext(c, EXT_PROVIDE | EXT_TEXT, z, (uint32_t) zlen);
		free(z);
		free(raw);
		return;
	}
	if ((flags & EXT_PEEK)) { clip_write_ext(c, EXT_NOTIFY | (c->clip_pending ? EXT_TEXT : 0), NULL, 0); return; }
	if ((flags & EXT_PROVIDE) && (flags & EXT_TEXT)) {
		uint8_t *out = malloc(CLIP_MAX + 8);
		if (!out) return;
		z_stream zs = { .next_in = (Bytef *) data + 4, .avail_in = size - 4, .next_out = out, .avail_out = CLIP_MAX + 4 };
		if (inflateInit(&zs) == Z_OK) {
			int zr = inflate(&zs, Z_FINISH);
			uint32_t got = (uint32_t) zs.total_out;
			inflateEnd(&zs);
			if ((zr == Z_STREAM_END || zr == Z_OK || zr == Z_BUF_ERROR) && got >= 4) {
				uint32_t len = get32(out);
				if (len > got - 4) len = got - 4;
				char *text = (char *) out + 4, *w = text;
				for (uint32_t i = 0; i < len && text[i]; i++) if (text[i] != '\r') *w++ = text[i];
				*w = 0;
				clip_to_klipper(text);
			}
		}
		free(out);
	}
}

/* Klipper meldet eine neue Linux-Zwischenablage. Das Signal kommt vor dem neuen Eintrag
 * (getClipboardContents liefert dann noch den alten Text), daher kurz danach mehrmals nachsehen. */
static struct client *clip_client;
static uint64_t clip_due;
static int clip_tries;

static int clip_changed(sd_bus_message *m, void *userdata, sd_bus_error *ret)
{
	(void) m; (void) userdata; (void) ret;
	clip_due = now_ms() + 150;
	clip_tries = 6;
	return 0;
}

static void clip_poll(void)
{
	struct client *c = clip_client;
	if (!clip_due || now_ms() < clip_due) return;
	clip_due = --clip_tries > 0 ? now_ms() + 300 : 0;
	sd_bus_message *reply = NULL;
	const char *text = NULL;
	if (c && c->ext_clip &&
	    sd_bus_call_method(clip_bus, "org.kde.klipper", "/klipper", "org.kde.klipper.klipper", "getClipboardContents",
			       NULL, &reply, "") >= 0 && sd_bus_message_read(reply, "s", &text) >= 0 && text && text[0] &&
	    strlen(text) <= CLIP_MAX) {
		if (clip_last && !strcmp(clip_last, text)) {
			clip_expecting = 0;
		} else if (!clip_expecting) {
			clip_remember(text);
			free(c->clip_pending);
			c->clip_pending = strdup(text);
			clip_write_ext(c, EXT_NOTIFY | EXT_TEXT, NULL, 0);
			logf_("Zwischenablage: Klipper → Client (%zu Bytes)", strlen(text));
			clip_due = 0;
		}
	}
	sd_bus_message_unref(reply);
	if (!clip_due) clip_expecting = 0;
}

/* Liest eine Client-Nachricht; -1 bei Trennung oder Protokollfehler. */
static int rfb_message(struct client *c, struct input *in)
{
	uint8_t t, buf[20];
	if (read_full(c->fd, &t, 1) < 0) return -1;
	switch (t) {
	case 0: /* SetPixelFormat */
		if (read_full(c->fd, buf, 19) < 0) return -1;
		if (buf[3] != 32 || !buf[6]) { logf_("nicht unterstütztes Pixelformat (bpp %u)", buf[3]); return -1; }
		c->big_endian = buf[5] != 0;
		c->rshift = buf[13]; c->gshift = buf[14]; c->bshift = buf[15];
		free_last(c);
		c->incremental = 0;
		return 0;
	case 2: { /* SetEncodings: Bild immer Raw oder SHM; Pseudo-Kodierungen merken */
		if (read_full(c->fd, buf, 3) < 0) return -1;
		uint16_t n = get16(buf + 1);
		int shm = 0;
		for (uint16_t i = 0; i < n; i++) {
			if (read_full(c->fd, buf, 4) < 0) return -1;
			int32_t e = (int32_t) get32(buf);
			if (e == ENC_EXTENDED_DESKTOP_SIZE) c->eds = 1;
			else if (e == ENC_DESKTOP_SIZE) c->ds = 1;
			else if (e == ENC_EXTENDED_CLIPBOARD) c->ext_clip = 1;
			else if (e == ENC_AETHER_SHM) shm = shm_path[0] != 0;
		}
		if (shm != c->shm) { free_last(c); c->shm = shm; c->incremental = 0; }
		c->announce_size = c->eds || c->ds;
		if (c->ext_clip) clip_send_caps(c);
		return 0;
	}
	case 3: /* FramebufferUpdateRequest */
		if (read_full(c->fd, buf, 9) < 0) return -1;
		c->want_update = 1;
		c->incremental = c->incremental && buf[0];
		return 0;
	case 4: /* KeyEvent */
		if (read_full(c->fd, buf, 7) < 0) return -1;
		key_event(in, get32(buf + 3), buf[0]);
		return 1;
	case 5: /* PointerEvent */
		if (read_full(c->fd, buf, 5) < 0) return -1;
		pointer_event(in, buf[0], get16(buf + 1), get16(buf + 3));
		return 1;
	case 6: { /* ClientCutText */
		if (read_full(c->fd, buf, 7) < 0) return -1;
		int32_t len = (int32_t) get32(buf + 3);
		uint32_t size = len < 0 ? (uint32_t) -len : (uint32_t) len;
		if (size > CLIP_MAX + 64) return -1;
		uint8_t *data = malloc(size + 1);
		if (!data || read_full(c->fd, data, size) < 0) { free(data); return -1; }
		data[size] = 0;
		if (len >= 0) clip_from_latin1(data, size); else clip_ext_message(c, data, size);
		free(data);
		return 0;
	}
	case 251: { /* SetDesktopSize → kscreen-doctor (asynchron) */
		if (read_full(c->fd, buf, 7) < 0) return -1;
		for (uint8_t i = 0; i < buf[5]; i++) if (read_full(c->fd, buf + 8, 16) < 0) return -1;
		resize_request(get16(buf + 1), get16(buf + 3));
		return 0;
	}
	default:
		logf_("unbekannte Client-Nachricht %u", t);
		return -1;
	}
}

static int listen_unix(const char *path)
{
	struct sockaddr_un addr = { .sun_family = AF_UNIX };
	if (strlen(path) >= sizeof(addr.sun_path)) return -1;
	strcpy(addr.sun_path, path);
	unlink(path);
	int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
	if (fd < 0) return -1;
	mode_t old = umask(0177);
	int r = bind(fd, (struct sockaddr *) &addr, sizeof(addr));
	umask(old);
	if (r < 0 || chmod(path, 0600) < 0 || listen(fd, 1) < 0) { close(fd); return -1; }
	return fd;
}

int main(int argc, char **argv)
{
	if (argc != 6) {
		fprintf(stderr, "Aufruf: %s SOCKET PASSWORTDATEI AUSGABE FPS SKALIERUNG\n", argv[0]);
		return 64;
	}
	const char *socket_path = argv[1], *output = argv[3];
	int fps = atoi(argv[4]);
	if (fps < 1 || fps > 60) fps = 15;
	resize_output = output;
	for (const char *q = output; *q; q++)
		if (!((*q >= 'A' && *q <= 'Z') || (*q >= 'a' && *q <= 'z') || (*q >= '0' && *q <= '9') || *q == '-')) {
			logf_("ungültiger Ausgabename");
			return 64;
		}
	const char *slash = strrchr(socket_path, '/');
	if (slash && (size_t) (slash - socket_path) + 8 < sizeof(shm_path))
		snprintf(shm_path, sizeof(shm_path), "%.*s/fb.shm", (int) (slash - socket_path), socket_path);
	double scale = atof(argv[5]);
	if (!(scale >= 1.0 && scale <= 4.0)) scale = 1.0;
	int native = scale != 1.0;
	signal(SIGPIPE, SIG_IGN);
	signal(SIGCHLD, SIG_IGN); /* kscreen-doctor-Läufe ohne Zombies */

	uint8_t password[8];
	if (load_password(argv[2], password) < 0) { logf_("Passwortdatei nicht lesbar"); return 2; }
	sd_bus *bus = NULL;
	int r = sd_bus_open_user(&bus);
	if (r < 0) { logf_("Sitzungsbus: %s", strerror(-r)); return 3; }
	clip_bus = bus;
	/* Ohne Absenderfilter: das Signal kommt vom eindeutigen Busnamen; Pfad, Schnittstelle und Name genügen */
	if (sd_bus_match_signal(bus, NULL, NULL, "/klipper", "org.kde.klipper.klipper", "clipboardHistoryUpdated",
				clip_changed, NULL) < 0)
		logf_("Zwischenablage: Klipper-Signal nicht abonniert");

	struct frame frame = { 0 };
	for (int i = 0; (r = capture(bus, output, native, &frame)) < 0; i++) {
		if (i >= 300) { logf_("kein Bild von KWin"); return 4; }
		sleep(1);
	}
	struct input in = { .scale = scale };
	if (connect_eis(bus, &in) < 0) logf_("ohne Eingabe weiter");
	int lfd = listen_unix(socket_path);
	if (lfd < 0) { logf_("Socket %s: %s", socket_path, strerror(errno)); return 5; }
	logf_("bereit: %ux%u, Ausgabe %s, %d fps", frame.width, frame.height, output, fps);

	const uint64_t min_interval = 1000 / (uint64_t) fps, max_interval = 250;
	for (;;) {
		struct client c = { .fd = accept4(lfd, NULL, NULL, SOCK_CLOEXEC) };
		if (c.fd < 0) { if (errno == EINTR) continue; break; }
		if (rfb_handshake(&c, password, &frame) < 0) { logf_("Anmeldung abgelehnt"); close(c.fd); continue; }
		uint64_t interval = min_interval, next = 0;
		int quiet = 0;
		clip_client = &c;
		for (;;) {
			uint64_t now = now_ms();
			int timeout = c.want_update ? (int) (next > now ? next - now : 0) : -1;
			if (pending_w && (timeout < 0 || timeout > 200)) timeout = 200; /* laufende Größenänderung abwarten */
			if (clip_due && (timeout < 0 || timeout > 150)) timeout = 150;
			struct pollfd p[3] = { { .fd = c.fd, .events = POLLIN }, { .fd = in.ei ? ei_get_fd(in.ei) : -1, .events = POLLIN },
					       { .fd = sd_bus_get_fd(bus), .events = (short) sd_bus_get_events(bus) } };
			if (poll(p, 3, timeout) < 0 && errno != EINTR) break;
			if (p[1].revents & POLLIN) handle_ei(&in);
			while (sd_bus_process(bus, NULL) > 0) {}
			resize_run();
			clip_poll();
			if (p[0].revents & (POLLIN | POLLHUP | POLLERR)) {
				int m = rfb_message(&c, &in);
				if (m < 0) break;
				if (m > 0) { interval = min_interval; quiet = 0; next = now_ms() + 15; } /* Eingabe: bald neu abfragen */
				continue;
			}
			if (!c.want_update || now_ms() < next) continue;
			if (capture(bus, output, native, &frame) < 0) { next = now_ms() + 1000; continue; }
			if (frame.width != c.width || frame.height != c.height) {
				/* KWin hat die Größe geändert: neuen Puffer, Größe melden, alles senden */
				free_last(&c);
				c.width = frame.width; c.height = frame.height;
				c.announce_size = 1; c.incremental = 0;
				logf_("neue Größe %ux%u", c.width, c.height);
			}
			int sent = send_update(&c, &frame, !c.incremental);
			if (sent < 0) break;
			if (sent > 0) { c.want_update = 0; c.incremental = 1; quiet = 0; interval = min_interval; }
			else if (++quiet > 8 && interval < max_interval) interval *= 2; /* ruhig: seltener abfragen */
			next = now_ms() + interval;
		}
		clip_client = NULL;
		free_last(&c);
		free(c.clip_pending);
		close(c.fd);
		logf_("Client getrennt");
	}
	return 0;
}
