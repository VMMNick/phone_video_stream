/* Small SHA-256 (FIPS 180-4), enough for the PIN check; no crypto library needed. */
#pragma once

#include <stddef.h>
#include <stdint.h>

void ps_sha256(const void *data, size_t len, uint8_t out[32]);

/* Writes the 64 lowercase hex digits of SHA-256(data) and a terminating 0 into hex. */
void ps_sha256_hex(const void *data, size_t len, char hex[65]);
