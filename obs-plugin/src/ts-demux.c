#include "ts-demux.h"

#include <stdlib.h>
#include <string.h>

#define TS_SIZE 188
#define VIDEO_PID 0x100
#define AUDIO_PID 0x101

static void pes_init(struct ts_pes *p, int pid, ts_frame_cb cb)
{
	memset(p, 0, sizeof(*p));
	p->pid = pid;
	p->cb = cb;
	p->pts = -1;
}

static void pes_reset(struct ts_pes *p)
{
	p->size = 0;
	p->expected = 0;
	p->active = false;
	p->pts = -1;
}

void ts_demux_init(struct ts_demux *d, ts_frame_cb video_cb, ts_frame_cb audio_cb, void *opaque)
{
	memset(d, 0, sizeof(*d));
	pes_init(&d->video, VIDEO_PID, video_cb);
	pes_init(&d->audio, AUDIO_PID, audio_cb);
	d->opaque = opaque;
}

void ts_demux_free(struct ts_demux *d)
{
	free(d->video.buf);
	free(d->audio.buf);
	d->video.buf = d->audio.buf = NULL;
	d->video.cap = d->audio.cap = 0;
}

void ts_demux_reset(struct ts_demux *d)
{
	d->pkt_fill = 0;
	pes_reset(&d->video);
	pes_reset(&d->audio);
}

static void append(struct ts_pes *p, const uint8_t *data, size_t size)
{
	if (p->size + size > p->cap) {
		size_t cap = p->cap ? p->cap : 64 * 1024;
		while (cap < p->size + size)
			cap *= 2;
		uint8_t *b = realloc(p->buf, cap);
		if (!b)
			return;
		p->buf = b;
		p->cap = cap;
	}
	memcpy(p->buf + p->size, data, size);
	p->size += size;
}

static void flush(struct ts_demux *d, struct ts_pes *p)
{
	if (p->active && p->size > 0 && p->cb)
		p->cb(d->opaque, p->buf, p->size, p->pts);
	p->active = false;
	p->size = 0;
	p->expected = 0;
}

static int64_t read_pts(const uint8_t *p)
{
	return ((int64_t)(p[0] & 0x0E) << 29) | ((int64_t)p[1] << 22) | ((int64_t)(p[2] & 0xFE) << 14) |
	       ((int64_t)p[3] << 7) | ((int64_t)p[4] >> 1);
}

static void handle_packet(struct ts_demux *d, const uint8_t *pkt)
{
	int pid = ((pkt[1] & 0x1F) << 8) | pkt[2];
	struct ts_pes *p = pid == VIDEO_PID ? &d->video : pid == AUDIO_PID ? &d->audio : NULL;
	if (!p)
		return;
	bool pusi = (pkt[1] & 0x40) != 0;
	int afc = (pkt[3] >> 4) & 0x03;
	size_t off = 4;
	if (afc & 0x02)
		off += 1 + pkt[4];
	if (!(afc & 0x01) || off >= TS_SIZE)
		return;

	const uint8_t *payload = pkt + off;
	size_t len = TS_SIZE - off;

	if (pusi) {
		flush(d, p); /* previous unbounded PES ends here */
		if (len < 9 || payload[0] != 0 || payload[1] != 0 || payload[2] != 1)
			return;
		size_t pes_len = ((size_t)payload[4] << 8) | payload[5];
		size_t hdr_len = payload[8];
		if (9 + hdr_len > len)
			return;
		p->pts = ((payload[7] & 0x80) && hdr_len >= 5) ? read_pts(payload + 9) : -1;
		p->expected = pes_len ? pes_len - 3 - hdr_len : 0;
		p->active = true;
		payload += 9 + hdr_len;
		len -= 9 + hdr_len;
	}
	if (!p->active)
		return;

	if (p->expected && p->size + len > p->expected)
		len = p->expected - p->size;
	append(p, payload, len);
	if (p->expected && p->size >= p->expected)
		flush(d, p); /* bounded PES complete: decode right away */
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
