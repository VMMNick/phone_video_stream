#include "net.h"

#include <string.h>
#include <stdio.h>

#ifdef _WIN32
#pragma comment(lib, "ws2_32.lib")
#else
#include <errno.h>
#include <fcntl.h>
#include <netdb.h>
#include <netinet/tcp.h>
#include <sys/select.h>
#include <unistd.h>
#endif

bool ps_net_init(void)
{
#ifdef _WIN32
	WSADATA wsa;
	return WSAStartup(MAKEWORD(2, 2), &wsa) == 0;
#else
	return true;
#endif
}

void ps_net_free(void)
{
#ifdef _WIN32
	WSACleanup();
#endif
}

void ps_socket_close(ps_socket s)
{
	if (s == PS_INVALID_SOCKET)
		return;
#ifdef _WIN32
	closesocket(s);
#else
	close(s);
#endif
}

static void set_nonblocking(ps_socket s, bool on)
{
#ifdef _WIN32
	u_long mode = on ? 1 : 0;
	ioctlsocket(s, FIONBIO, &mode);
#else
	int flags = fcntl(s, F_GETFL, 0);
	fcntl(s, F_SETFL, on ? (flags | O_NONBLOCK) : (flags & ~O_NONBLOCK));
#endif
}

/* Waits until the socket is readable (or writable). Returns 1 ready, 0 timeout, -1 error. */
static int wait_socket(ps_socket s, bool for_write, int timeout_ms)
{
	fd_set set;
	FD_ZERO(&set);
	FD_SET(s, &set);
	struct timeval tv = {timeout_ms / 1000, (timeout_ms % 1000) * 1000};
	int r = select((int)s + 1, for_write ? NULL : &set, for_write ? &set : NULL, NULL, &tv);
	return r > 0 ? 1 : r;
}

ps_socket ps_tcp_connect(const char *host, uint16_t port, int timeout_ms)
{
	struct addrinfo hints = {0}, *res = NULL;
	hints.ai_family = AF_INET;
	hints.ai_socktype = SOCK_STREAM;
	char port_str[8];
	snprintf(port_str, sizeof(port_str), "%u", (unsigned)port);
	if (getaddrinfo(host, port_str, &hints, &res) != 0 || !res)
		return PS_INVALID_SOCKET;

	ps_socket s = socket(res->ai_family, res->ai_socktype, res->ai_protocol);
	if (s == PS_INVALID_SOCKET) {
		freeaddrinfo(res);
		return PS_INVALID_SOCKET;
	}

	set_nonblocking(s, true);
	int r = connect(s, res->ai_addr, (int)res->ai_addrlen);
	freeaddrinfo(res);
	if (r != 0) {
		if (wait_socket(s, true, timeout_ms) != 1) {
			ps_socket_close(s);
			return PS_INVALID_SOCKET;
		}
		int err = 0;
		socklen_t len = sizeof(err);
		getsockopt(s, SOL_SOCKET, SO_ERROR, (char *)&err, &len);
		if (err != 0) {
			ps_socket_close(s);
			return PS_INVALID_SOCKET;
		}
	}
	set_nonblocking(s, false);

	int one = 1;
	setsockopt(s, IPPROTO_TCP, TCP_NODELAY, (const char *)&one, sizeof(one));
	int rcvbuf = 1024 * 1024;
	setsockopt(s, SOL_SOCKET, SO_RCVBUF, (const char *)&rcvbuf, sizeof(rcvbuf));
	return s;
}

int ps_recv(ps_socket s, uint8_t *buf, size_t len, int timeout_ms)
{
	int w = wait_socket(s, false, timeout_ms);
	if (w <= 0)
		return w;
	int n = (int)recv(s, (char *)buf, (int)len, 0);
	return n > 0 ? n : -1;
}

bool ps_send_all(ps_socket s, const void *data, size_t len)
{
	const char *p = data;
	while (len > 0) {
		int n = (int)send(s, p, (int)len, 0);
		if (n <= 0)
			return false;
		p += n;
		len -= (size_t)n;
	}
	return true;
}

ps_socket ps_udp_bind(uint16_t port)
{
	ps_socket s = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
	if (s == PS_INVALID_SOCKET)
		return s;
	int one = 1;
	setsockopt(s, SOL_SOCKET, SO_REUSEADDR, (const char *)&one, sizeof(one));
	struct sockaddr_in addr = {0};
	addr.sin_family = AF_INET;
	addr.sin_port = htons(port);
	addr.sin_addr.s_addr = htonl(INADDR_ANY);
	if (bind(s, (struct sockaddr *)&addr, sizeof(addr)) != 0) {
		ps_socket_close(s);
		return PS_INVALID_SOCKET;
	}
	return s;
}

int ps_udp_recv(ps_socket s, uint8_t *buf, size_t len, char *from_ip, size_t from_ip_len, int timeout_ms)
{
	int w = wait_socket(s, false, timeout_ms);
	if (w <= 0)
		return w;
	struct sockaddr_in from;
	socklen_t from_len = sizeof(from);
	int n = (int)recvfrom(s, (char *)buf, (int)len, 0, (struct sockaddr *)&from, &from_len);
	if (n < 0)
		return -1;
	inet_ntop(AF_INET, &from.sin_addr, from_ip, (socklen_t)from_ip_len);
	return n;
}
