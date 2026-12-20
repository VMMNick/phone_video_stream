/*
 * "Phone Camera" source: receives the PhoneStream app's H.264 + AAC MPEG-TS stream over TCP,
 * either through USB (adb forward to 127.0.0.1) or straight from the phone over Wi-Fi,
 * and outputs decoded picture and sound with as little buffering as possible.
 */
#include <obs-module.h>
#include <util/dstr.h>
#include <util/platform.h>
#include <util/threading.h>

#include <libavcodec/avcodec.h>
#include <libavutil/frame.h>
#include <libavutil/pixfmt.h>
#include <libavutil/samplefmt.h>

#include "adb.h"
#include "discovery.h"
#include "net.h"
#include "ts-demux.h"

#define S_DEVICE "device"
#define S_MANUAL_HOST "manual_host"
#define S_PORT "port"
#define S_REFRESH "refresh"
#define S_HELP "help"

#define DEVICE_USB "usb"
#define DEVICE_MANUAL "manual"
#define DEVICE_WIFI_PREFIX "wifi:"

#define DEFAULT_PORT 9000
#define STALL_TIMEOUT_NS (3ULL * 1000000000ULL)

struct phone_source {
	obs_source_t *source;

	pthread_mutex_t cfg_mutex;
	char *device;
	char *manual_host;
	int port;
	volatile long config_changed;

	pthread_t thread;
	bool thread_active;
	volatile bool stop;

	AVCodecContext *codec;
	AVCodecContext *audio_codec;
	AVPacket *packet;
	AVFrame *frame;
	AVFrame *audio_frame;
	struct ts_demux demux;
	bool warned_format;
	bool warned_audio_format;
	bool showing_frame;

	/* Phone clock -> OBS clock, learned from when video frames are shown. */
	int64_t clock_offset_ns;
	bool clock_valid;
};

/* ------------------------------------------------------------------ decoding */

static bool open_decoder(struct phone_source *ps)
{
	const AVCodec *codec = avcodec_find_decoder(AV_CODEC_ID_H264);
	if (!codec)
		return false;
	ps->codec = avcodec_alloc_context3(codec);
	if (!ps->codec)
		return false;
	ps->codec->flags |= AV_CODEC_FLAG_LOW_DELAY;
	ps->codec->flags2 |= AV_CODEC_FLAG2_FAST;
	ps->codec->thread_type = FF_THREAD_SLICE; /* frame threading would add a frame of delay per thread */
	ps->codec->thread_count = 0;
	if (avcodec_open2(ps->codec, codec, NULL) < 0)
		return false;
	ps->packet = av_packet_alloc();
	ps->frame = av_frame_alloc();
	ps->audio_frame = av_frame_alloc();

	/* Sound is optional: without an AAC decoder the picture still works. */
	const AVCodec *aac = avcodec_find_decoder(AV_CODEC_ID_AAC);
	if (aac) {
		ps->audio_codec = avcodec_alloc_context3(aac);
		if (ps->audio_codec && avcodec_open2(ps->audio_codec, aac, NULL) < 0)
			avcodec_free_context(&ps->audio_codec);
	}
	if (!ps->audio_codec)
		blog(LOG_WARNING, "[phonestream] AAC decoder unavailable, sound disabled");
	return ps->packet && ps->frame && ps->audio_frame;
}

static void close_decoder(struct phone_source *ps)
{
	av_frame_free(&ps->audio_frame);
	av_frame_free(&ps->frame);
	av_packet_free(&ps->packet);
	avcodec_free_context(&ps->audio_codec);
	avcodec_free_context(&ps->codec);
}

static int64_t pts_to_ns(int64_t pts_90k)
{
	return pts_90k * 100000 / 9;
}

/* Called for each shown video frame: tracks the offset between the phone's clock and ours. */
static void update_clock(struct phone_source *ps, int64_t pts_90k, uint64_t now)
{
	if (pts_90k < 0)
		return;
	int64_t candidate = (int64_t)now - pts_to_ns(pts_90k);
	int64_t diff = candidate - ps->clock_offset_ns;
	if (!ps->clock_valid || diff > 1000000000LL || diff < -1000000000LL) {
		ps->clock_offset_ns = candidate; /* first frame, or the phone restarted its clock */
		ps->clock_valid = true;
	} else {
		ps->clock_offset_ns += diff / 16; /* smooth out network jitter */
	}
}

static enum video_format obs_format(enum AVPixelFormat f)
{
	switch (f) {
	case AV_PIX_FMT_YUV420P:
	case AV_PIX_FMT_YUVJ420P:
		return VIDEO_FORMAT_I420;
	case AV_PIX_FMT_NV12:
		return VIDEO_FORMAT_NV12;
	default:
		return VIDEO_FORMAT_NONE;
	}
}

static void output_frame(struct phone_source *ps, const AVFrame *f, uint64_t now)
{
	enum video_format format = obs_format(f->format);
	if (format == VIDEO_FORMAT_NONE) {
		if (!ps->warned_format)
			blog(LOG_WARNING, "[phonestream] unsupported pixel format %d", f->format);
		ps->warned_format = true;
		return;
	}

	struct obs_source_frame out = {0};
	out.width = (uint32_t)f->width;
	out.height = (uint32_t)f->height;
	out.format = format;
	for (int i = 0; i < 3; i++) {
		out.data[i] = f->data[i];
		out.linesize[i] = (uint32_t)f->linesize[i];
	}
	/* Present immediately: the source is unbuffered, so the phone's clock doesn't matter here. */
	out.timestamp = now;

	enum video_colorspace cs = f->colorspace == AVCOL_SPC_BT709 ? VIDEO_CS_709 : VIDEO_CS_601;
	enum video_range_type range =
		(f->color_range == AVCOL_RANGE_JPEG || f->format == AV_PIX_FMT_YUVJ420P) ? VIDEO_RANGE_FULL
											   : VIDEO_RANGE_PARTIAL;
	out.full_range = range == VIDEO_RANGE_FULL;
	video_format_get_parameters_for_format(cs, range, format, out.color_matrix, out.color_range_min,
					       out.color_range_max);

	obs_source_output_video(ps->source, &out);
	ps->showing_frame = true;
}

static void on_access_unit(void *opaque, const uint8_t *data, size_t size, int64_t pts_90k)
{
	struct phone_source *ps = opaque;
	if (av_new_packet(ps->packet, (int)size) < 0)
		return;
	memcpy(ps->packet->data, data, size);
	int r = avcodec_send_packet(ps->codec, ps->packet);
	av_packet_unref(ps->packet);
	if (r < 0)
		return; /* e.g. P-frame before the first key frame: skip */
	while (avcodec_receive_frame(ps->codec, ps->frame) == 0) {
		uint64_t now = os_gettime_ns();
		update_clock(ps, pts_90k, now);
		output_frame(ps, ps->frame, now);
		av_frame_unref(ps->frame);
	}
}

static bool obs_audio_format(enum AVSampleFormat f, enum audio_format *out)
{
	switch (f) {
	case AV_SAMPLE_FMT_FLTP:
		*out = AUDIO_FORMAT_FLOAT_PLANAR;
		return true;
	case AV_SAMPLE_FMT_FLT:
		*out = AUDIO_FORMAT_FLOAT;
		return true;
	case AV_SAMPLE_FMT_S16P:
		*out = AUDIO_FORMAT_16BIT_PLANAR;
		return true;
	case AV_SAMPLE_FMT_S16:
		*out = AUDIO_FORMAT_16BIT;
		return true;
	default:
		return false;
	}
}

static void output_audio(struct phone_source *ps, const AVFrame *f, int64_t pts_90k)
{
	enum audio_format format;
	int channels = f->ch_layout.nb_channels;
	if (!obs_audio_format(f->format, &format) || channels < 1 || channels > 2) {
		if (!ps->warned_audio_format)
			blog(LOG_WARNING, "[phonestream] unsupported audio: format %d, %d channels", f->format, channels);
		ps->warned_audio_format = true;
		return;
	}

	struct obs_source_audio out = {0};
	for (int i = 0; i < MAX_AV_PLANES && f->data[i]; i++)
		out.data[i] = f->data[i];
	out.frames = (uint32_t)f->nb_samples;
	out.speakers = channels == 1 ? SPEAKERS_MONO : SPEAKERS_STEREO;
	out.format = format;
	out.samples_per_sec = (uint32_t)f->sample_rate;
	/* Same clock mapping as the picture, so lips and sound line up. */
	out.timestamp = (uint64_t)(pts_to_ns(pts_90k) + ps->clock_offset_ns);
	obs_source_output_audio(ps->source, &out);
}

static void on_audio_frame(void *opaque, const uint8_t *data, size_t size, int64_t pts_90k)
{
	struct phone_source *ps = opaque;
	if (!ps->audio_codec || !ps->clock_valid || pts_90k < 0)
		return; /* sound waits for the first picture, which sets the clock */
	if (av_new_packet(ps->packet, (int)size) < 0)
		return;
	memcpy(ps->packet->data, data, size);
	int r = avcodec_send_packet(ps->audio_codec, ps->packet);
	av_packet_unref(ps->packet);
	if (r < 0)
		return;
	int64_t pts = pts_90k;
	while (avcodec_receive_frame(ps->audio_codec, ps->audio_frame) == 0) {
		output_audio(ps, ps->audio_frame, pts);
		if (ps->audio_frame->sample_rate > 0)
			pts += (int64_t)ps->audio_frame->nb_samples * 90000 / ps->audio_frame->sample_rate;
		av_frame_unref(ps->audio_frame);
	}
}

/* ------------------------------------------------------------------ connection loop */

struct target {
	char host[96];
	uint16_t port;
	bool usb;
};

/* Turns the chosen device into an address. Returns false while a Wi-Fi phone isn't visible. */
static bool resolve_target(struct phone_source *ps, struct target *t)
{
	bool ok = true;
	pthread_mutex_lock(&ps->cfg_mutex);
	const char *device = ps->device ? ps->device : DEVICE_USB;
	t->port = (uint16_t)ps->port;
	t->usb = false;
	if (strcmp(device, DEVICE_USB) == 0) {
		snprintf(t->host, sizeof(t->host), "127.0.0.1");
		t->usb = true;
	} else if (strcmp(device, DEVICE_MANUAL) == 0) {
		snprintf(t->host, sizeof(t->host), "%s", ps->manual_host ? ps->manual_host : "");
		ok = t->host[0] != 0;
	} else if (strncmp(device, DEVICE_WIFI_PREFIX, strlen(DEVICE_WIFI_PREFIX)) == 0) {
		struct ps_device d;
		ok = ps_discovery_find(device + strlen(DEVICE_WIFI_PREFIX), &d);
		if (ok) {
			snprintf(t->host, sizeof(t->host), "%s", d.ip);
			t->port = d.port;
		}
	} else {
		ok = false;
	}
	pthread_mutex_unlock(&ps->cfg_mutex);
	return ok;
}

static void clear_picture(struct phone_source *ps)
{
	if (ps->showing_frame)
		obs_source_output_video(ps->source, NULL);
	ps->showing_frame = false;
}

static void sleep_unless_stopped(struct phone_source *ps, int ms)
{
	for (int waited = 0; waited < ms && !ps->stop && !os_atomic_load_long(&ps->config_changed); waited += 50)
		os_sleep_ms(50);
}

static void *receive_thread(void *data)
{
	struct phone_source *ps = data;
	os_set_thread_name("phonestream-receive");
	uint8_t *buf = bmalloc(64 * 1024);
	struct target t;
	char last_log[160] = {0};
	char status[160];
	ps_socket s;
	uint64_t last_data;

	while (!ps->stop) {
		os_atomic_set_long(&ps->config_changed, 0);

		if (!resolve_target(ps, &t)) {
			snprintf(status, sizeof(status), "waiting for the selected phone to appear on the network");
			goto retry;
		}
		if (t.usb && !ps_adb_forward(t.port)) {
			snprintf(status, sizeof(status), "%s",
				 ps_adb_path() ? "USB: phone not found by adb (cable, USB debugging allowed?)"
					       : "USB: adb not found (install Android platform-tools)");
			goto retry;
		}

		s = ps_tcp_connect(t.host, t.port, 2000);
		if (s == PS_INVALID_SOCKET) {
			snprintf(status, sizeof(status), "no stream at %s:%u (press Start in the app)", t.host, t.port);
			goto retry;
		}

		blog(LOG_INFO, "[phonestream] connected to %s:%u%s", t.host, t.port, t.usb ? " (USB)" : "");
		last_log[0] = 0;
		ts_demux_reset(&ps->demux);
		avcodec_flush_buffers(ps->codec);
		if (ps->audio_codec)
			avcodec_flush_buffers(ps->audio_codec);
		ps->clock_valid = false;
		last_data = os_gettime_ns();

		while (!ps->stop && !os_atomic_load_long(&ps->config_changed)) {
			int n = ps_recv(s, buf, 64 * 1024, 500);
			if (n < 0)
				break;
			if (n == 0) {
				if (os_gettime_ns() - last_data > STALL_TIMEOUT_NS)
					break; /* phone stopped streaming without closing */
				continue;
			}
			last_data = os_gettime_ns();
			ts_demux_feed(&ps->demux, buf, (size_t)n);
		}
		ps_socket_close(s);
		blog(LOG_INFO, "[phonestream] disconnected from %s:%u", t.host, t.port);
		clear_picture(ps);
		snprintf(status, sizeof(status), "disconnected");

	retry:
		if (strcmp(status, last_log) != 0) {
			blog(LOG_INFO, "[phonestream] %s", status);
			snprintf(last_log, sizeof(last_log), "%s", status);
		}
		clear_picture(ps);
		sleep_unless_stopped(ps, 1000);
	}

	bfree(buf);
	return NULL;
}

/* ------------------------------------------------------------------ obs_source_info */

static const char *phone_get_name(void *unused)
{
	(void)unused;
	return obs_module_text("PhoneCamera");
}

static void phone_update(void *data, obs_data_t *settings)
{
	struct phone_source *ps = data;
	pthread_mutex_lock(&ps->cfg_mutex);
	bfree(ps->device);
	bfree(ps->manual_host);
	ps->device = bstrdup(obs_data_get_string(settings, S_DEVICE));
	ps->manual_host = bstrdup(obs_data_get_string(settings, S_MANUAL_HOST));
	ps->port = (int)obs_data_get_int(settings, S_PORT);
	if (ps->port <= 0 || ps->port > 65535)
		ps->port = DEFAULT_PORT;
	pthread_mutex_unlock(&ps->cfg_mutex);
	os_atomic_set_long(&ps->config_changed, 1);
}

static void *phone_create(obs_data_t *settings, obs_source_t *source)
{
	struct phone_source *ps = bzalloc(sizeof(*ps));
	ps->source = source;
	pthread_mutex_init(&ps->cfg_mutex, NULL);
	ts_demux_init(&ps->demux, on_access_unit, on_audio_frame, ps);

	if (!open_decoder(ps)) {
		blog(LOG_ERROR, "[phonestream] H.264 decoder unavailable");
		close_decoder(ps);
		ts_demux_free(&ps->demux);
		pthread_mutex_destroy(&ps->cfg_mutex);
		bfree(ps);
		return NULL;
	}

	obs_source_set_async_unbuffered(source, true);
	phone_update(ps, settings);
	ps->thread_active = pthread_create(&ps->thread, NULL, receive_thread, ps) == 0;
	return ps;
}

static void phone_destroy(void *data)
{
	struct phone_source *ps = data;
	ps->stop = true;
	if (ps->thread_active)
		pthread_join(ps->thread, NULL);
	close_decoder(ps);
	ts_demux_free(&ps->demux);
	bfree(ps->device);
	bfree(ps->manual_host);
	pthread_mutex_destroy(&ps->cfg_mutex);
	bfree(ps);
}

static void phone_defaults(obs_data_t *settings)
{
	obs_data_set_default_string(settings, S_DEVICE, DEVICE_USB);
	obs_data_set_default_int(settings, S_PORT, DEFAULT_PORT);
}

static void fill_device_list(obs_property_t *list, const char *current)
{
	obs_property_list_clear(list);
	obs_property_list_add_string(list, obs_module_text("Device.Usb"), DEVICE_USB);

	struct ps_device devices[PS_MAX_DEVICES];
	size_t n = ps_discovery_list(devices, PS_MAX_DEVICES);
	bool current_listed = !current || strncmp(current, DEVICE_WIFI_PREFIX, strlen(DEVICE_WIFI_PREFIX)) != 0;
	struct dstr label = {0}, value = {0};
	for (size_t i = 0; i < n; i++) {
		dstr_printf(&label, "%s — Wi-Fi (%s)", devices[i].name, devices[i].ip);
		dstr_printf(&value, "%s%s", DEVICE_WIFI_PREFIX, devices[i].name);
		obs_property_list_add_string(list, label.array, value.array);
		if (current && strcmp(current, value.array) == 0)
			current_listed = true;
	}
	if (!current_listed) {
		/* keep the saved phone selectable while it is offline */
		dstr_printf(&label, "%s — %s", current + strlen(DEVICE_WIFI_PREFIX), obs_module_text("Device.Offline"));
		obs_property_list_add_string(list, label.array, current);
	}
	dstr_free(&label);
	dstr_free(&value);
	obs_property_list_add_string(list, obs_module_text("Device.Manual"), DEVICE_MANUAL);
}

static bool device_modified(obs_properties_t *props, obs_property_t *p, obs_data_t *settings)
{
	(void)p;
	const char *device = obs_data_get_string(settings, S_DEVICE);
	bool manual = strcmp(device, DEVICE_MANUAL) == 0;
	bool wifi = strncmp(device, DEVICE_WIFI_PREFIX, strlen(DEVICE_WIFI_PREFIX)) == 0;
	obs_property_set_visible(obs_properties_get(props, S_MANUAL_HOST), manual);
	obs_property_set_visible(obs_properties_get(props, S_PORT), !wifi);
	return true;
}

static bool refresh_clicked(obs_properties_t *props, obs_property_t *p, void *data)
{
	(void)p;
	struct phone_source *ps = data;
	const char *current = NULL;
	obs_data_t *settings = ps ? obs_source_get_settings(ps->source) : NULL;
	if (settings)
		current = obs_data_get_string(settings, S_DEVICE);
	fill_device_list(obs_properties_get(props, S_DEVICE), current);
	obs_data_release(settings);
	return true;
}

static obs_properties_t *phone_properties(void *data)
{
	struct phone_source *ps = data;
	obs_properties_t *props = obs_properties_create();

	obs_property_t *list = obs_properties_add_list(props, S_DEVICE, obs_module_text("Device"),
						       OBS_COMBO_TYPE_LIST, OBS_COMBO_FORMAT_STRING);
	obs_data_t *settings = ps ? obs_source_get_settings(ps->source) : NULL;
	fill_device_list(list, settings ? obs_data_get_string(settings, S_DEVICE) : NULL);
	obs_data_release(settings);
	obs_property_set_modified_callback(list, device_modified);

	obs_properties_add_button2(props, S_REFRESH, obs_module_text("Refresh"), refresh_clicked, ps);
	obs_properties_add_text(props, S_MANUAL_HOST, obs_module_text("ManualHost"), OBS_TEXT_DEFAULT);
	obs_properties_add_int(props, S_PORT, obs_module_text("Port"), 1024, 65535, 1);

	obs_property_t *help = obs_properties_add_text(
		props, S_HELP, obs_module_text(ps_adb_path() ? "Help" : "Help.NoAdb"), OBS_TEXT_INFO);
	obs_property_text_set_info_word_wrap(help, true);
	return props;
}

struct obs_source_info phone_source_info = {
	.id = "phonestream_source",
	.type = OBS_SOURCE_TYPE_INPUT,
	.output_flags = OBS_SOURCE_ASYNC_VIDEO | OBS_SOURCE_AUDIO | OBS_SOURCE_DO_NOT_DUPLICATE,
	.icon_type = OBS_ICON_TYPE_CAMERA,
	.get_name = phone_get_name,
	.create = phone_create,
	.destroy = phone_destroy,
	.update = phone_update,
	.get_defaults = phone_defaults,
	.get_properties = phone_properties,
};
