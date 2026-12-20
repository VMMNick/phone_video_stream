/* Listens for the phones' UDP beacons ("PHONESTREAM/1 name=... port=...") on the LAN. */
#pragma once

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#define PS_DISCOVERY_PORT 9001
#define PS_MAX_DEVICES 16

struct ps_device {
	char name[96];
	char ip[48];
	uint16_t port;
};

bool ps_discovery_start(void);
void ps_discovery_stop(void);

/* Copies the phones seen in the last few seconds; returns how many. */
size_t ps_discovery_list(struct ps_device *out, size_t max);

/* Finds a phone by its name (its IP may have changed). */
bool ps_discovery_find(const char *name, struct ps_device *out);

/* Parses a beacon. Exposed for tests. */
bool ps_discovery_parse(const char *text, char *name, size_t name_len, uint16_t *port);
