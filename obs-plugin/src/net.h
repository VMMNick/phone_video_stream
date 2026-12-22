/* Minimal cross-platform socket helpers (Winsock on Windows, BSD sockets elsewhere). */
#pragma once

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef _WIN32
#include <winsock2.h>
#include <ws2tcpip.h>
typedef SOCKET ps_socket;
#define PS_INVALID_SOCKET INVALID_SOCKET
#else
#include <arpa/inet.h>
#include <netinet/in.h>
#include <sys/socket.h>
typedef int ps_socket;
#define PS_INVALID_SOCKET (-1)
#endif

bool ps_net_init(void);
void ps_net_free(void);
void ps_socket_close(ps_socket s);

/* Connects to host:port within timeout_ms. Returns PS_INVALID_SOCKET on failure. */
ps_socket ps_tcp_connect(const char *host, uint16_t port, int timeout_ms);

/* Receive with a timeout. Returns >0 bytes, 0 on timeout, -1 on error/closed. */
int ps_recv(ps_socket s, uint8_t *buf, size_t len, int timeout_ms);

/* Sends all of data. Returns false if the connection failed. */
bool ps_send_all(ps_socket s, const void *data, size_t len);

/* UDP socket bound to 0.0.0.0:port with address reuse. */
ps_socket ps_udp_bind(uint16_t port);

/* Receive one datagram. Returns length, 0 on timeout, -1 on error. from_ip gets the sender's IPv4 text. */
int ps_udp_recv(ps_socket s, uint8_t *buf, size_t len, char *from_ip, size_t from_ip_len, int timeout_ms);
