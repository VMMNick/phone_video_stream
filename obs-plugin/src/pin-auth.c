#include "pin-auth.h"

#include <stdio.h>
#include <string.h>

#include "sha256.h"

#define PREFIX "PHONESTREAM/1 "
#define FIRST_DATA_TIMEOUT_MS 3000
#define LINE_TIMEOUT_MS 5000
#define MAX_LINE 256

void ps_auth_answer(const char *nonce, const char *pin, char *out, size_t out_len)
{
	char input[160];
	char hex[65];
	int n = snprintf(input, sizeof(input), "%s:%s", nonce, pin);
	if (n < 0 || (size_t)n >= sizeof(input))
		n = 0;
	ps_sha256_hex(input, (size_t)n, hex);
	snprintf(out, out_len, PREFIX "PIN %s", hex);
}

/* Reads until buf holds a full line. Returns the index of '\n', or -1 on timeout/close/too long. */
static int read_line(ps_socket s, uint8_t *buf, size_t cap, size_t *have)
{
	for (;;) {
		uint8_t *nl = memchr(buf, '\n', *have);
		if (nl)
			return (int)(nl - buf);
		if (*have >= MAX_LINE || *have >= cap)
			return -1;
		int n = ps_recv(s, buf + *have, cap - *have, LINE_TIMEOUT_MS);
		if (n <= 0)
			return -1;
		*have += (size_t)n;
	}
}

static int starts_with(const uint8_t *line, size_t len, const char *text)
{
	size_t t = strlen(text);
	return len >= t && memcmp(line, text, t) == 0;
}

enum ps_auth_result ps_auth_handshake(ps_socket s, const char *pin, uint8_t *buf, size_t cap, size_t *leftover)
{
	*leftover = 0;
	int n = ps_recv(s, buf, cap, FIRST_DATA_TIMEOUT_MS);
	if (n < 0)
		return PS_AUTH_FAILED;
	if (n == 0)
		return PS_AUTH_OPEN; /* nothing yet: an open stream that is waiting for a key frame */
	size_t have = (size_t)n;
	if (buf[0] != 'P') { /* MPEG-TS starts with 0x47 */
		*leftover = have;
		return PS_AUTH_OPEN;
	}

	int nl = read_line(s, buf, cap, &have);
	if (nl < 0)
		return PS_AUTH_FAILED;
	size_t line_len = (size_t)nl;
	if (line_len > 0 && buf[line_len - 1] == '\r')
		line_len--;
	if (starts_with(buf, line_len, PREFIX "LOCKED"))
		return PS_AUTH_LOCKED;
	if (!starts_with(buf, line_len, PREFIX "AUTH "))
		return PS_AUTH_FAILED;
	if (!pin || !*pin)
		return PS_AUTH_NEED_PIN;

	char nonce[80];
	size_t nonce_len = line_len - strlen(PREFIX "AUTH ");
	if (nonce_len == 0 || nonce_len >= sizeof(nonce))
		return PS_AUTH_FAILED;
	memcpy(nonce, buf + strlen(PREFIX "AUTH "), nonce_len);
	nonce[nonce_len] = 0;

	char answer[112];
	ps_auth_answer(nonce, pin, answer, sizeof(answer) - 1);
	strcat(answer, "\n");
	if (!ps_send_all(s, answer, strlen(answer)))
		return PS_AUTH_FAILED;

	/* Keep anything after the first line (normally nothing) and read the verdict. */
	have -= (size_t)nl + 1;
	memmove(buf, buf + nl + 1, have);
	nl = read_line(s, buf, cap, &have);
	if (nl < 0)
		return PS_AUTH_FAILED;
	line_len = (size_t)nl;
	if (line_len > 0 && buf[line_len - 1] == '\r')
		line_len--;
	if (starts_with(buf, line_len, PREFIX "OK")) {
		have -= (size_t)nl + 1;
		memmove(buf, buf + nl + 1, have);
		*leftover = have;
		return PS_AUTH_OK;
	}
	if (starts_with(buf, line_len, PREFIX "LOCKED"))
		return PS_AUTH_LOCKED;
	if (starts_with(buf, line_len, PREFIX "DENIED"))
		return PS_AUTH_DENIED;
	return PS_AUTH_FAILED;
}
