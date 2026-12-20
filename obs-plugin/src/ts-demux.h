/*
 * Tiny MPEG-TS demuxer for the PhoneStream app's stream: one H.264 PID.
 * Collects PES packets into access units and hands them out as soon as they are complete.
 */
#pragma once

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

typedef void (*ts_frame_cb)(void *opaque, const uint8_t *data, size_t size, int64_t pts_90k);

struct ts_demux {
	uint8_t pkt[188];
	size_t pkt_fill;

	uint8_t *pes;
	size_t pes_size;
	size_t pes_cap;
	size_t pes_expected; /* bytes of PES payload expected, 0 = unbounded */
	int64_t pts;
	bool in_pes;

	ts_frame_cb cb;
	void *opaque;
};

void ts_demux_init(struct ts_demux *d, ts_frame_cb cb, void *opaque);
void ts_demux_free(struct ts_demux *d);
void ts_demux_reset(struct ts_demux *d);
void ts_demux_feed(struct ts_demux *d, const uint8_t *data, size_t size);
