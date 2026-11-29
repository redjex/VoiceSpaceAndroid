#include <jni.h>
#include <cstring>
#include "whisper.h"

extern "C" JNIEXPORT jlong JNICALL Java_com_voicespace_app_StrongQuantizedRecognizer_open(JNIEnv *e, jclass, jstring path) {
    auto p = whisper_context_default_params();
    p.use_gpu = false;
    const char *name = e->GetStringUTFChars(path, nullptr);
    if (!name) return 0;
    auto *ctx = whisper_init_from_file_with_params(name, p);
    e->ReleaseStringUTFChars(path, name);
    return reinterpret_cast<jlong>(ctx);
}

extern "C" JNIEXPORT void JNICALL Java_com_voicespace_app_StrongQuantizedRecognizer_free(JNIEnv *, jclass, jlong ptr) {
    whisper_free(reinterpret_cast<whisper_context *>(ptr));
}

extern "C" JNIEXPORT void JNICALL Java_com_voicespace_app_StrongQuantizedRecognizer_decode(JNIEnv *e, jobject self, jlong ptr, jfloatArray pcm) {
    auto *ctx = reinterpret_cast<whisper_context *>(ptr);
    auto p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    p.language = "ru";
    p.n_threads = 2;
    p.no_context = true;
    p.temperature_inc = 0;
    p.token_timestamps = true;
    p.split_on_word = true;
    p.max_len = 1;
    p.print_progress = p.print_realtime = p.print_timestamps = false;
    auto n = e->GetArrayLength(pcm);
    auto *samples = e->GetFloatArrayElements(pcm, nullptr);
    if (!samples) return;
    int rc = whisper_full(ctx, p, samples, n);
    e->ReleaseFloatArrayElements(pcm, samples, JNI_ABORT);
    if (rc) { e->ThrowNew(e->FindClass("java/lang/IllegalStateException"), "whisper_full failed"); return; }
    auto callback = e->GetMethodID(e->GetObjectClass(self), "word", "(JJ[B)V");
    if (!callback) return;
    for (int i = 0; i < whisper_full_n_segments(ctx); ++i) {
        auto *text = whisper_full_get_segment_text(ctx, i);
        auto len = static_cast<jsize>(strlen(text));
        auto bytes = e->NewByteArray(len);
        if (!bytes) return;
        e->SetByteArrayRegion(bytes, 0, len, reinterpret_cast<const jbyte *>(text));
        e->CallVoidMethod(self, callback, static_cast<jlong>(10 * whisper_full_get_segment_t0(ctx, i)),
                          static_cast<jlong>(10 * whisper_full_get_segment_t1(ctx, i)), bytes);
        e->DeleteLocalRef(bytes);
        if (e->ExceptionCheck()) return;
    }
}
