/* Aether Linux: PRoot-Erweiterung "--loopback-bind" (eigene Ergänzung, GPL-2.0-or-later).
 *
 * Zwingt jedes bind() eines IPv4-/IPv6-Sockets der überwachten Prozesse auf
 * die Loopback-Adresse (127.0.0.1 bzw. ::1). Der Port bleibt unverändert.
 * Damit sind Server einer Gast-Sitzung (z. B. der VNC-Server der
 * Desktop-Sitzung, der fest auf 0.0.0.0 lauscht) nie aus dem Netz
 * erreichbar. Unix-Sockets und ausgehende Verbindungen sind nicht betroffen.
 *
 * Die geänderte Adresse wird in neuen Speicher des Tracees geschrieben
 * (set_sysarg_data); der Puffer des Programms bleibt unverändert.
 */
#include <sys/socket.h>
#include <netinet/in.h>
#include <string.h>

#include "extension/extension.h"
#include "tracee/tracee.h"
#include "tracee/mem.h"
#include "syscall/syscall.h"
#include "syscall/sysnum.h"

static int force_loopback(Tracee *tracee)
{
	struct sockaddr_storage address;
	word_t pointer = peek_reg(tracee, CURRENT, SYSARG_2);
	word_t length = peek_reg(tracee, CURRENT, SYSARG_3);

	if (pointer == 0 || length < sizeof(sa_family_t) || length > sizeof(address))
		return 0; /* der Kernel meldet den Fehler selbst */

	memset(&address, 0, sizeof(address));
	if (read_data(tracee, &address, pointer, length) < 0)
		return 0;

	switch (address.ss_family) {
	case AF_INET: {
		struct sockaddr_in *in = (struct sockaddr_in *) &address;
		if (length < sizeof(*in) || (ntohl(in->sin_addr.s_addr) >> 24) == 127)
			return 0;
		in->sin_addr.s_addr = htonl(INADDR_LOOPBACK);
		break;
	}
	case AF_INET6: {
		struct sockaddr_in6 *in6 = (struct sockaddr_in6 *) &address;
		static const uint8_t mapped_prefix[12] = { 0,0,0,0, 0,0,0,0, 0,0,0xff,0xff };
		if (length < sizeof(*in6) || IN6_IS_ADDR_LOOPBACK(&in6->sin6_addr))
			return 0;
		if (memcmp(in6->sin6_addr.s6_addr, mapped_prefix, sizeof(mapped_prefix)) == 0) {
			if (in6->sin6_addr.s6_addr[12] == 127)
				return 0;
			/* ::ffff:127.0.0.1 */
			in6->sin6_addr.s6_addr[12] = 127;
			in6->sin6_addr.s6_addr[13] = 0;
			in6->sin6_addr.s6_addr[14] = 0;
			in6->sin6_addr.s6_addr[15] = 1;
		} else {
			in6->sin6_addr = in6addr_loopback;
		}
		in6->sin6_scope_id = 0;
		break;
	}
	default:
		return 0;
	}

	return set_sysarg_data(tracee, &address, length, SYSARG_2);
}

int loopback_bind_callback(Extension *extension, ExtensionEvent event,
			intptr_t data1 UNUSED, intptr_t data2 UNUSED)
{
	switch (event) {
	case INITIALIZATION: {
		static FilteredSysnum filtered_sysnums[] = {
			{ PR_bind, 0 },
			FILTERED_SYSNUM_END
		};
		extension->filtered_sysnums = filtered_sysnums;
		return 0;
	}

	case SYSCALL_ENTER_END: {
		Tracee *tracee = TRACEE(extension);
		if (get_sysnum(tracee, ORIGINAL) != PR_bind)
			return 0;
		return force_loopback(tracee);
	}

	default:
		return 0;
	}
}
