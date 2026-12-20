/*
 * Decoders built into Windows (Media Foundation): the Microsoft H.264 and AAC decoder MFTs.
 * Using them instead of FFmpeg means the plugin works with any OBS version, whatever FFmpeg
 * that version ships. Decoders must be created, used and destroyed on the same thread.
 */
#define COBJMACROS
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <mfapi.h>
#include <mferror.h>
#include <mfidl.h>
#include <mftransform.h>

#include <stdlib.h>
#include <string.h>

#include "decoder.h"

/* Declared here rather than taken from wmcodecdsp.h / codecapi.h, which differ between SDKs. */
static const GUID PS_CLSID_H264_DECODER = {0x62ce7e72, 0x4c71, 0x4d20, {0xb1, 0x5d, 0x45, 0x28, 0x31, 0xa8, 0x7d, 0x9d}};
static const GUID PS_CLSID_AAC_DECODER = {0x32d186a7, 0x218f, 0x4c75, {0x88, 0x76, 0xdd, 0x77, 0x27, 0x3a, 0x89, 0x99}};
static const GUID PS_AV_LOW_LATENCY_MODE = {0x9c27891a, 0xed7a, 0x40e1, {0x88, 0xe8, 0xb2, 0x27, 0x27, 0xa0, 0x24, 0xee}};

#define HNS_PER_SECOND 10000000LL

static bool mf_started;

bool ps_decoders_startup(void)
{
	mf_started = SUCCEEDED(MFStartup(MF_VERSION, MFSTARTUP_LITE));
	return mf_started;
}

void ps_decoders_shutdown(void)
{
	if (mf_started)
		MFShutdown();
	mf_started = false;
}

const char *ps_decoders_name(void)
{
	return "Windows Media Foundation";
}

/* ------------------------------------------------------------------ common MFT plumbing */

struct mft {
	IMFTransform *t;
	bool com;
	bool provides_samples;
	DWORD out_size;
	IMFSample *out_sample; /* reused when we allocate output ourselves */
};

static bool mft_create(struct mft *m, const GUID *clsid)
{
	if (!m->com)
		m->com = SUCCEEDED(CoInitializeEx(NULL, COINIT_MULTITHREADED));
	return SUCCEEDED(CoCreateInstance(clsid, NULL, CLSCTX_INPROC_SERVER, &IID_IMFTransform, (void **)&m->t));
}

static void mft_release_transform(struct mft *m)
{
	if (m->out_sample)
		IMFSample_Release(m->out_sample);
	m->out_sample = NULL;
	if (m->t)
		IMFTransform_Release(m->t);
	m->t = NULL;
}

static void mft_destroy(struct mft *m)
{
	mft_release_transform(m);
	if (m->com)
		CoUninitialize();
	m->com = false;
}

/* Re-reads how output is allocated, e.g. after the output type changed. */
static void mft_refresh_output_info(struct mft *m)
{
	MFT_OUTPUT_STREAM_INFO info = {0};
	IMFTransform_GetOutputStreamInfo(m->t, 0, &info);
	m->provides_samples =
		(info.dwFlags & (MFT_OUTPUT_STREAM_PROVIDES_SAMPLES | MFT_OUTPUT_STREAM_CAN_PROVIDE_SAMPLES)) != 0;
	m->out_size = info.cbSize;
	if (m->out_sample)
		IMFSample_Release(m->out_sample);
	m->out_sample = NULL;
}

static void mft_begin(struct mft *m)
{
	mft_refresh_output_info(m);
	IMFTransform_ProcessMessage(m->t, MFT_MESSAGE_NOTIFY_BEGIN_STREAMING, 0);
	IMFTransform_ProcessMessage(m->t, MFT_MESSAGE_NOTIFY_START_OF_STREAM, 0);
}

static IMFSample *new_sample(DWORD size)
{
	IMFSample *s = NULL;
	IMFMediaBuffer *b = NULL;
	if (FAILED(MFCreateSample(&s)))
		return NULL;
	if (FAILED(MFCreateMemoryBuffer(size, &b))) {
		IMFSample_Release(s);
		return NULL;
	}
	IMFSample_AddBuffer(s, b);
	IMFMediaBuffer_Release(b);
	return s;
}

static HRESULT mft_input(struct mft *m, const uint8_t *data, size_t size, LONGLONG time_hns)
{
	IMFSample *s = new_sample((DWORD)size);
	if (!s)
		return E_OUTOFMEMORY;
	IMFMediaBuffer *b = NULL;
	BYTE *p = NULL;
	HRESULT hr = IMFSample_GetBufferByIndex(s, 0, &b);
	if (SUCCEEDED(hr))
		hr = IMFMediaBuffer_Lock(b, &p, NULL, NULL);
	if (SUCCEEDED(hr)) {
		memcpy(p, data, size);
		IMFMediaBuffer_Unlock(b);
		IMFMediaBuffer_SetCurrentLength(b, (DWORD)size);
		IMFSample_SetSampleTime(s, time_hns);
		hr = IMFTransform_ProcessInput(m->t, 0, s, 0);
	}
	if (b)
		IMFMediaBuffer_Release(b);
	IMFSample_Release(s);
	return hr;
}

/* On success *out holds a sample the caller releases. */
static HRESULT mft_output(struct mft *m, IMFSample **out, DWORD min_size)
{
	MFT_OUTPUT_DATA_BUFFER b = {0};
	if (!m->provides_samples) {
		if (!m->out_sample)
			m->out_sample = new_sample(m->out_size > min_size ? m->out_size : min_size);
		if (!m->out_sample)
			return E_OUTOFMEMORY;
		IMFMediaBuffer *buf = NULL;
		if (SUCCEEDED(IMFSample_GetBufferByIndex(m->out_sample, 0, &buf))) {
			IMFMediaBuffer_SetCurrentLength(buf, 0);
			IMFMediaBuffer_Release(buf);
		}
		b.pSample = m->out_sample;
	}
	DWORD status = 0;
	HRESULT hr = IMFTransform_ProcessOutput(m->t, 0, 1, &b, &status);
	if (b.pEvents)
		IMFCollection_Release(b.pEvents);
	if (FAILED(hr)) {
		if (m->provides_samples && b.pSample)
			IMFSample_Release(b.pSample);
		return hr;
	}
	if (!b.pSample)
		return MF_E_TRANSFORM_NEED_MORE_INPUT;
	if (!m->provides_samples)
		IMFSample_AddRef(b.pSample);
	*out = b.pSample;
	return S_OK;
}

static void mft_flush(struct mft *m)
{
	if (m->t)
		IMFTransform_ProcessMessage(m->t, MFT_MESSAGE_COMMAND_FLUSH, 0);
}

static UINT32 get_u32(IMFMediaType *type, REFGUID key, UINT32 fallback)
{
	UINT32 v;
	return SUCCEEDED(IMFMediaType_GetUINT32(type, key, &v)) ? v : fallback;
}

/* ------------------------------------------------------------------ H.264 */

struct ps_video_decoder {
	struct mft m;
	UINT32 frame_width;  /* decoded buffer size, e.g. 1920x1088 */
	UINT32 frame_height;
	UINT32 show_width;   /* visible part, e.g. 1920x1080 */
	UINT32 show_height;
	LONG stride;
	bool bt709;
	bool full_range;
	LONGLONG time_hns;
};

static void video_read_format(struct ps_video_decoder *d)
{
	IMFMediaType *type = NULL;
	if (FAILED(IMFTransform_GetOutputCurrentType(d->m.t, 0, &type)))
		return;
	UINT64 size = 0;
	if (SUCCEEDED(IMFMediaType_GetUINT64(type, &MF_MT_FRAME_SIZE, &size))) {
		d->frame_width = (UINT32)(size >> 32);
		d->frame_height = (UINT32)size;
	}
	d->show_width = d->frame_width;
	d->show_height = d->frame_height;
	MFVideoArea area;
	if (SUCCEEDED(IMFMediaType_GetBlob(type, &MF_MT_MINIMUM_DISPLAY_APERTURE, (UINT8 *)&area, sizeof(area),
					   NULL)) &&
	    area.OffsetX.value == 0 && area.OffsetY.value == 0 && area.Area.cx > 0 && area.Area.cy > 0 &&
	    (UINT32)area.Area.cx <= d->frame_width && (UINT32)area.Area.cy <= d->frame_height) {
		d->show_width = (UINT32)area.Area.cx;
		d->show_height = (UINT32)area.Area.cy;
	}
	d->stride = (LONG)get_u32(type, &MF_MT_DEFAULT_STRIDE, d->frame_width);
	d->bt709 = get_u32(type, &MF_MT_YUV_MATRIX, MFVideoTransferMatrix_BT601) == MFVideoTransferMatrix_BT709;
	d->full_range = get_u32(type, &MF_MT_VIDEO_NOMINAL_RANGE, MFNominalRange_16_235) == MFNominalRange_0_255;
	IMFMediaType_Release(type);
}

/* Picks NV12 output, which OBS takes as is. */
static bool video_set_output(struct ps_video_decoder *d)
{
	for (DWORD i = 0;; i++) {
		IMFMediaType *type = NULL;
		if (FAILED(IMFTransform_GetOutputAvailableType(d->m.t, 0, i, &type)))
			return false;
		GUID subtype;
		bool nv12 = SUCCEEDED(IMFMediaType_GetGUID(type, &MF_MT_SUBTYPE, &subtype)) &&
			    IsEqualGUID(&subtype, &MFVideoFormat_NV12);
		bool ok = nv12 && SUCCEEDED(IMFTransform_SetOutputType(d->m.t, 0, type, 0));
		IMFMediaType_Release(type);
		if (ok) {
			video_read_format(d);
			return true;
		}
	}
}

struct ps_video_decoder *ps_video_decoder_create(void)
{
	struct ps_video_decoder *d = calloc(1, sizeof(*d));
	if (!mft_create(&d->m, &PS_CLSID_H264_DECODER))
		goto fail;

	IMFAttributes *attr = NULL;
	if (SUCCEEDED(IMFTransform_GetAttributes(d->m.t, &attr))) {
		/* output each picture as soon as it is decoded instead of queueing several */
		IMFAttributes_SetUINT32(attr, &PS_AV_LOW_LATENCY_MODE, TRUE);
		IMFAttributes_Release(attr);
	}

	IMFMediaType *in = NULL;
	if (FAILED(MFCreateMediaType(&in)))
		goto fail;
	IMFMediaType_SetGUID(in, &MF_MT_MAJOR_TYPE, &MFMediaType_Video);
	IMFMediaType_SetGUID(in, &MF_MT_SUBTYPE, &MFVideoFormat_H264);
	IMFMediaType_SetUINT32(in, &MF_MT_INTERLACE_MODE, MFVideoInterlace_Progressive);
	HRESULT hr = IMFTransform_SetInputType(d->m.t, 0, in, 0);
	IMFMediaType_Release(in);
	if (FAILED(hr) || !video_set_output(d))
		goto fail;
	mft_begin(&d->m);
	return d;
fail:
	ps_video_decoder_destroy(d);
	return NULL;
}

void ps_video_decoder_destroy(struct ps_video_decoder *d)
{
	if (!d)
		return;
	mft_destroy(&d->m);
	free(d);
}

static void video_emit(struct ps_video_decoder *d, IMFSample *s, ps_picture_cb cb, void *opaque)
{
	IMFMediaBuffer *buf = NULL;
	if (FAILED(IMFSample_ConvertToContiguousBuffer(s, &buf)))
		return;

	IMF2DBuffer *b2 = NULL;
	BYTE *base = NULL;
	LONG pitch = 0;
	DWORD len = 0;
	bool locked2d = false, locked = false;
	if (SUCCEEDED(IMFMediaBuffer_QueryInterface(buf, &IID_IMF2DBuffer, (void **)&b2)) &&
	    SUCCEEDED(IMF2DBuffer_Lock2D(b2, &base, &pitch))) {
		locked2d = true;
		len = (DWORD)(pitch > 0 ? pitch : 0) * d->frame_height * 3 / 2;
	} else if (SUCCEEDED(IMFMediaBuffer_Lock(buf, &base, NULL, &len))) {
		locked = true;
		pitch = d->stride > 0 ? d->stride : (LONG)d->frame_width;
	}

	if ((locked || locked2d) && pitch > 0 && d->frame_height > 0 &&
	    (UINT64)len >= (UINT64)pitch * d->frame_height * 3 / 2) {
		struct ps_picture p = {0};
		p.width = d->show_width;
		p.height = d->show_height;
		p.format = PS_PIXEL_NV12;
		p.data[0] = base;
		p.data[1] = base + (size_t)pitch * d->frame_height; /* chroma follows the full decoded height */
		p.linesize[0] = p.linesize[1] = (uint32_t)pitch;
		p.bt709 = d->bt709;
		p.full_range = d->full_range;
		cb(opaque, &p);
	}

	if (locked2d)
		IMF2DBuffer_Unlock2D(b2);
	if (locked)
		IMFMediaBuffer_Unlock(buf);
	if (b2)
		IMF2DBuffer_Release(b2);
	IMFMediaBuffer_Release(buf);
}

static void video_drain(struct ps_video_decoder *d, ps_picture_cb cb, void *opaque)
{
	for (int changes = 0; changes < 4;) {
		IMFSample *s = NULL;
		HRESULT hr = mft_output(&d->m, &s, d->frame_width * d->frame_height * 3 / 2);
		if (hr == MF_E_TRANSFORM_STREAM_CHANGE) {
			/* first SPS, or the phone changed resolution: take the new size */
			changes++;
			if (!video_set_output(d))
				return;
			mft_refresh_output_info(&d->m);
			continue;
		}
		if (FAILED(hr))
			return; /* MF_E_TRANSFORM_NEED_MORE_INPUT, or a broken frame */
		video_emit(d, s, cb, opaque);
		IMFSample_Release(s);
	}
}

void ps_video_decoder_decode(struct ps_video_decoder *d, const uint8_t *data, size_t size, ps_picture_cb cb,
			     void *opaque)
{
	HRESULT hr = mft_input(&d->m, data, size, d->time_hns);
	if (hr == MF_E_NOTACCEPTING) {
		video_drain(d, cb, opaque);
		hr = mft_input(&d->m, data, size, d->time_hns);
	}
	d->time_hns += HNS_PER_SECOND / 30;
	video_drain(d, cb, opaque);
}

void ps_video_decoder_flush(struct ps_video_decoder *d)
{
	mft_flush(&d->m);
}

/* ------------------------------------------------------------------ AAC */

struct ps_audio_decoder {
	struct mft m;
	UINT32 rate;     /* configuration the decoder was set up for, from the ADTS header */
	UINT32 channels;
	bool is_float;
	bool broken;     /* could not be set up for this configuration: don't retry every frame */
};

static const UINT32 adts_rates[16] = {96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050,
				      16000, 12000, 11025, 8000,  7350,  0,     0,     0};

static bool audio_setup(struct ps_audio_decoder *d, UINT32 rate, UINT32 channels)
{
	mft_release_transform(&d->m);
	d->rate = rate;
	d->channels = channels;
	if (!mft_create(&d->m, &PS_CLSID_AAC_DECODER))
		return false;

	IMFMediaType *in = NULL;
	if (FAILED(MFCreateMediaType(&in)))
		return false;
	/* The part of HEAACWAVEINFO after WAVEFORMATEX: payload type 1 = ADTS, profile 0x29 = AAC-LC. */
	static const UINT8 user_data[12] = {1, 0, 0x29, 0, 0, 0, 0, 0, 0, 0, 0, 0};
	IMFMediaType_SetGUID(in, &MF_MT_MAJOR_TYPE, &MFMediaType_Audio);
	IMFMediaType_SetGUID(in, &MF_MT_SUBTYPE, &MFAudioFormat_AAC);
	IMFMediaType_SetUINT32(in, &MF_MT_AUDIO_SAMPLES_PER_SECOND, rate);
	IMFMediaType_SetUINT32(in, &MF_MT_AUDIO_NUM_CHANNELS, channels);
	IMFMediaType_SetUINT32(in, &MF_MT_AAC_PAYLOAD_TYPE, 1);
	IMFMediaType_SetUINT32(in, &MF_MT_AAC_AUDIO_PROFILE_LEVEL_INDICATION, 0x29);
	IMFMediaType_SetBlob(in, &MF_MT_USER_DATA, user_data, sizeof(user_data));
	HRESULT hr = IMFTransform_SetInputType(d->m.t, 0, in, 0);
	IMFMediaType_Release(in);
	if (FAILED(hr))
		return false;

	/* Prefer float output, otherwise 16-bit PCM. */
	IMFMediaType *pcm = NULL, *flt = NULL;
	for (DWORD i = 0;; i++) {
		IMFMediaType *type = NULL;
		if (FAILED(IMFTransform_GetOutputAvailableType(d->m.t, 0, i, &type)))
			break;
		GUID subtype;
		if (SUCCEEDED(IMFMediaType_GetGUID(type, &MF_MT_SUBTYPE, &subtype))) {
			if (!flt && IsEqualGUID(&subtype, &MFAudioFormat_Float) &&
			    get_u32(type, &MF_MT_AUDIO_BITS_PER_SAMPLE, 32) == 32) {
				flt = type;
				continue;
			}
			if (!pcm && IsEqualGUID(&subtype, &MFAudioFormat_PCM) &&
			    get_u32(type, &MF_MT_AUDIO_BITS_PER_SAMPLE, 16) == 16) {
				pcm = type;
				continue;
			}
		}
		IMFMediaType_Release(type);
	}
	bool ok = false;
	if (flt && SUCCEEDED(IMFTransform_SetOutputType(d->m.t, 0, flt, 0))) {
		ok = true;
		d->is_float = true;
	} else if (pcm && SUCCEEDED(IMFTransform_SetOutputType(d->m.t, 0, pcm, 0))) {
		ok = true;
		d->is_float = false;
	}
	if (flt)
		IMFMediaType_Release(flt);
	if (pcm)
		IMFMediaType_Release(pcm);
	if (!ok)
		return false;

	IMFMediaType *out = NULL;
	if (SUCCEEDED(IMFTransform_GetOutputCurrentType(d->m.t, 0, &out))) {
		d->channels = get_u32(out, &MF_MT_AUDIO_NUM_CHANNELS, channels);
		d->rate = get_u32(out, &MF_MT_AUDIO_SAMPLES_PER_SECOND, rate);
		IMFMediaType_Release(out);
	}
	mft_begin(&d->m);
	return true;
}

struct ps_audio_decoder *ps_audio_decoder_create(void)
{
	/* Set up on the first frame, once its ADTS header says the sample rate and channels. Checking
	 * here that the decoder exists lets the caller report a missing one right away. */
	struct ps_audio_decoder *d = calloc(1, sizeof(*d));
	if (!audio_setup(d, 48000, 1)) {
		ps_audio_decoder_destroy(d);
		return NULL;
	}
	return d;
}

void ps_audio_decoder_destroy(struct ps_audio_decoder *d)
{
	if (!d)
		return;
	mft_destroy(&d->m);
	free(d);
}

static void audio_emit(struct ps_audio_decoder *d, IMFSample *s, int64_t fallback_pts, ps_samples_cb cb,
		       void *opaque)
{
	IMFMediaBuffer *buf = NULL;
	BYTE *p = NULL;
	DWORD len = 0;
	if (FAILED(IMFSample_ConvertToContiguousBuffer(s, &buf)))
		return;
	if (SUCCEEDED(IMFMediaBuffer_Lock(buf, &p, NULL, &len))) {
		UINT32 frame_bytes = d->channels * (d->is_float ? 4 : 2);
		LONGLONG t;
		int64_t pts = SUCCEEDED(IMFSample_GetSampleTime(s, &t)) ? (int64_t)(t * 9 / 1000) : fallback_pts;
		if (frame_bytes && len >= frame_bytes && d->channels >= 1 && d->channels <= 2) {
			struct ps_samples out = {0};
			out.data[0] = p;
			out.frames = len / frame_bytes;
			out.channels = d->channels;
			out.sample_rate = d->rate;
			out.format = d->is_float ? PS_SAMPLES_FLOAT : PS_SAMPLES_S16;
			cb(opaque, &out, pts);
		}
		IMFMediaBuffer_Unlock(buf);
	}
	IMFMediaBuffer_Release(buf);
}

void ps_audio_decoder_decode(struct ps_audio_decoder *d, const uint8_t *data, size_t size, int64_t pts_90k,
			     ps_samples_cb cb, void *opaque)
{
	if (size < 7 || data[0] != 0xFF || (data[1] & 0xF0) != 0xF0)
		return; /* not an ADTS frame */
	UINT32 rate = adts_rates[(data[2] >> 2) & 0x0F];
	UINT32 channels = ((data[2] & 0x01) << 2) | (data[3] >> 6);
	if (!rate || channels < 1 || channels > 2)
		return;
	if (rate != d->rate || channels != d->channels || !d->m.t) {
		if (d->broken && rate == d->rate && channels == d->channels)
			return;
		d->broken = !audio_setup(d, rate, channels);
		if (d->broken)
			return;
	}

	LONGLONG time = (LONGLONG)pts_90k * 1000 / 9;
	HRESULT hr = mft_input(&d->m, data, size, time);
	for (int i = 0; i < 8; i++) {
		IMFSample *s = NULL;
		if (FAILED(mft_output(&d->m, &s, 2048 * 2 * 4)))
			break;
		audio_emit(d, s, pts_90k, cb, opaque);
		IMFSample_Release(s);
	}
	if (hr == MF_E_NOTACCEPTING)
		mft_input(&d->m, data, size, time);
}

void ps_audio_decoder_flush(struct ps_audio_decoder *d)
{
	mft_flush(&d->m);
}
