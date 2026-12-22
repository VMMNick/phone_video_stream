/*
 * The phone's optional PIN check (see PinAuth.kt in the app). With a PIN set on the phone,
 * it first sends "PHONESTREAM/1 AUTH <nonce>\n"; we answer with SHA-256("<nonce>:<pin>"),
 * so the PIN itself never goes over the network.
 */
#pragma once

#include <stddef.h>
#include <stdint.h>

#include "net.h"

enum ps_auth_result {
	PS_AUTH_OPEN,     /* the phone has no PIN: the stream started straight away */
	PS_AUTH_OK,       /* PIN accepted */
	PS_AUTH_NEED_PIN, /* the phone wants a PIN and none is set here */
	PS_AUTH_DENIED,   /* wrong PIN */
	PS_AUTH_LOCKED,   /* too many wrong PINs; the phone refuses for a while */
	PS_AUTH_FAILED,   /* connection dropped or an unexpected answer */
};

/*
 * Call right after connecting. Stream bytes that arrived together with the handshake are left
 * at the start of buf (cap bytes, at least 512); *leftover gets their count.
 */
enum ps_auth_result ps_auth_handshake(ps_socket s, const char *pin, uint8_t *buf, size_t cap, size_t *leftover);

/* The answer line for a nonce and PIN, without the newline. out needs 96 bytes. Exposed for tests. */
void ps_auth_answer(const char *nonce, const char *pin, char *out, size_t out_len);
