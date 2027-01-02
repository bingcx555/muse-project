// JNI bridge between the Java UI and llama.cpp.
// One model + one context at a time; generation is synchronous on the
// calling (background) thread and streams token pieces back via callback.
#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#include "llama.h"
#include "ggml-backend.h"

#define LOG_TAG "localai"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
std::mutex g_mutex;
llama_model*   g_model = nullptr;
llama_context* g_ctx   = nullptr;
std::string    g_model_path;
std::atomic<bool> g_stop{false};
bool g_backend_ready = false;
// Tokens whose KV entries currently live in the context, in position order.
// Reused across calls: a follow-up prompt only prefills the part after the
// longest common prefix with this sequence.
std::vector<llama_token> g_cached_tokens;

void free_locked() {
    g_cached_tokens.clear();
    if (g_ctx)   { llama_free(g_ctx); g_ctx = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
    g_model_path.clear();
}

std::string jstring_to_std(JNIEnv* env, jstring s) {
    if (!s) return {};
    const char* c = env->GetStringUTFChars(s, nullptr);
    std::string out = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}
}  // namespace

extern "C" {

// nativeInit(String nativeLibDir) — load CPU backend variants once.
JNIEXPORT void JNICALL
Java_com_bingcx_localai_LlamaEngine_nativeInit(JNIEnv* env, jclass, jstring lib_dir) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_backend_ready) return;
    std::string dir = jstring_to_std(env, lib_dir);
    if (!dir.empty()) ggml_backend_load_all_from_path(dir.c_str());
    llama_backend_init();
    g_backend_ready = true;
    LOGI("backend ready, lib dir=%s", dir.c_str());
}

// nativeLoad(String path, int nCtx, int nThreads) -> error string, null on success
JNIEXPORT jstring JNICALL
Java_com_bingcx_localai_LlamaEngine_nativeLoad(JNIEnv* env, jclass, jstring jpath,
                                               jint n_ctx, jint n_threads) {
    std::lock_guard<std::mutex> lock(g_mutex);
    free_locked();
    std::string path = jstring_to_std(env, jpath);

    llama_model_params mparams = llama_model_default_params();
    mparams.load_mode = LLAMA_LOAD_MODE_MMAP;
    g_model = llama_model_load_from_file(path.c_str(), mparams);
    if (!g_model) return env->NewStringUTF("模型加载失败：文件损坏、不是 GGUF，或内存不足");

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = (uint32_t) (n_ctx > 0 ? n_ctx : 2048);
    cparams.n_batch = 512;
    cparams.n_ubatch = 512;
    cparams.n_threads = n_threads > 0 ? n_threads : 4;
    cparams.n_threads_batch = cparams.n_threads;
    cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;
    g_ctx = llama_init_from_model(g_model, cparams);
    if (!g_ctx) {
        free_locked();
        return env->NewStringUTF("上下文创建失败：多半是内存不足，试试更小的模型或上下文");
    }
    g_model_path = path;
    LOGI("loaded %s ctx=%u threads=%d", path.c_str(), cparams.n_ctx, cparams.n_threads);
    return nullptr;
}

JNIEXPORT void JNICALL
Java_com_bingcx_localai_LlamaEngine_nativeUnload(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> lock(g_mutex);
    g_stop = true;
    free_locked();
}

JNIEXPORT void JNICALL
Java_com_bingcx_localai_LlamaEngine_nativeStop(JNIEnv*, jclass) {
    g_stop = true;
}

JNIEXPORT jboolean JNICALL
Java_com_bingcx_localai_LlamaEngine_nativeIsLoaded(JNIEnv*, jclass) {
    return g_model && g_ctx ? JNI_TRUE : JNI_FALSE;
}

// nativeInfo() -> "layers=.. embd=.. ctxTrain=.. template=yes/no"
JNIEXPORT jstring JNICALL
Java_com_bingcx_localai_LlamaEngine_nativeInfo(JNIEnv* env, jclass) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model) return env->NewStringUTF("");
    char buf[256];
    snprintf(buf, sizeof(buf), "层数 %d · 向量维度 %d · 训练上下文 %d · 聊天模板 %s",
             llama_model_n_layer(g_model), llama_model_n_embd(g_model),
             llama_model_n_ctx_train(g_model),
             llama_model_chat_template(g_model, nullptr) ? "有" : "无");
    return env->NewStringUTF(buf);
}

// nativeApplyTemplate(String[] roles, String[] contents) -> formatted prompt or null
JNIEXPORT jstring JNICALL
Java_com_bingcx_localai_LlamaEngine_nativeApplyTemplate(JNIEnv* env, jclass,
                                                        jobjectArray jroles,
                                                        jobjectArray jcontents) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model) return nullptr;
    const char* tmpl = llama_model_chat_template(g_model, nullptr);
    if (!tmpl) return nullptr;
    jsize n = env->GetArrayLength(jroles);
    std::vector<std::string> roles(n), contents(n);
    std::vector<llama_chat_message> msgs(n);
    for (jsize i = 0; i < n; i++) {
        roles[i] = jstring_to_std(env, (jstring) env->GetObjectArrayElement(jroles, i));
        contents[i] = jstring_to_std(env, (jstring) env->GetObjectArrayElement(jcontents, i));
        msgs[i] = {roles[i].c_str(), contents[i].c_str()};
    }
    int32_t need = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), true, nullptr, 0);
    if (need <= 0) return nullptr;
    std::vector<char> buf(need + 1);
    int32_t got = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), true,
                                            buf.data(), (int32_t) buf.size());
    if (got <= 0) return nullptr;
    return env->NewStringUTF(std::string(buf.data(), got).c_str());
}

// nativeGenerate(String prompt, int maxTokens, float temp, float topP, TokenCallback cb)
//   -> number of generated tokens, or negative error code.
// Callback: void onToken(byte[] utf8Piece) — raw bytes, Java side decodes
// incrementally so multi-byte characters split across tokens stay intact.
JNIEXPORT jint JNICALL
Java_com_bingcx_localai_LlamaEngine_nativeGenerate(JNIEnv* env, jclass, jstring jprompt,
                                                   jint max_tokens, jfloat temp, jfloat top_p,
                                                   jobject callback) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model || !g_ctx) return -1;
    g_stop = false;

    jclass cb_class = env->GetObjectClass(callback);
    jmethodID on_token = env->GetMethodID(cb_class, "onToken", "([B)V");
    if (!on_token) return -2;

    const llama_vocab* vocab = llama_model_get_vocab(g_model);
    std::string prompt = jstring_to_std(env, jprompt);
    const int n_ctx = (int) llama_n_ctx(g_ctx);

    std::vector<llama_token> tokens(prompt.size() + 16);
    int n_prompt = llama_tokenize(vocab, prompt.c_str(), (int32_t) prompt.size(),
                                  tokens.data(), (int32_t) tokens.size(),
                                  /*add_special=*/true, /*parse_special=*/true);
    if (n_prompt < 0) {  // buffer too small, retry with exact size
        tokens.resize(-n_prompt);
        n_prompt = llama_tokenize(vocab, prompt.c_str(), (int32_t) prompt.size(),
                                  tokens.data(), (int32_t) tokens.size(), true, true);
    }
    if (n_prompt <= 0) return -3;
    if (n_prompt >= n_ctx - 8) return -4;  // prompt alone fills the context
    tokens.resize(n_prompt);

    // KV cache reuse: the Java side sends the full history each turn, so the
    // new prompt almost always extends what is already decoded. Keep the
    // longest common prefix, drop KV entries after it, prefill only the rest.
    int prefix = 0;
    int limit = std::min(n_prompt, (int) g_cached_tokens.size());
    while (prefix < limit && g_cached_tokens[prefix] == tokens[prefix]) prefix++;
    if (prefix == n_prompt) prefix = n_prompt - 1;  // need fresh logits
    llama_memory_t mem = llama_get_memory(g_ctx);
    if (prefix < (int) g_cached_tokens.size()) {
        if (!llama_memory_seq_rm(mem, 0, prefix, -1)) {
            // Partial removal unsupported: fall back to a full prefill.
            llama_memory_clear(mem, true);
            prefix = 0;
        }
        g_cached_tokens.resize(prefix);
    }
    LOGI("prompt %d tokens, reusing %d cached", n_prompt, prefix);

    // Prefill the non-cached tail in chunks of n_batch.
    const int n_batch = (int) llama_n_batch(g_ctx);
    for (int i = prefix; i < n_prompt; i += n_batch) {
        if (g_stop) return 0;
        int chunk = std::min(n_batch, n_prompt - i);
        llama_batch batch = llama_batch_get_one(tokens.data() + i, chunk);
        if (llama_decode(g_ctx, batch) != 0) return -5;
        g_cached_tokens.insert(g_cached_tokens.end(),
                               tokens.begin() + i, tokens.begin() + i + chunk);
    }

    llama_sampler* smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(top_p > 0 ? top_p : 0.9f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(temp > 0 ? temp : 0.7f));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    int generated = 0;
    int pos = n_prompt;
    char piece[256];
    while (generated < max_tokens && pos < n_ctx && !g_stop) {
        llama_token id = llama_sampler_sample(smpl, g_ctx, -1);
        llama_sampler_accept(smpl, id);
        if (llama_vocab_is_eog(vocab, id)) break;
        int n = llama_token_to_piece(vocab, id, piece, sizeof(piece), 0, false);
        if (n > 0) {
            jbyteArray arr = env->NewByteArray(n);
            env->SetByteArrayRegion(arr, 0, n, reinterpret_cast<const jbyte*>(piece));
            env->CallVoidMethod(callback, on_token, arr);
            env->DeleteLocalRef(arr);
            if (env->ExceptionCheck()) { env->ExceptionClear(); break; }
        }
        generated++;
        llama_batch batch = llama_batch_get_one(&id, 1);
        if (llama_decode(g_ctx, batch) != 0) break;
        g_cached_tokens.push_back(id);
        pos++;
    }
    llama_sampler_free(smpl);
    return generated;
}

}  // extern "C"
