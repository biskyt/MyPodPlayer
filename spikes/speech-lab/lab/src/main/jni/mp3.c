// The lab's MP3 decoder inside the app: minimp3 (public domain, CC0), with the app's change to mono at a lower rate.
#define MINIMP3_IMPLEMENTATION
#include "minimp3.h"
#include <stdio.h>
#include <string.h>

#define FILE_BUFFER (256 * 1024)
#define OUT_CHUNK 8000
#define REFILL (16 * 1024)

typedef void (*pcm_sink)(void *context, const short *samples, int count);

// Decodes the file up to toMs, as mono at outRate, and gives the samples to sink in chunks. Each output sample is the
// mean of the input samples in its time (as core's Resampler). Gives the number of samples.
long long decode_file(FILE *file, long long toMs, int outRate, pcm_sink sink, void *context) {
    static uint8_t buffer[FILE_BUFFER];
    short frame[MINIMP3_MAX_SAMPLES_PER_FRAME];
    short out[OUT_CHUNK];
    int filled = 0, pos = 0, eof = 0, outCount = 0;
    long long total = 0, sum = 0, inFrames = 0;
    int count = 0;
    double position = 0;
    mp3dec_t decoder;
    mp3dec_init(&decoder);
    for (;;) {
        if (!eof && filled - pos < REFILL) {
            memmove(buffer, buffer + pos, filled - pos);
            filled -= pos;
            pos = 0;
            size_t n = fread(buffer + filled, 1, FILE_BUFFER - filled, file);
            if (n == 0) eof = 1;
            filled += (int) n;
        }
        mp3dec_frame_info_t info;
        int samples = mp3dec_decode_frame(&decoder, buffer + pos, filled - pos, frame, &info);
        if (info.frame_bytes == 0) {
            if (eof) break;
            // No frame in much data: one byte on, so that the loop cannot stop here. With little data, the next turn reads more.
            if (filled - pos >= REFILL) pos++;
            continue;
        }
        pos += info.frame_bytes;
        if (samples <= 0) continue;
        double step = (double) info.hz / outRate;
        for (int i = 0; i < samples; i++) {
            int mono = 0;
            for (int c = 0; c < info.channels; c++) mono += frame[i * info.channels + c];
            sum += mono / info.channels;
            count++;
            position += 1.0;
            if (position >= step) {
                position -= step;
                out[outCount++] = (short) (sum / count);
                sum = 0;
                count = 0;
                if (outCount == OUT_CHUNK) {
                    sink(context, out, outCount);
                    total += outCount;
                    outCount = 0;
                }
            }
        }
        inFrames += samples;
        if (inFrames * 1000 / info.hz >= toMs) break;
    }
    if (outCount > 0) {
        sink(context, out, outCount);
        total += outCount;
    }
    return total;
}

#ifndef LAB_HOST_TEST
#include <jni.h>

struct java_sink {
    JNIEnv *env;
    jobject sink;
    jmethodID method;
    jshortArray chunk;
};

static void to_java(void *context, const short *samples, int count) {
    struct java_sink *j = context;
    (*j->env)->SetShortArrayRegion(j->env, j->chunk, 0, count, samples);
    (*j->env)->CallVoidMethod(j->env, j->sink, j->method, j->chunk, count);
}

JNIEXPORT jlong JNICALL Java_com_biskyt_mypodplayer_lab_Mp3_decode(JNIEnv *env, jclass type, jstring path, jlong toMs, jint outRate, jobject sink) {
    const char *name = (*env)->GetStringUTFChars(env, path, NULL);
    FILE *file = fopen(name, "rb");
    (*env)->ReleaseStringUTFChars(env, path, name);
    if (!file) return -1;
    struct java_sink j = {env, sink, (*env)->GetMethodID(env, (*env)->GetObjectClass(env, sink), "pcm", "([SI)V"), (*env)->NewShortArray(env, OUT_CHUNK)};
    long long total = decode_file(file, toMs, outRate, to_java, &j);
    fclose(file);
    return total;
}
#endif
