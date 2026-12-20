/* FFmpeg decoders, used where Media Foundation isn't available (Linux, macOS). */
#include "decoder.h"

#include <stdlib.h>
#include <string.h>

#include <libavcodec/avcodec.h>
#include <libavutil/frame.h>
#include <libavutil/pixfmt.h>
#include <libavutil/samplefmt.h>

struct ps_video_decoder {
	AVCodecContext *ctx;
	AVPacket *packet;
	AVFrame *frame;
};

struct ps_audio_decoder {
	AVCodecContext *ctx;
	AVPacket *packet;
	AVFrame *frame;
};

bool ps_decoders_startup(void)
{
	return true;
}

void ps_decoders_shutdown(void) {}

const char *ps_decoders_name(void)
{
	return "FFmpeg";
}

static bool send(AVCodecContext *ctx, AVPacket *packet, const uint8_t *data, size_t size)
{
	if (av_new_packet(packet, (int)size) < 0)
		return false;
	memcpy(packet->data, data, size);
	int r = avcodec_send_packet(ctx, packet);
	av_packet_unref(packet);
	return r >= 0; /* fails e.g. for a P-frame before the first key frame: skip it */
}

struct ps_video_decoder *ps_video_decoder_create(void)
{
	const AVCodec *codec = avcodec_find_decoder(AV_CODEC_ID_H264);
	if (!codec)
		return NULL;
	struct ps_video_decoder *d = calloc(1, sizeof(*d));
	d->ctx = avcodec_alloc_context3(codec);
	if (!d->ctx)
		goto fail;
	d->ctx->flags |= AV_CODEC_FLAG_LOW_DELAY;
	d->ctx->flags2 |= AV_CODEC_FLAG2_FAST;
	d->ctx->thread_type = FF_THREAD_SLICE; /* frame threading would add a frame of delay per thread */
	d->ctx->thread_count = 0;
	if (avcodec_open2(d->ctx, codec, NULL) < 0)
		goto fail;
	d->packet = av_packet_alloc();
	d->frame = av_frame_alloc();
	if (d->packet && d->frame)
		return d;
fail:
	ps_video_decoder_destroy(d);
	return NULL;
}

void ps_video_decoder_destroy(struct ps_video_decoder *d)
{
	if (!d)
		return;
	av_frame_free(&d->frame);
	av_packet_free(&d->packet);
	avcodec_free_context(&d->ctx);
	free(d);
}

void ps_video_decoder_decode(struct ps_video_decoder *d, const uint8_t *data, size_t size, ps_picture_cb cb,
			     void *opaque)
{
	if (!send(d->ctx, d->packet, data, size))
		return;
	while (avcodec_receive_frame(d->ctx, d->frame) == 0) {
		const AVFrame *f = d->frame;
		struct ps_picture p = {0};
		bool ok = true;
		switch (f->format) {
		case AV_PIX_FMT_YUV420P:
		case AV_PIX_FMT_YUVJ420P:
			p.format = PS_PIXEL_I420;
			break;
		case AV_PIX_FMT_NV12:
			p.format = PS_PIXEL_NV12;
			break;
		default:
			ok = false;
		}
		if (ok) {
			p.width = (uint32_t)f->width;
			p.height = (uint32_t)f->height;
			for (int i = 0; i < 3; i++) {
				p.data[i] = f->data[i];
				p.linesize[i] = (uint32_t)f->linesize[i];
			}
			p.bt709 = f->colorspace == AVCOL_SPC_BT709;
			p.full_range = f->color_range == AVCOL_RANGE_JPEG || f->format == AV_PIX_FMT_YUVJ420P;
			cb(opaque, &p);
		}
		av_frame_unref(d->frame);
	}
}

void ps_video_decoder_flush(struct ps_video_decoder *d)
{
	avcodec_flush_buffers(d->ctx);
}

struct ps_audio_decoder *ps_audio_decoder_create(void)
{
	const AVCodec *codec = avcodec_find_decoder(AV_CODEC_ID_AAC);
	if (!codec)
		return NULL;
	struct ps_audio_decoder *d = calloc(1, sizeof(*d));
	d->ctx = avcodec_alloc_context3(codec);
	if (!d->ctx || avcodec_open2(d->ctx, codec, NULL) < 0)
		goto fail;
	d->packet = av_packet_alloc();
	d->frame = av_frame_alloc();
	if (d->packet && d->frame)
		return d;
fail:
	ps_audio_decoder_destroy(d);
	return NULL;
}

void ps_audio_decoder_destroy(struct ps_audio_decoder *d)
{
	if (!d)
		return;
	av_frame_free(&d->frame);
	av_packet_free(&d->packet);
	avcodec_free_context(&d->ctx);
	free(d);
}

static bool sample_format(int f, enum ps_sample_format *out)
{
	switch (f) {
	case AV_SAMPLE_FMT_FLTP:
		*out = PS_SAMPLES_FLOAT_PLANAR;
		return true;
	case AV_SAMPLE_FMT_FLT:
		*out = PS_SAMPLES_FLOAT;
		return true;
	case AV_SAMPLE_FMT_S16P:
		*out = PS_SAMPLES_S16_PLANAR;
		return true;
	case AV_SAMPLE_FMT_S16:
		*out = PS_SAMPLES_S16;
		return true;
	default:
		return false;
	}
}

void ps_audio_decoder_decode(struct ps_audio_decoder *d, const uint8_t *data, size_t size, int64_t pts_90k,
			     ps_samples_cb cb, void *opaque)
{
	if (!send(d->ctx, d->packet, data, size))
		return;
	while (avcodec_receive_frame(d->ctx, d->frame) == 0) {
		const AVFrame *f = d->frame;
		struct ps_samples s = {0};
		int channels = f->ch_layout.nb_channels;
		if (sample_format(f->format, &s.format) && channels >= 1 && channels <= 2 && f->sample_rate > 0) {
			s.data[0] = f->data[0];
			s.data[1] = channels > 1 ? f->data[1] : NULL;
			s.frames = (uint32_t)f->nb_samples;
			s.channels = (uint32_t)channels;
			s.sample_rate = (uint32_t)f->sample_rate;
			cb(opaque, &s, pts_90k);
			pts_90k += (int64_t)f->nb_samples * 90000 / f->sample_rate;
		}
		av_frame_unref(d->frame);
	}
}

void ps_audio_decoder_flush(struct ps_audio_decoder *d)
{
	avcodec_flush_buffers(d->ctx);
}
