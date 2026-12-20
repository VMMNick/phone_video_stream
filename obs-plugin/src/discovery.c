#include "discovery.h"
#include "net.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include <util/platform.h>
#include <util/threading.h>

#define MAGIC "PHONESTREAM/1 name="
#define EXPIRE_NS (6ULL * 1000000000ULL)

struct entry {
	struct ps_device dev;
	uint64_t last_seen;
	bool used;
};

static struct entry entries[PS_MAX_DEVICES];
static pthread_mutex_t mutex;
static pthread_t thread;
static volatile bool running;
static bool started;

bool ps_discovery_parse(const char *text, char *name, size_t name_len, uint16_t *port)
{
	size_t magic_len = strlen(MAGIC);
	if (strncmp(text, MAGIC, magic_len) != 0)
		return false;
	const char *body = text + magic_len;
	const char *sep = NULL;
	for (const char *p = strstr(body, " port="); p; p = strstr(p + 1, " port="))
		sep = p; /* last occurrence: names may contain anything */
	if (!sep)
		return false;
	char *end = NULL;
	long v = strtol(sep + 6, &end, 10);
	if (end == sep + 6 || v <= 0 || v > 65535)
		return false;
	size_t n = (size_t)(sep - body);
	if (n >= name_len)
		n = name_len - 1;
	memcpy(name, body, n);
	name[n] = 0;
	*port = (uint16_t)v;
	return true;
}

static void remember(const char *name, const char *ip, uint16_t port)
{
	uint64_t now = os_gettime_ns();
	pthread_mutex_lock(&mutex);
	struct entry *slot = NULL, *oldest = &entries[0];
	for (int i = 0; i < PS_MAX_DEVICES; i++) {
		struct entry *e = &entries[i];
		if (e->used && strcmp(e->dev.name, name) == 0) {
			slot = e;
			break;
		}
		if (!e->used && !slot)
			slot = e;
		if (e->last_seen < oldest->last_seen)
			oldest = e;
	}
	if (!slot)
		slot = oldest;
	snprintf(slot->dev.name, sizeof(slot->dev.name), "%s", name);
	snprintf(slot->dev.ip, sizeof(slot->dev.ip), "%s", ip);
	slot->dev.port = port;
	slot->last_seen = now;
	slot->used = true;
	pthread_mutex_unlock(&mutex);
}

static void *listen_thread(void *arg)
{
	(void)arg;
	os_set_thread_name("phonestream-discovery");
	ps_socket s = PS_INVALID_SOCKET;
	uint8_t buf[512];
	char ip[48], name[96];
	uint16_t port;

	while (running) {
		if (s == PS_INVALID_SOCKET) {
			s = ps_udp_bind(PS_DISCOVERY_PORT);
			if (s == PS_INVALID_SOCKET) {
				os_sleep_ms(2000);
				continue;
			}
		}
		int n = ps_udp_recv(s, buf, sizeof(buf) - 1, ip, sizeof(ip), 500);
		if (n < 0) {
			ps_socket_close(s);
			s = PS_INVALID_SOCKET;
			continue;
		}
		if (n == 0)
			continue;
		buf[n] = 0;
		if (ps_discovery_parse((const char *)buf, name, sizeof(name), &port))
			remember(name, ip, port);
	}
	ps_socket_close(s);
	return NULL;
}

bool ps_discovery_start(void)
{
	if (started)
		return true;
	pthread_mutex_init(&mutex, NULL);
	running = true;
	if (pthread_create(&thread, NULL, listen_thread, NULL) != 0) {
		running = false;
		pthread_mutex_destroy(&mutex);
		return false;
	}
	started = true;
	return true;
}

void ps_discovery_stop(void)
{
	if (!started)
		return;
	running = false;
	pthread_join(thread, NULL);
	pthread_mutex_destroy(&mutex);
	started = false;
}

size_t ps_discovery_list(struct ps_device *out, size_t max)
{
	if (!started)
		return 0;
	uint64_t now = os_gettime_ns();
	size_t count = 0;
	pthread_mutex_lock(&mutex);
	for (int i = 0; i < PS_MAX_DEVICES && count < max; i++) {
		if (entries[i].used && now - entries[i].last_seen < EXPIRE_NS)
			out[count++] = entries[i].dev;
	}
	pthread_mutex_unlock(&mutex);
	return count;
}

bool ps_discovery_find(const char *name, struct ps_device *out)
{
	struct ps_device list[PS_MAX_DEVICES];
	size_t n = ps_discovery_list(list, PS_MAX_DEVICES);
	for (size_t i = 0; i < n; i++) {
		if (strcmp(list[i].name, name) == 0) {
			*out = list[i];
			return true;
		}
	}
	return false;
}
