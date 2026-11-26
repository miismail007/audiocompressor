// JNI bridge between LameEncoder.kt and libmp3lame.
//
// PCM arrives exactly as MediaCodec produced it (interleaved, 16-bit int or
// 32-bit float, any channel count). It is downmixed here to mono float and
// handed to LAME, which resamples to the output rate itself.

#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#include "lame.h"

typedef struct {
    lame_global_flags *gf;
    float *mono;
    size_t mono_cap;
    unsigned char *mp3;
    size_t mp3_cap;
} Encoder;

#define ERR_BAD_ARGS (-100)
#define ERR_NO_MEMORY (-101)
#define ERR_OUT_TOO_SMALL (-102)

static int ensure_capacity(Encoder *e, size_t frames) {
    if (frames > e->mono_cap) {
        float *p = realloc(e->mono, frames * sizeof(float));
        if (!p) return 0;
        e->mono = p;
        e->mono_cap = frames;
    }
    // Worst case from lame.h: 1.25 * num_samples + 7200.
    size_t need = frames + frames / 4 + 7200;
    if (need > e->mp3_cap) {
        unsigned char *p = realloc(e->mp3, need);
        if (!p) return 0;
        e->mp3 = p;
        e->mp3_cap = need;
    }
    return 1;
}

JNIEXPORT jlong JNICALL
Java_com_miismail_voicecompressor_encoder_LameEncoder_nativeInit(
        JNIEnv *env, jclass clazz, jint in_rate, jint out_rate, jint kbps, jint quality) {
    (void) env;
    (void) clazz;
    Encoder *e = calloc(1, sizeof(Encoder));
    if (!e) return 0;
    e->gf = lame_init();
    if (!e->gf) {
        free(e);
        return 0;
    }
    lame_set_in_samplerate(e->gf, in_rate);
    lame_set_num_channels(e->gf, 1);
    lame_set_out_samplerate(e->gf, out_rate);
    lame_set_mode(e->gf, MONO);
    lame_set_VBR(e->gf, vbr_off);
    lame_set_brate(e->gf, kbps);
    lame_set_quality(e->gf, quality);
    // Plain CBR stream: no Xing/LAME info frame (it would need a seek back to
    // the start of the file to fill in). CBR players don't need it.
    lame_set_bWriteVbrTag(e->gf, 0);
    if (lame_init_params(e->gf) < 0) {
        lame_close(e->gf);
        free(e);
        return 0;
    }
    return (jlong) (intptr_t) e;
}

// Encodes `bytes` bytes of interleaved PCM from the direct buffer `pcm`.
// Returns the number of MP3 bytes written to `out`, or a negative error.
JNIEXPORT jint JNICALL
Java_com_miismail_voicecompressor_encoder_LameEncoder_nativeEncode(
        JNIEnv *env, jclass clazz, jlong handle, jobject pcm, jint bytes,
        jint channels, jboolean is_float, jbyteArray out) {
    (void) clazz;
    Encoder *e = (Encoder *) (intptr_t) handle;
    if (!e || channels < 1 || bytes < 0) return ERR_BAD_ARGS;
    const void *src = (*env)->GetDirectBufferAddress(env, pcm);
    if (!src) return ERR_BAD_ARGS;

    const size_t sample_size = is_float ? sizeof(float) : sizeof(int16_t);
    const size_t frames = (size_t) bytes / (sample_size * (size_t) channels);
    if (frames == 0) return 0;
    if (!ensure_capacity(e, frames)) return ERR_NO_MEMORY;

    const float inv = 1.0f / (float) channels;
    if (is_float) {
        const float *in = (const float *) src;
        for (size_t i = 0; i < frames; i++) {
            float sum = 0.0f;
            for (int c = 0; c < channels; c++) sum += in[i * channels + c];
            e->mono[i] = sum * inv;
        }
    } else {
        const int16_t *in = (const int16_t *) src;
        const float scale = inv / 32768.0f;
        for (size_t i = 0; i < frames; i++) {
            int32_t sum = 0;
            for (int c = 0; c < channels; c++) sum += in[i * channels + c];
            e->mono[i] = (float) sum * scale;
        }
    }

    int n = lame_encode_buffer_ieee_float(
            e->gf, e->mono, NULL, (int) frames, e->mp3, (int) e->mp3_cap);
    if (n <= 0) return n;
    if (n > (*env)->GetArrayLength(env, out)) return ERR_OUT_TOO_SMALL;
    (*env)->SetByteArrayRegion(env, out, 0, n, (const jbyte *) e->mp3);
    return n;
}

JNIEXPORT jint JNICALL
Java_com_miismail_voicecompressor_encoder_LameEncoder_nativeFlush(
        JNIEnv *env, jclass clazz, jlong handle, jbyteArray out) {
    (void) clazz;
    Encoder *e = (Encoder *) (intptr_t) handle;
    if (!e) return ERR_BAD_ARGS;
    if (!ensure_capacity(e, 1)) return ERR_NO_MEMORY;
    int n = lame_encode_flush(e->gf, e->mp3, (int) e->mp3_cap);
    if (n <= 0) return n;
    if (n > (*env)->GetArrayLength(env, out)) return ERR_OUT_TOO_SMALL;
    (*env)->SetByteArrayRegion(env, out, 0, n, (const jbyte *) e->mp3);
    return n;
}

JNIEXPORT void JNICALL
Java_com_miismail_voicecompressor_encoder_LameEncoder_nativeClose(
        JNIEnv *env, jclass clazz, jlong handle) {
    (void) env;
    (void) clazz;
    Encoder *e = (Encoder *) (intptr_t) handle;
    if (!e) return;
    lame_close(e->gf);
    free(e->mono);
    free(e->mp3);
    free(e);
}

JNIEXPORT jstring JNICALL
Java_com_miismail_voicecompressor_encoder_LameEncoder_nativeVersion(JNIEnv *env, jclass clazz) {
    (void) clazz;
    return (*env)->NewStringUTF(env, get_lame_version());
}
