/*
 * Decodes a recorded PhoneStream .ts file with the plugin's demuxer and decoders, without OBS,
 * and prints what came out. Used to check the decoders on a new system:
 *   decode-test stream.ts
 * Exits with 0 when both pictures and sound were decoded.
 */
#include <stdio.h>
#include <stdlib.h>

#include "../../src/decoder.h"
#include "../../src/ts-demux.h"

struct stats {
	struct ps_video_decoder *video;
	struct ps_audio_decoder *audio;
	int64_t pts;
	long access_units;
	long pictures;
	long audio_frames;
	long sample_blocks;
	long samples;
	struct ps_picture first;
	struct ps_samples first_samples;
	int64_t first_audio_pts;
};

static double average_luma(const struct ps_picture *p)
{
	double sum = 0;
	for (uint32_t y = 0; y < p->height; y++) {
		const uint8_t *row = p->data[0] + (size_t)y * p->linesize[0];
		for (uint32_t x = 0; x < p->width; x++)
			sum += row[x];
	}
	return sum / ((double)p->width * p->height);
}

static double average_chroma(const struct ps_picture *p)
{
	double sum = 0;
	uint32_t w = p->width / 2, h = p->height / 2;
	for (uint32_t y = 0; y < h; y++) {
		const uint8_t *row = p->data[1] + (size_t)y * p->linesize[1];
		for (uint32_t x = 0; x < w; x++)
			sum += p->format == PS_PIXEL_NV12 ? row[2 * x] : row[x]; /* U samples */
	}
	return sum / ((double)w * h);
}

static void on_picture(void *opaque, const struct ps_picture *p)
{
	struct stats *st = opaque;
	if (st->pictures == 0)
		st->first = *p;
	if (st->pictures % 10 == 0)
		printf("picture %ld: %ux%u %s %s %s, average Y %.2f, U %.2f\n", st->pictures, p->width, p->height,
		       p->format == PS_PIXEL_NV12 ? "NV12" : "I420", p->bt709 ? "BT.709" : "BT.601",
		       p->full_range ? "full" : "limited", average_luma(p), average_chroma(p));
	st->pictures++;
}

static void on_samples(void *opaque, const struct ps_samples *s, int64_t pts_90k)
{
	struct stats *st = opaque;
	if (st->sample_blocks == 0) {
		st->first_samples = *s;
		st->first_audio_pts = pts_90k;
	}
	st->sample_blocks++;
	st->samples += s->frames;
}

static void on_video(void *opaque, const uint8_t *data, size_t size, int64_t pts_90k)
{
	struct stats *st = opaque;
	st->access_units++;
	ps_video_decoder_decode(st->video, data, size, on_picture, st);
	(void)pts_90k;
}

static void on_audio(void *opaque, const uint8_t *data, size_t size, int64_t pts_90k)
{
	struct stats *st = opaque;
	st->audio_frames++;
	if (st->audio)
		ps_audio_decoder_decode(st->audio, data, size, pts_90k, on_samples, st);
}

int main(int argc, char **argv)
{
	if (argc < 2) {
		fprintf(stderr, "usage: %s stream.ts\n", argv[0]);
		return 2;
	}
	FILE *f = fopen(argv[1], "rb");
	if (!f) {
		perror(argv[1]);
		return 2;
	}
	printf("decoders: %s\n", ps_decoders_name());
	if (!ps_decoders_startup()) {
		fprintf(stderr, "decoder startup failed\n");
		return 1;
	}

	struct stats st = {0};
	st.video = ps_video_decoder_create();
	st.audio = ps_audio_decoder_create();
	printf("H.264 decoder: %s, AAC decoder: %s\n", st.video ? "ok" : "MISSING", st.audio ? "ok" : "MISSING");
	if (!st.video)
		return 1;

	struct ts_demux demux;
	ts_demux_init(&demux, on_video, on_audio, &st);
	uint8_t buf[7 * 188 * 4];
	size_t n;
	while ((n = fread(buf, 1, sizeof(buf), f)) > 0)
		ts_demux_feed(&demux, buf, n);
	fclose(f);

	/* the same calls the plugin makes on reconnect must keep working */
	ps_video_decoder_flush(st.video);
	if (st.audio)
		ps_audio_decoder_flush(st.audio);

	printf("video: %ld access units -> %ld pictures\n", st.access_units, st.pictures);
	if (st.pictures)
		printf("first picture: %ux%u, stride %u\n", st.first.width, st.first.height, st.first.linesize[0]);
	printf("audio: %ld AAC frames -> %ld blocks, %ld samples\n", st.audio_frames, st.sample_blocks, st.samples);
	if (st.sample_blocks)
		printf("first samples: %u Hz, %u channel(s), format %d, first pts %lld\n", st.first_samples.sample_rate,
		       st.first_samples.channels, (int)st.first_samples.format, (long long)st.first_audio_pts);

	ts_demux_free(&demux);
	ps_audio_decoder_destroy(st.audio);
	ps_video_decoder_destroy(st.video);
	ps_decoders_shutdown();

	bool ok = st.pictures > 0 && st.samples > 0;
	printf("%s\n", ok ? "RESULT: OK" : "RESULT: FAILED");
	return ok ? 0 : 1;
}
