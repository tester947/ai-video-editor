// JNI bridge to whisper.cpp: load a model, transcribe 16 kHz mono PCM, return word timings as JSON.
#include <jni.h>
#include <android/log.h>
#include <string>
#include <thread>
#include <algorithm>
#include "whisper.h"

#define TAG "ToonMakerWhisper"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)

namespace {
struct ProgressCtx { JNIEnv* env; jobject listener; jmethodID method; bool* cancel; };

void json_escape(std::string& out, const char* s) {
    for (; *s; ++s) {
        unsigned char c = (unsigned char)*s;
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (c < 0x20) { char b[8]; snprintf(b, sizeof b, "\\u%04x", c); out += b; }
                else out += (char)c;
        }
    }
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_toonmaker_studio_engine_speech_WhisperNative_init(JNIEnv* env, jobject, jstring path) {
    const char* p = env->GetStringUTFChars(path, nullptr);
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    whisper_context* ctx = whisper_init_from_file_with_params(p, cp);
    env->ReleaseStringUTFChars(path, p);
    return (jlong)ctx;
}

extern "C" JNIEXPORT void JNICALL
Java_com_toonmaker_studio_engine_speech_WhisperNative_free(JNIEnv*, jobject, jlong ptr) {
    if (ptr) whisper_free((whisper_context*)ptr);
}

/**
 * Returns JSON: [{"s":ms,"e":ms,"w":"word"}, ...]. Listener gets onProgress(int 0..100).
 */
extern "C" JNIEXPORT jstring JNICALL
Java_com_toonmaker_studio_engine_speech_WhisperNative_transcribe(
        JNIEnv* env, jobject, jlong ptr, jfloatArray pcm, jint threads, jstring lang, jobject listener) {
    auto* ctx = (whisper_context*)ptr;
    if (!ctx) return nullptr;
    jsize n = env->GetArrayLength(pcm);
    jfloat* data = env->GetFloatArrayElements(pcm, nullptr);
    const char* lng = env->GetStringUTFChars(lang, nullptr);

    whisper_full_params wp = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    wp.n_threads = std::max(1, (int)threads);
    wp.language = lng;
    wp.translate = false;
    wp.print_progress = false;
    wp.print_realtime = false;
    wp.print_special = false;
    wp.print_timestamps = false;
    wp.no_context = true;
    wp.single_segment = false;
    wp.token_timestamps = true;
    wp.max_len = 1;           // one word per segment
    wp.split_on_word = true;
    wp.suppress_blank = true;

    jclass cls = listener ? env->GetObjectClass(listener) : nullptr;
    jmethodID mid = cls ? env->GetMethodID(cls, "onProgress", "(I)V") : nullptr;
    ProgressCtx pc{env, listener, mid, nullptr};
    if (mid) {
        wp.progress_callback = [](whisper_context*, whisper_state*, int progress, void* user) {
            auto* c = (ProgressCtx*)user;
            c->env->CallVoidMethod(c->listener, c->method, (jint)progress);
        };
        wp.progress_callback_user_data = &pc;
    }

    int rc = whisper_full(ctx, wp, data, n);
    env->ReleaseFloatArrayElements(pcm, data, JNI_ABORT);
    if (rc != 0) {
        env->ReleaseStringUTFChars(lang, lng);
        LOGI("whisper_full failed: %d", rc);
        return nullptr;
    }
    std::string out = "[";
    int segs = whisper_full_n_segments(ctx);
    bool first = true;
    for (int i = 0; i < segs; ++i) {
        const char* text = whisper_full_get_segment_text(ctx, i);
        if (!text) continue;
        std::string t(text);
        // trim
        size_t a = t.find_first_not_of(" \t\n");
        if (a == std::string::npos) continue;
        t = t.substr(a, t.find_last_not_of(" \t\n") - a + 1);
        if (t.empty() || t[0] == '[' || t[0] == '(') continue; // [MUSIC], (laughs)
        long long s = whisper_full_get_segment_t0(ctx, i) * 10;
        long long e = whisper_full_get_segment_t1(ctx, i) * 10;
        if (!first) out += ",";
        first = false;
        out += "{\"s\":" + std::to_string(s) + ",\"e\":" + std::to_string(e) + ",\"w\":\"";
        json_escape(out, t.c_str());
        out += "\"}";
    }
    out += "]";
    env->ReleaseStringUTFChars(lang, lng);
    return env->NewStringUTF(out.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_toonmaker_studio_engine_speech_WhisperNative_systemInfo(JNIEnv* env, jobject) {
    return env->NewStringUTF(whisper_print_system_info());
}
