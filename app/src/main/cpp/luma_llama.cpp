//
// JNI 封装：把 llama.cpp 的 C API 暴露给 Kotlin。
//
// 设计要点：
// - 模型（llama_model）在会话之间共享，llama_context 每个会话独享。
// - 每轮生成都会用模型自带的 chat template 重新拼出完整 prompt，并清空 KV 缓存，
//   因此多轮上下文由 Kotlin 侧的历史消息决定，不受原生缓存状态影响。
// - stop() 只设置原子标志，生成线程会在下一个 token 处退出。
//

#include <jni.h>

#include <algorithm>
#include <atomic>
#include <cstring>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "llama.h"

namespace {

thread_local std::string t_last_error;

void set_error(const std::string & message) { t_last_error = message; }

struct ModelHandle {
    llama_model * model = nullptr;
    std::string chat_template;
    int n_ctx_train = 0;
};

struct Session {
    ModelHandle * owner = nullptr;
    llama_context * ctx = nullptr;
    llama_sampler * sampler = nullptr;
    std::vector<llama_chat_message> messages;
    std::vector<std::string> message_storage;
    std::mutex gen_mutex;
    std::atomic<bool> stop{false};
    int n_ctx = 4096;
};

std::string jstring_to_string(JNIEnv * env, jstring value) {
    if (value == nullptr) return {};
    const char * chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

/** 把 UTF-8 转成 jstring（走 UTF-16，兼容 4 字节字符与 emoji）。 */
jstring to_jstring(JNIEnv * env, const std::string & text) {
    std::u16string utf16;
    utf16.reserve(text.size());
    size_t i = 0;
    while (i < text.size()) {
        const unsigned char c = static_cast<unsigned char>(text[i]);
        uint32_t cp = 0;
        int extra = 0;
        if (c < 0x80) {
            cp = c;
        } else if ((c & 0xE0) == 0xC0) {
            cp = c & 0x1F;
            extra = 1;
        } else if ((c & 0xF0) == 0xE0) {
            cp = c & 0x0F;
            extra = 2;
        } else if ((c & 0xF8) == 0xF0) {
            cp = c & 0x07;
            extra = 3;
        } else {
            ++i;
            continue;
        }
        if (i + extra >= text.size() + (extra == 0 ? 1 : 0)) break;
        bool valid = true;
        for (int k = 1; k <= extra; ++k) {
            const unsigned char cc = static_cast<unsigned char>(text[i + k]);
            if ((cc & 0xC0) != 0x80) {
                valid = false;
                break;
            }
            cp = (cp << 6) | (cc & 0x3F);
        }
        if (!valid) {
            ++i;
            continue;
        }
        i += extra + 1;
        if (cp <= 0xFFFF) {
            utf16.push_back(static_cast<char16_t>(cp));
        } else {
            cp -= 0x10000;
            utf16.push_back(static_cast<char16_t>(0xD800 + (cp >> 10)));
            utf16.push_back(static_cast<char16_t>(0xDC00 + (cp & 0x3FF)));
        }
    }
    return env->NewString(reinterpret_cast<const jchar *>(utf16.data()),
                          static_cast<jsize>(utf16.size()));
}

/** 返回字符串中完整 UTF-8 字符的前缀长度（不截断多字节字符）。 */
size_t utf8_complete_prefix(const std::string & text) {
    if (text.empty()) return 0;
    size_t i = text.size();
    size_t back = 0;
    while (i > 0 && back <= 4) {
        const unsigned char c = static_cast<unsigned char>(text[i - 1]);
        if ((c & 0xC0) != 0x80) {
            size_t need = 1;
            if ((c & 0x80) == 0x00) need = 1;
            else if ((c & 0xE0) == 0xC0) need = 2;
            else if ((c & 0xF0) == 0xE0) need = 3;
            else if ((c & 0xF8) == 0xF0) need = 4;
            const size_t start = i - 1;
            return (start + need <= text.size()) ? text.size() : start;
        }
        ++back;
        --i;
    }
    return text.size();
}

std::vector<llama_token> tokenize(const llama_vocab * vocab, const std::string & text, bool add_special) {
    int32_t count = llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()),
                                   nullptr, 0, add_special, true);
    if (count < 0) count = -count;
    if (count == 0) return {};
    std::vector<llama_token> tokens(static_cast<size_t>(count) + 8);
    const int32_t written = llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()),
                                           tokens.data(), static_cast<int32_t>(tokens.size()),
                                           add_special, true);
    if (written < 0) return {};
    tokens.resize(static_cast<size_t>(written));
    return tokens;
}

std::string apply_template(const std::string & tmpl,
                           const std::vector<llama_chat_message> & messages) {
    size_t buf_size = 2048;
    for (const auto & message : messages) {
        buf_size += message.content != nullptr ? std::strlen(message.content) : 0;
        buf_size += 48;
    }
    for (int attempt = 0; attempt < 4; ++attempt) {
        std::vector<char> buffer(buf_size);
        const int32_t written = llama_chat_apply_template(
            tmpl.empty() ? nullptr : tmpl.c_str(),
            messages.data(),
            messages.size(),
            true,
            buffer.data(),
            static_cast<int32_t>(buffer.size()));
        if (written < 0) return {};
        if (static_cast<size_t>(written) <= buffer.size()) {
            return std::string(buffer.data(), static_cast<size_t>(written));
        }
        buf_size = static_cast<size_t>(written) + 64;
    }
    return {};
}

std::string fallback_prompt(const std::vector<llama_chat_message> & messages,
                            const std::string & prompt) {
    std::string out;
    for (const auto & message : messages) {
        if (message.content == nullptr) continue;
        if (std::strcmp(message.role, "system") == 0) {
            out += std::string(message.content) + "\n\n";
        } else if (std::strcmp(message.role, "user") == 0) {
            out += "### User:\n" + std::string(message.content) + "\n";
        } else {
            out += "### Assistant:\n" + std::string(message.content) + "\n";
        }
    }
    out += "### User:\n" + prompt + "\n### Assistant:\n";
    return out;
}

void append_message(Session * session, const char * role, const std::string & text) {
    session->message_storage.emplace_back(text);
    llama_chat_message message{};
    message.role = role;
    message.content = session->message_storage.back().c_str();
    session->messages.push_back(message);
}

void refresh_message_pointers(Session * session) {
    for (size_t i = 0; i < session->messages.size() && i < session->message_storage.size(); ++i) {
        session->messages[i].content = session->message_storage[i].c_str();
    }
}

bool decode_tokens(Session * session, std::vector<llama_token> & tokens) {
    const int32_t n_batch = static_cast<int32_t>(llama_n_batch(session->ctx));
    int32_t offset = 0;
    while (offset < static_cast<int32_t>(tokens.size())) {
        const int32_t count = std::min(n_batch, static_cast<int32_t>(tokens.size()) - offset);
        llama_batch batch = llama_batch_get_one(tokens.data() + offset, count);
        if (llama_decode(session->ctx, batch) != 0) {
            set_error("提示词过长或内存不足，llama.cpp 预填充失败");
            return false;
        }
        offset += count;
    }
    return true;
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_luma_local_inference_LumaLlama_loadModel(JNIEnv * env, jobject /*thiz*/,
                                                  jstring path, jint n_ctx, jint n_threads) {
    const std::string model_path = jstring_to_string(env, path);
    if (model_path.empty()) {
        set_error("模型路径为空");
        return 0;
    }
    static std::once_flag backend_once;
    std::call_once(backend_once, [] { llama_backend_init(); });

    auto * handle = new ModelHandle();
    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0;

    handle->model = llama_model_load_from_file(model_path.c_str(), model_params);
    if (handle->model == nullptr) {
        set_error("gguf 模型加载失败：文件可能不完整，或该模型架构不受 llama.cpp 支持");
        delete handle;
        return 0;
    }
    const char * tmpl = llama_model_chat_template(handle->model, nullptr);
    if (tmpl != nullptr) handle->chat_template = tmpl;
    handle->n_ctx_train = llama_model_n_ctx_train(handle->model);

    // 试建一次上下文，尽早暴露内存不足问题。
    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = static_cast<uint32_t>(n_ctx > 0 ? n_ctx : 4096);
    ctx_params.n_batch = static_cast<uint32_t>(std::min<int32_t>(static_cast<int32_t>(ctx_params.n_ctx), 2048));
    ctx_params.n_ubatch = static_cast<uint32_t>(std::min<int32_t>(static_cast<int32_t>(ctx_params.n_batch), 512));
    ctx_params.n_threads = n_threads;
    ctx_params.n_threads_batch = n_threads;
    llama_context * probe = llama_init_from_model(handle->model, ctx_params);
    if (probe == nullptr) {
        set_error("无法创建推理上下文：内存不足，请换用更小的量化模型或降低上下文长度");
        llama_model_free(handle->model);
        delete handle;
        return 0;
    }
    llama_free(probe);
    return reinterpret_cast<jlong>(handle);
}

JNIEXPORT void JNICALL
Java_com_luma_local_inference_LumaLlama_freeModel(JNIEnv *, jobject /*thiz*/, jlong handle) {
    auto * model = reinterpret_cast<ModelHandle *>(handle);
    if (model == nullptr) return;
    if (model->model != nullptr) llama_model_free(model->model);
    delete model;
}

JNIEXPORT jlong JNICALL
Java_com_luma_local_inference_LumaLlama_createSession(JNIEnv * env, jobject /*thiz*/,
                                                      jlong handle, jstring system_prompt) {
    auto * owner = reinterpret_cast<ModelHandle *>(handle);
    if (owner == nullptr || owner->model == nullptr) {
        set_error("模型尚未加载");
        return 0;
    }
    auto * session = new Session();
    session->owner = owner;
    session->n_ctx = 4096;

    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = static_cast<uint32_t>(session->n_ctx);
    ctx_params.n_batch = static_cast<uint32_t>(std::min<int32_t>(session->n_ctx, 2048));
    ctx_params.n_ubatch = static_cast<uint32_t>(std::min<int32_t>(static_cast<int32_t>(ctx_params.n_batch), 512));
    int threads = static_cast<int>(std::thread::hardware_concurrency());
    threads = std::max(1, std::min(6, threads / 2));
    ctx_params.n_threads = threads;
    ctx_params.n_threads_batch = threads;

    session->ctx = llama_init_from_model(owner->model, ctx_params);
    if (session->ctx == nullptr) {
        set_error("无法创建推理上下文：内存不足");
        delete session;
        return 0;
    }
    llama_sampler_chain_params sampler_params = llama_sampler_chain_default_params();
    session->sampler = llama_sampler_chain_init(sampler_params);

    const std::string system = jstring_to_string(env, system_prompt);
    if (!system.empty()) {
        append_message(session, "system", system);
    }
    return reinterpret_cast<jlong>(session);
}

JNIEXPORT void JNICALL
Java_com_luma_local_inference_LumaLlama_freeSession(JNIEnv *, jobject /*thiz*/, jlong handle) {
    auto * session = reinterpret_cast<Session *>(handle);
    if (session == nullptr) return;
    if (session->sampler != nullptr) llama_sampler_free(session->sampler);
    if (session->ctx != nullptr) llama_free(session->ctx);
    delete session;
}

JNIEXPORT void JNICALL
Java_com_luma_local_inference_LumaLlama_addMessage(JNIEnv * env, jobject /*thiz*/,
                                                   jlong handle, jboolean from_user, jstring text) {
    auto * session = reinterpret_cast<Session *>(handle);
    if (session == nullptr) return;
    append_message(session, from_user ? "user" : "assistant", jstring_to_string(env, text));
    refresh_message_pointers(session);
}

JNIEXPORT jboolean JNICALL
Java_com_luma_local_inference_LumaLlama_generate(JNIEnv * env, jobject /*thiz*/,
                                                 jlong handle, jstring prompt, jint max_tokens,
                                                 jfloat temperature, jfloat top_p, jint top_k,
                                                 jobject sink) {
    auto * session = reinterpret_cast<Session *>(handle);
    if (session == nullptr || session->ctx == nullptr) {
        set_error("会话尚未创建");
        return JNI_FALSE;
    }
    std::lock_guard<std::mutex> lock(session->gen_mutex);
    session->stop.store(false);
    t_last_error.clear();

    const llama_model * model = llama_get_model(session->ctx);
    const llama_vocab * vocab = llama_model_get_vocab(model);
    const std::string user_prompt = jstring_to_string(env, prompt);

    if (session->sampler != nullptr) llama_sampler_free(session->sampler);
    llama_sampler_chain_params sampler_params = llama_sampler_chain_default_params();
    session->sampler = llama_sampler_chain_init(sampler_params);
    if (top_k > 0) llama_sampler_chain_add(session->sampler, llama_sampler_init_top_k(top_k));
    if (top_p < 1.0f) llama_sampler_chain_add(session->sampler, llama_sampler_init_top_p(top_p, 1));
    llama_sampler_chain_add(session->sampler, llama_sampler_init_temp(std::max(0.01f, temperature)));
    llama_sampler_chain_add(session->sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    jclass sink_class = env->GetObjectClass(sink);
    jmethodID on_token = env->GetMethodID(sink_class, "onToken", "(Ljava/lang/String;)Z");
    if (on_token == nullptr) {
        set_error("内部错误：找不到流式回调方法");
        return JNI_FALSE;
    }

    // 组装 prompt，必要时从最早的消息开始裁剪，直到能放进上下文。
    std::vector<llama_chat_message> history = session->messages;
    std::vector<llama_token> tokens;
    for (int attempt = 0; attempt < 128; ++attempt) {
        std::vector<llama_chat_message> effective = history;
        llama_chat_message user_message{};
        user_message.role = "user";
        user_message.content = user_prompt.c_str();
        effective.push_back(user_message);

        std::string formatted = session->owner != nullptr
            ? apply_template(session->owner->chat_template, effective)
            : std::string();
        if (formatted.empty()) formatted = fallback_prompt(history, user_prompt);

        tokens = tokenize(vocab, formatted, true);
        if (tokens.size() + 8 < static_cast<size_t>(session->n_ctx)) break;

        size_t drop_index = history.size();
        for (size_t i = 0; i < history.size(); ++i) {
            if (history[i].role != nullptr && std::strcmp(history[i].role, "system") != 0) {
                drop_index = i;
                break;
            }
        }
        if (drop_index >= history.size()) {
            // 只剩 system，直接截断 token 序列保留尾部。
            const size_t keep = static_cast<size_t>(session->n_ctx) / 2;
            if (tokens.size() > keep) {
                tokens.erase(tokens.begin(), tokens.end() - static_cast<long>(keep));
            }
            break;
        }
        history.erase(history.begin() + static_cast<long>(drop_index));
    }

    if (tokens.empty()) {
        set_error("无法对输入分词，请检查模型的分词器是否完整");
        return JNI_FALSE;
    }

    llama_memory_clear(llama_get_memory(session->ctx), true);
    if (!decode_tokens(session, tokens)) return JNI_FALSE;

    std::string pending;
    bool stopped_by_sink = false;
    for (int generated = 0; generated < max_tokens; ++generated) {
        if (session->stop.load()) {
            set_error("generation stopped");
            return JNI_FALSE;
        }
        const llama_token id = llama_sampler_sample(session->sampler, session->ctx, -1);
        if (llama_vocab_is_eog(vocab, id)) break;

        char piece[256];
        int32_t n = llama_token_to_piece(vocab, id, piece, sizeof(piece), 0, true);
        std::string token_text;
        if (n >= 0) {
            token_text.assign(piece, static_cast<size_t>(n));
        } else if (-n < 65536) {
            // 返回负值表示缓冲区不够，需要 -n 字节。
            std::vector<char> bigger(static_cast<size_t>(-n));
            const int32_t retry = llama_token_to_piece(vocab, id, bigger.data(),
                                                       static_cast<int32_t>(bigger.size()), 0, true);
            if (retry > 0) token_text.assign(bigger.data(), static_cast<size_t>(retry));
        }
        pending += token_text;

        const size_t complete = utf8_complete_prefix(pending);
        if (complete > 0) {
            const std::string chunk = pending.substr(0, complete);
            pending.erase(0, complete);
            jstring text = to_jstring(env, chunk);
            const jboolean keep = env->CallBooleanMethod(sink, on_token, text);
            env->DeleteLocalRef(text);
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                stopped_by_sink = true;
            }
            if (!keep) stopped_by_sink = true;
            if (stopped_by_sink) {
                set_error("generation stopped");
                return JNI_FALSE;
            }
        }

        llama_batch batch = llama_batch_get_one(const_cast<llama_token *>(&id), 1);
        if (llama_decode(session->ctx, batch) != 0) {
            set_error("llama.cpp 解码失败，可能是上下文已满");
            return JNI_FALSE;
        }
    }

    if (!pending.empty()) {
        jstring text = to_jstring(env, pending);
        env->CallBooleanMethod(sink, on_token, text);
        env->DeleteLocalRef(text);
        if (env->ExceptionCheck()) env->ExceptionClear();
    }
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_luma_local_inference_LumaLlama_stop(JNIEnv *, jobject /*thiz*/, jlong handle) {
    auto * session = reinterpret_cast<Session *>(handle);
    if (session != nullptr) session->stop.store(true);
}

JNIEXPORT jstring JNICALL
Java_com_luma_local_inference_LumaLlama_lastError(JNIEnv * env, jobject /*thiz*/) {
    return env->NewStringUTF(t_last_error.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_luma_local_inference_LumaLlama_modelInfo(JNIEnv * env, jobject /*thiz*/, jlong handle) {
    auto * model = reinterpret_cast<ModelHandle *>(handle);
    if (model == nullptr) return env->NewStringUTF("");
    const std::string info = "n_ctx_train=" + std::to_string(model->n_ctx_train);
    return env->NewStringUTF(info.c_str());
}

} // extern "C"
