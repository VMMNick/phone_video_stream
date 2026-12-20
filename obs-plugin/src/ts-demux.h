/*
 * Tiny MPEG-TS demuxer for the PhoneStream app's stream: one H.264 PID and one AAC (ADTS) PID.
 * Collects PES packets into access units and hands them out as soon as they are complete.
 */
#pragma once

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

typedef void (*ts_frame_cb)(void *opaque, const uint8_t *data, size_t size, int64_t pts_90k);

struct ts_pes {
	int pid;
	ts_frame_cb cb;
	uint8_t *buf;
	size_t size;
	size_t cap;
	size_t expected; /* bytes of PES payload expected, 0 = unbounded */
	int64_t pts;
	bool active;
};

struct ts_demux {
	uint8_t pkt[188];
	size_t pkt_fill;
	struct ts_pes video;
	struct ts_pes audio;
	void *opaque;
};

void ts_demux_init(struct ts_demux *d, ts_frame_cb video_cb, ts_frame_cb audio_cb, void *opaque);
void ts_demux_free(struct ts_demux *d);
void ts_demux_reset(struct ts_demux *d);
void ts_demux_feed(struct ts_demux *d, const uint8_t *data, size_t size);
