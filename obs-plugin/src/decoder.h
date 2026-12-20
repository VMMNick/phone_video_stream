/*
 * H.264 and AAC decoders behind one small interface.
 * Windows uses the decoders built into Windows (Media Foundation), so the plugin does not depend
 * on the FFmpeg version a particular OBS release ships. Other systems use FFmpeg.
 */
#pragma once

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

enum ps_pixel_format {
	PS_PIXEL_I420,
	PS_PIXEL_NV12,
};

struct ps_picture {
	uint32_t width;
	uint32_t height;
	enum ps_pixel_format format;
	const uint8_t *data[3];
	uint32_t linesize[3];
	bool bt709;
	bool full_range;
};

enum ps_sample_format {
	PS_SAMPLES_FLOAT_PLANAR,
	PS_SAMPLES_FLOAT,
	PS_SAMPLES_S16_PLANAR,
	PS_SAMPLES_S16,
};

struct ps_samples {
	const uint8_t *data[2];
	uint32_t frames;
	uint32_t channels;
	uint32_t sample_rate;
	enum ps_sample_format format;
};

typedef void (*ps_picture_cb)(void *opaque, const struct ps_picture *picture);
typedef void (*ps_samples_cb)(void *opaque, const struct ps_samples *samples, int64_t pts_90k);

struct ps_video_decoder;
struct ps_audio_decoder;

/* One-time setup and teardown for the decoder library (Media Foundation on Windows). */
bool ps_decoders_startup(void);
void ps_decoders_shutdown(void);
const char *ps_decoders_name(void);

struct ps_video_decoder *ps_video_decoder_create(void);
void ps_video_decoder_destroy(struct ps_video_decoder *d);
/* Decodes one access unit (Annex B); calls cb for each picture that comes out. */
void ps_video_decoder_decode(struct ps_video_decoder *d, const uint8_t *data, size_t size, ps_picture_cb cb,
			     void *opaque);
void ps_video_decoder_flush(struct ps_video_decoder *d);

struct ps_audio_decoder *ps_audio_decoder_create(void);
void ps_audio_decoder_destroy(struct ps_audio_decoder *d);
/* Decodes one ADTS frame; calls cb with the samples and their timestamp. */
void ps_audio_decoder_decode(struct ps_audio_decoder *d, const uint8_t *data, size_t size, int64_t pts_90k,
			     ps_samples_cb cb, void *opaque);
void ps_audio_decoder_flush(struct ps_audio_decoder *d);
