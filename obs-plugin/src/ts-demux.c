#include "ts-demux.h"

#include <stdlib.h>
#include <string.h>

#define TS_SIZE 188
#define VIDEO_PID 0x100

void ts_demux_init(struct ts_demux *d, ts_frame_cb cb, void *opaque)
{
	memset(d, 0, sizeof(*d));
	d->cb = cb;
	d->opaque = opaque;
	d->pts = -1;
}

void ts_demux_free(struct ts_demux *d)
{
	free(d->pes);
	d->pes = NULL;
	d->pes_cap = 0;
}

void ts_demux_reset(struct ts_demux *d)
{
	d->pkt_fill = 0;
	d->pes_size = 0;
	d->pes_expected = 0;
	d->in_pes = false;
	d->pts = -1;
}

static void append(struct ts_demux *d, const uint8_t *data, size_t size)
{
	if (d->pes_size + size > d->pes_cap) {
		size_t cap = d->pes_cap ? d->pes_cap : 256 * 1024;
		while (cap < d->pes_size + size)
			cap *= 2;
		uint8_t *p = realloc(d->pes, cap);
		if (!p)
			return;
		d->pes = p;
		d->pes_cap = cap;
	}
	memcpy(d->pes + d->pes_size, data, size);
	d->pes_size += size;
}

static void flush(struct ts_demux *d)
{
	if (d->in_pes && d->pes_size > 0)
		d->cb(d->opaque, d->pes, d->pes_size, d->pts);
	d->in_pes = false;
	d->pes_size = 0;
	d->pes_expected = 0;
}

static int64_t read_pts(const uint8_t *p)
{
	return ((int64_t)(p[0] & 0x0E) << 29) | ((int64_t)p[1] << 22) | ((int64_t)(p[2] & 0xFE) << 14) |
	       ((int64_t)p[3] << 7) | ((int64_t)p[4] >> 1);
}

static void handle_packet(struct ts_demux *d, const uint8_t *p)
{
	int pid = ((p[1] & 0x1F) << 8) | p[2];
	if (pid != VIDEO_PID)
		return;
	bool pusi = (p[1] & 0x40) != 0;
	int afc = (p[3] >> 4) & 0x03;
	size_t off = 4;
	if (afc & 0x02)
		off += 1 + p[4];
	if (!(afc & 0x01) || off >= TS_SIZE)
		return;

	const uint8_t *payload = p + off;
	size_t len = TS_SIZE - off;

	if (pusi) {
		flush(d); /* previous unbounded PES ends here */
		if (len < 9 || payload[0] != 0 || payload[1] != 0 || payload[2] != 1)
			return;
		size_t pes_len = ((size_t)payload[4] << 8) | payload[5];
		size_t hdr_len = payload[8];
		if (9 + hdr_len > len)
			return;
		d->pts = ((payload[7] & 0x80) && hdr_len >= 5) ? read_pts(payload + 9) : -1;
		d->pes_expected = pes_len ? pes_len - 3 - hdr_len : 0;
		d->in_pes = true;
		payload += 9 + hdr_len;
		len -= 9 + hdr_len;
	}
	if (!d->in_pes)
		return;

	if (d->pes_expected && d->pes_size + len > d->pes_expected)
		len = d->pes_expected - d->pes_size;
	append(d, payload, len);
	if (d->pes_expected && d->pes_size >= d->pes_expected)
		flush(d); /* bounded PES complete: decode right away */
}

void ts_demux_feed(struct ts_demux *d, const uint8_t *data, size_t size)
{
	while (size > 0) {
		if (d->pkt_fill == 0) {
			/* resync on the sync byte */
			while (size > 0 && *data != 0x47) {
				data++;
				size--;
			}
			if (size == 0)
				return;
		}
		size_t n = TS_SIZE - d->pkt_fill;
		if (n > size)
			n = size;
		memcpy(d->pkt + d->pkt_fill, data, n);
		d->pkt_fill += n;
		data += n;
		size -= n;
		if (d->pkt_fill == TS_SIZE) {
			handle_packet(d, d->pkt);
			d->pkt_fill = 0;
		}
	}
}
