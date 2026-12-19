// JNI bridge to llama.cpp for the on-device AI director (greedy, grammar-constrained generation).
#include <jni.h>
#include <android/log.h>
#include <string>
#include <vector>
#include <algorithm>
#include <thread>

#include "llama.h"
#include "ggml-backend.h"

#define TAG "ToonMakerLLM"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

struct Engine {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    llama_adapter_lora *lora = nullptr;
};

void log_cb(ggml_log_level level, const char *text, void *) {
    if (level >= GGML_LOG_LEVEL_WARN) __android_log_print(level == GGML_LOG_LEVEL_ERROR ? ANDROID_LOG_ERROR : ANDROID_LOG_WARN, TAG, "%s", text);
}

std::string piece(const llama_vocab *vocab, llama_token t) {
    char buf[256];
    int n = llama_token_to_piece(vocab, t, buf, sizeof(buf), 0, true);
    if (n < 0) {
        std::string s(-n, '\0');
        llama_token_to_piece(vocab, t, s.data(), (int) s.size(), 0, true);
        return s;
    }
    return std::string(buf, n);
}

std::string jstr(JNIEnv *env, jstring s) {
    if (!s) return {};
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string out(c);
    env->ReleaseStringUTFChars(s, c);
    return out;
}

// Java's modified UTF-8 can't take raw 4-byte sequences (emoji): build the String from UTF-8 bytes.
jstring to_jstring(JNIEnv *env, const std::string &s) {
    jbyteArray bytes = env->NewByteArray((jsize) s.size());
    env->SetByteArrayRegion(bytes, 0, (jsize) s.size(), (const jbyte *) s.data());
    jclass strCls = env->FindClass("java/lang/String");
    jmethodID ctor = env->GetMethodID(strCls, "<init>", "([BLjava/lang/String;)V");
    jstring enc = env->NewStringUTF("UTF-8");
    auto out = (jstring) env->NewObject(strCls, ctor, bytes, enc);
    env->DeleteLocalRef(bytes);
    env->DeleteLocalRef(enc);
    env->DeleteLocalRef(strCls);
    return out;
}

// Bytes of an incomplete UTF-8 sequence at the end of s (so we never cut a character in half).
size_t incomplete_utf8_tail(const std::string &s) {
    for (size_t i = 1; i <= std::min<size_t>(4, s.size()); i++) {
        unsigned char c = s[s.size() - i];
        if ((c & 0xC0) == 0x80) continue;          // continuation byte
        size_t need = (c & 0xE0) == 0xC0 ? 2 : (c & 0xF0) == 0xE0 ? 3 : (c & 0xF8) == 0xF0 ? 4 : 1;
        return need > i ? i : 0;
    }
    return 0;
}

}  // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_com_toonmaker_llm_LlamaNative_init(JNIEnv *env, jobject, jstring nativeLibDir) {
    static bool done = false;
    if (done) return;
    llama_log_set(log_cb, nullptr);
    std::string dir = jstr(env, nativeLibDir);
    ggml_backend_load_all_from_path(dir.c_str());
    llama_backend_init();
    done = true;
    LOGI("backends loaded from %s: %zu", dir.c_str(), ggml_backend_reg_count());
}

JNIEXPORT jlong JNICALL
Java_com_toonmaker_llm_LlamaNative_load(JNIEnv *env, jobject, jstring modelPath, jstring loraPath, jint nCtx, jint nThreads) {
    std::string mp = jstr(env, modelPath);
    llama_model_params mparams = llama_model_default_params();
    llama_model *model = llama_model_load_from_file(mp.c_str(), mparams);
    if (!model) { LOGE("model load failed: %s", mp.c_str()); return 0; }

    auto *e = new Engine();
    e->model = model;
    if (loraPath) {
        std::string lp = jstr(env, loraPath);
        e->lora = llama_adapter_lora_init(model, lp.c_str());
        if (!e->lora) {
            LOGE("lora load failed: %s", lp.c_str());
            llama_model_free(model);
            delete e;
            return 0;
        }
    }
    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = nCtx;
    cparams.n_batch = 512;
    cparams.n_ubatch = 512;
    int threads = nThreads > 0 ? nThreads : std::max(1, std::min(4, (int) std::thread::hardware_concurrency() - 2));
    cparams.n_threads = threads;
    cparams.n_threads_batch = threads;
    e->ctx = llama_init_from_model(model, cparams);
    if (!e->ctx) {
        LOGE("context init failed");
        llama_model_free(model);
        delete e;
        return 0;
    }
    if (e->lora) {
        float scale = 1.0f;
        llama_set_adapters_lora(e->ctx, &e->lora, 1, &scale);
    }
    LOGI("model loaded, ctx %d, threads %d, lora %s", nCtx, threads, e->lora ? "yes" : "no");
    return reinterpret_cast<jlong>(e);
}

JNIEXPORT jstring JNICALL
Java_com_toonmaker_llm_LlamaNative_generate(JNIEnv *env, jobject, jlong handle, jstring jprompt, jstring jgrammar,
                                            jint nPredict, jstring jstop, jobject listener) {
    auto *e = reinterpret_cast<Engine *>(handle);
    if (!e) return nullptr;
    const llama_vocab *vocab = llama_model_get_vocab(e->model);
    std::string prompt = jstr(env, jprompt);
    std::string stop = jstr(env, jstop);

    // Tokenize (parse special tokens such as <|im_start|>; Qwen adds no BOS).
    int n = -llama_tokenize(vocab, prompt.c_str(), (int) prompt.size(), nullptr, 0, false, true);
    std::vector<llama_token> toks(n);
    if (llama_tokenize(vocab, prompt.c_str(), (int) prompt.size(), toks.data(), n, false, true) < 0) {
        LOGE("tokenize failed");
        return nullptr;
    }
    int nCtx = (int) llama_n_ctx(e->ctx);
    if ((int) toks.size() + nPredict > nCtx) {
        LOGE("prompt too long: %zu tokens + %d > ctx %d", toks.size(), nPredict, nCtx);
        return nullptr;
    }

    // Fresh state per request (Qwen3.5 has recurrent layers, so partial prefix reuse is not possible).
    llama_memory_clear(llama_get_memory(e->ctx), true);

    llama_sampler *smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (jgrammar) {
        std::string grammar = jstr(env, jgrammar);
        llama_sampler *g = llama_sampler_init_grammar(vocab, grammar.c_str(), "root");
        if (!g) {
            LOGE("grammar parse failed");
            llama_sampler_free(smpl);
            return nullptr;
        }
        llama_sampler_chain_add(smpl, g);
    }
    llama_sampler_chain_add(smpl, llama_sampler_init_greedy());

    jmethodID onToken = nullptr;
    if (listener) {
        jclass cls = env->GetObjectClass(listener);
        onToken = env->GetMethodID(cls, "onToken", "(I)Z");
        env->DeleteLocalRef(cls);
    }

    // Prefill in chunks of n_batch.
    const int nBatch = 512;
    for (size_t i = 0; i < toks.size(); i += nBatch) {
        int cnt = (int) std::min<size_t>(nBatch, toks.size() - i);
        llama_batch b = llama_batch_get_one(toks.data() + i, cnt);
        if (llama_decode(e->ctx, b) != 0) {
            LOGE("prefill decode failed");
            llama_sampler_free(smpl);
            return nullptr;
        }
    }

    std::string out;
    bool ok = true;
    for (int i = 0; i < nPredict; i++) {
        llama_token t = llama_sampler_sample(smpl, e->ctx, -1);
        if (llama_vocab_is_eog(vocab, t)) break;
        out += piece(vocab, t);
        if (!stop.empty()) {
            size_t p = out.find(stop);
            if (p != std::string::npos) { out.resize(p); break; }
        }
        if (onToken) {
            jboolean cont = env->CallBooleanMethod(listener, onToken, (jint) (i + 1));
            if (env->ExceptionCheck()) { env->ExceptionClear(); ok = false; break; }
            if (!cont) { ok = false; break; }
        }
        llama_batch b = llama_batch_get_one(&t, 1);
        if (llama_decode(e->ctx, b) != 0) { LOGE("decode failed"); ok = false; break; }
    }
    llama_sampler_free(smpl);
    if (!ok) return nullptr;
    out.resize(out.size() - incomplete_utf8_tail(out));
    return to_jstring(env, out);
}

JNIEXPORT void JNICALL
Java_com_toonmaker_llm_LlamaNative_free(JNIEnv *, jobject, jlong handle) {
    auto *e = reinterpret_cast<Engine *>(handle);
    if (!e) return;
    if (e->ctx) llama_free(e->ctx);
    if (e->lora) llama_adapter_lora_free(e->lora);
    if (e->model) llama_model_free(e->model);
    delete e;
}

JNIEXPORT jstring JNICALL
Java_com_toonmaker_llm_LlamaNative_systemInfo(JNIEnv *env, jobject) {
    return env->NewStringUTF(llama_print_system_info());
}

}  // extern "C"
