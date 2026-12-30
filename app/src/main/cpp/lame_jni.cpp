#include <jni.h>
#include <lame.h>
#include <vector>

#define JNI(name) Java_io_github_frekanscalar_convert_Native_##name

static lame_t handle(jlong h) { return reinterpret_cast<lame_t>(h); }

extern "C" JNIEXPORT jlong JNICALL JNI(lameOpen)(JNIEnv *, jobject, jint sampleRate, jint channels, jint kbps) {
    lame_t lame = lame_init();
    if (!lame) return 0;
    lame_set_in_samplerate(lame, sampleRate);
    lame_set_out_samplerate(lame, sampleRate);
    lame_set_num_channels(lame, channels);
    lame_set_mode(lame, channels == 1 ? MONO : JOINT_STEREO);
    lame_set_VBR(lame, vbr_off);
    lame_set_brate(lame, kbps);
    lame_set_quality(lame, 2);
    lame_set_write_id3tag_automatic(lame, 0); // ID3v2.3 etiketini Kotlin yazar
    lame_set_bWriteVbrTag(lame, 1);           // Info çerçevesi: kesintisiz çalma bilgisi
    if (lame_init_params(lame) < 0) {
        lame_close(lame);
        return 0;
    }
    return reinterpret_cast<jlong>(lame);
}

extern "C" JNIEXPORT jint JNICALL JNI(lameEncode)(
        JNIEnv *env, jobject, jlong h, jfloatArray pcm, jint frames, jbyteArray out) {
    jfloat *in = env->GetFloatArrayElements(pcm, nullptr);
    jbyte *bytes = env->GetByteArrayElements(out, nullptr);
    auto *dst = reinterpret_cast<unsigned char *>(bytes);
    int size = env->GetArrayLength(out);
    int written = lame_get_num_channels(handle(h)) == 1
        ? lame_encode_buffer_ieee_float(handle(h), in, in, frames, dst, size)
        : lame_encode_buffer_interleaved_ieee_float(handle(h), in, frames, dst, size);
    env->ReleaseFloatArrayElements(pcm, in, JNI_ABORT);
    env->ReleaseByteArrayElements(out, bytes, 0);
    return written;
}

extern "C" JNIEXPORT jint JNICALL JNI(lameFlush)(JNIEnv *env, jobject, jlong h, jbyteArray out) {
    jbyte *bytes = env->GetByteArrayElements(out, nullptr);
    int written = lame_encode_flush(
        handle(h), reinterpret_cast<unsigned char *>(bytes), env->GetArrayLength(out));
    env->ReleaseByteArrayElements(out, bytes, 0);
    return written;
}

extern "C" JNIEXPORT jint JNICALL JNI(lameTagFrame)(JNIEnv *env, jobject, jlong h, jbyteArray out) {
    jbyte *bytes = env->GetByteArrayElements(out, nullptr);
    size_t written = lame_get_lametag_frame(
        handle(h), reinterpret_cast<unsigned char *>(bytes), env->GetArrayLength(out));
    env->ReleaseByteArrayElements(out, bytes, 0);
    return static_cast<jint>(written);
}

extern "C" JNIEXPORT void JNICALL JNI(lameClose)(JNIEnv *, jobject, jlong h) {
    lame_close(handle(h));
}
