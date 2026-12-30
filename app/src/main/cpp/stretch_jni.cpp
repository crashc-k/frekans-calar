// "Süre aynı" modu: Signalsmith Stretch (MIT) yalnız süreyi uzatır/kısaltır (perde
// aynı); perdeyi ardından sinc yeniden örnekleme tam oranla değiştirir. Faz
// vokoderinin kendi perde kaydırması frekansta ~0,6 sent sapma veriyordu.
#include <jni.h>
#include <vector>
#include "signalsmith-stretch.h"

#define JNI(name) Java_io_github_frekanscalar_convert_Native_##name

namespace {
struct Stretcher {
    signalsmith::stretch::SignalsmithStretch<float> stretch{7}; // sabit tohum: aynı girdi, aynı çıktı
    int channels;
    std::vector<std::vector<float>> in, out;
    std::vector<float *> inPointers, outPointers;

    Stretcher(int channelCount) : channels(channelCount), in(channelCount), out(channelCount),
                                  inPointers(channelCount), outPointers(channelCount) {}

    void load(const float *interleaved, int frames) {
        for (int c = 0; c < channels; ++c) {
            in[c].resize(frames);
            for (int i = 0; i < frames; ++i) in[c][i] = interleaved[i * channels + c];
            inPointers[c] = in[c].data();
        }
    }

    void prepare(int frames) {
        for (int c = 0; c < channels; ++c) {
            out[c].assign(frames, 0.f);
            outPointers[c] = out[c].data();
        }
    }

    void store(float *interleaved, int frames) const {
        for (int c = 0; c < channels; ++c)
            for (int i = 0; i < frames; ++i) interleaved[i * channels + c] = out[c][i];
    }
};

Stretcher *get(jlong h) { return reinterpret_cast<Stretcher *>(h); }
}

extern "C" JNIEXPORT jlong JNICALL JNI(stretchCreate)(
        JNIEnv *, jobject, jint channels, jint sampleRate) {
    auto *s = new Stretcher(channels);
    s->stretch.presetDefault(channels, static_cast<float>(sampleRate));
    return reinterpret_cast<jlong>(s);
}

/** Baştaki hizalama için gereken giriş karesi; rate = tüketilen giriş / çıkış. */
extern "C" JNIEXPORT jint JNICALL JNI(stretchLatency)(JNIEnv *, jobject, jlong h, jdouble rate) {
    return get(h)->stretch.outputSeekLength(static_cast<float>(rate));
}

extern "C" JNIEXPORT void JNICALL JNI(stretchSeek)(JNIEnv *env, jobject, jlong h, jfloatArray pcm, jint frames) {
    jfloat *data = env->GetFloatArrayElements(pcm, nullptr);
    get(h)->load(data, frames);
    env->ReleaseFloatArrayElements(pcm, data, JNI_ABORT);
    get(h)->stretch.outputSeek(get(h)->inPointers, frames);
}

extern "C" JNIEXPORT void JNICALL JNI(stretchProcess)(
        JNIEnv *env, jobject, jlong h, jfloatArray pcm, jint frames, jfloatArray output, jint outputFrames) {
    Stretcher *s = get(h);
    jfloat *data = env->GetFloatArrayElements(pcm, nullptr);
    s->load(data, frames);
    env->ReleaseFloatArrayElements(pcm, data, JNI_ABORT);
    s->prepare(outputFrames);
    s->stretch.process(s->inPointers, frames, s->outPointers, outputFrames);
    jfloat *result = env->GetFloatArrayElements(output, nullptr);
    s->store(result, outputFrames);
    env->ReleaseFloatArrayElements(output, result, 0);
}

extern "C" JNIEXPORT void JNICALL JNI(stretchFlush)(
        JNIEnv *env, jobject, jlong h, jfloatArray output, jint frames, jdouble rate) {
    Stretcher *s = get(h);
    s->prepare(frames);
    s->stretch.flush(s->outPointers, frames, static_cast<float>(rate));
    jfloat *result = env->GetFloatArrayElements(output, nullptr);
    s->store(result, frames);
    env->ReleaseFloatArrayElements(output, result, 0);
}

extern "C" JNIEXPORT void JNICALL JNI(stretchDestroy)(JNIEnv *, jobject, jlong h) {
    delete get(h);
}
