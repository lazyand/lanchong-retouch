// 懒虫调色引擎 JNI：MNN 视觉侧四件套 + llama.cpp LLM 生成/latent 捕获。
// 复刻云端已验证 harness（engine-spike/llama_hidden_test.cpp + e2e_prepare.py）：
//   FastViTHD[1,3,1024,1024]->[1,256,3072] -> projector->[1,256,896]
//   -> 256 image embedding 注入 llama.cpp -> 贪心生成
//   -> 捕获 retouch 特殊 token(151646/151647/151648) 前一位置 hidden 拼 [2688]
//   -> retouch_head->[2688] -> decoder 渲染 LUT（输入[-1,1]，输出[0,1]）
// MNN 喂张量必须用 Caffe(NCHW) 布局，Tensorflow 布局会静默算错（REPORT §5）。
#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <map>
#include <memory>
#include <string>
#include <utility>
#include <vector>

#include "MNN/Interpreter.hpp"
#include "MNN/Tensor.hpp"
#include "ggml-cpu.h"
#include "llama.h"
#include "mtmd.h"
#include "mtmd-helper.h"

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "lanchong-engine", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "lanchong-engine", __VA_ARGS__)

namespace {

std::string g_last_error;

void setError(const std::string& msg) {
    g_last_error = msg;
    LOGE("%s", msg.c_str());
}

std::string jstr(JNIEnv* env, jstring s) {
    if (!s) return {};
    const char* c = env->GetStringUTFChars(s, nullptr);
    std::string out = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}

jfloatArray toJFloatArray(JNIEnv* env, const std::vector<float>& v) {
    jfloatArray arr = env->NewFloatArray(static_cast<jsize>(v.size()));
    if (arr) env->SetFloatArrayRegion(arr, 0, static_cast<jsize>(v.size()), v.data());
    return arr;
}

// ---------------- MNN 通用运行器 ----------------
// inputs: (名字, shape, 数据指针)；名字找不到时按 shape 秩/顺序回退到
// getSessionInputAll 的条目（MNNConvert 一般保留 ONNX 输入名）。
struct MnnInput {
    std::string name;
    std::vector<int> shape;
    const float* data;
};

bool mnnRun(const std::string& modelPath, const std::vector<MnnInput>& inputs,
            std::vector<float>& output, std::vector<int>& outShape, int numThread = 4) {
    using namespace MNN;
    std::unique_ptr<Interpreter, void (*)(Interpreter*)> interp(
        Interpreter::createFromFile(modelPath.c_str()), &Interpreter::destroy);
    if (!interp) {
        setError("MNN 模型加载失败: " + modelPath);
        return false;
    }
    ScheduleConfig config;
    config.type = MNN_FORWARD_CPU;
    config.numThread = numThread;
    config.backupType = MNN_FORWARD_CPU;
    Session* session = interp->createSession(config);
    if (!session) {
        setError("MNN session 创建失败: " + modelPath);
        return false;
    }
    struct SessionGuard {
        Interpreter* i; Session* s;
        ~SessionGuard() { i->releaseSession(s); }
    } guard{interp.get(), session};

    const auto& allInputs = interp->getSessionInputAll(session);
    std::vector<Tensor*> tensors;
    for (const auto& in : inputs) {
        Tensor* t = interp->getSessionInput(session, in.name.c_str());
        if (!t) {  // 回退：按秩匹配（decoder: image 4D / latent 2D）
            for (const auto& kv : allInputs) {
                bool used = false;
                for (Tensor* u : tensors) used = used || (u == kv.second);
                if (!used && kv.second->shape().size() == in.shape.size()) { t = kv.second; break; }
            }
        }
        if (!t) {
            setError("MNN 输入张量找不到: " + in.name + " @ " + modelPath);
            return false;
        }
        tensors.push_back(t);
        interp->resizeTensor(t, in.shape);
    }
    interp->resizeSession(session);
    for (size_t i = 0; i < inputs.size(); i++) {
        // 必须 CAFFE 布局（NCHW），见文件头注释
        Tensor* host = Tensor::create<float>(
            inputs[i].shape, const_cast<float*>(inputs[i].data), Tensor::CAFFE);
        bool ok = host && tensors[i]->copyFromHostTensor(host);
        if (host) Tensor::destroy(host);
        if (!ok) {
            setError("MNN 输入拷贝失败: " + inputs[i].name);
            return false;
        }
    }
    ErrorCode rc = interp->runSession(session);
    if (rc != NO_ERROR) {
        setError("MNN 推理失败 rc=" + std::to_string(static_cast<int>(rc)) + ": " + modelPath);
        return false;
    }
    Tensor* out = interp->getSessionOutput(session, "output");
    if (!out) out = interp->getSessionOutput(session, nullptr);
    if (!out) {
        const auto& allOut = interp->getSessionOutputAll(session);
        if (!allOut.empty()) out = allOut.begin()->second;
    }
    if (!out) {
        setError("MNN 输出张量找不到: " + modelPath);
        return false;
    }
    outShape = out->shape();
    Tensor* hostOut = Tensor::create<float>(outShape, nullptr, Tensor::CAFFE);
    if (!hostOut || !out->copyToHostTensor(hostOut)) {
        if (hostOut) Tensor::destroy(hostOut);
        setError("MNN 输出拷贝失败: " + modelPath);
        return false;
    }
    size_t count = 1;
    for (int d : outShape) count *= static_cast<size_t>(d);
    output.assign(hostOut->host<float>(), hostOut->host<float>() + count);
    Tensor::destroy(hostOut);
    return true;
}

// ---------------- llama.cpp ----------------
std::vector<llama_token> tokenize(const llama_vocab* vocab, const std::string& text) {
    int n = llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()),
                           nullptr, 0, false, true);
    if (n >= 0) return {};
    std::vector<llama_token> ids(-n);
    llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()),
                   ids.data(), static_cast<int32_t>(ids.size()), false, true);
    return ids;
}

std::string piece(const llama_vocab* vocab, llama_token t) {
    char buf[256];
    int n = llama_token_to_piece(vocab, t, buf, sizeof(buf), 0, true);
    return n > 0 ? std::string(buf, n) : std::string();
}

struct Callback {
    JNIEnv* env;
    jobject obj;
    jmethodID onPiece;
    jmethodID isCancelled;
    jmethodID onError;
    bool valid() const { return obj && onPiece && isCancelled; }
    void piece(const std::string& s) {
        if (!valid() || s.empty()) return;
        jstring js = env->NewStringUTF(s.c_str());
        env->CallVoidMethod(obj, onPiece, js);
        env->DeleteLocalRef(js);
    }
    bool cancelled() {
        return valid() && env->CallBooleanMethod(obj, isCancelled) == JNI_TRUE;
    }
    void error(const std::string& s) {
        setError(s);
        if (obj && onError) {
            jstring js = env->NewStringUTF(s.c_str());
            env->CallVoidMethod(obj, onError, js);
            env->DeleteLocalRef(js);
        }
    }
};

// ---------------- llama context（关 ggml 自旋） ----------------
// ggml 默认 threadpool poll=50 混合自旋：图计算间隙 5 个 worker 自旋等待，
// 后台主线程被限流时自旋更久，烧 CPU/发热似空转（v2.1 修复）。
// 自建 poll=0 的 threadpool attach：间隙直接 cond 等待，不自旋。
// 三处调用 n_threads == n_threads_batch，单池即可，batch 传 nullptr 时
// llama 内部复用同一池（llama-context.cpp attach_threadpool）。
// RAII 保证释放顺序：先 llama_free(ctx)，后 ggml_threadpool_free(pool)。
// 数值路径不变（线程数/计算不变，仅等待方式）。
struct LlamaCtx {
    llama_context* ctx = nullptr;
    ggml_threadpool_t pool = nullptr;
    LlamaCtx() = default;
    LlamaCtx(const LlamaCtx&) = delete;
    LlamaCtx& operator=(const LlamaCtx&) = delete;
    LlamaCtx(LlamaCtx&& o) noexcept : ctx(o.ctx), pool(o.pool) {
        o.ctx = nullptr;
        o.pool = nullptr;
    }
    LlamaCtx& operator=(LlamaCtx&& o) noexcept {
        if (this != &o) {
            if (ctx) llama_free(ctx);
            if (pool) ggml_threadpool_free(pool);
            ctx = o.ctx;
            pool = o.pool;
            o.ctx = nullptr;
            o.pool = nullptr;
        }
        return *this;
    }
    ~LlamaCtx() {
        if (ctx) llama_free(ctx);
        if (pool) ggml_threadpool_free(pool);
    }
    llama_context* get() const { return ctx; }
    explicit operator bool() const { return ctx != nullptr; }
};

// ---------------- 大核识别与线程策略 ----------------
// 写死 6 线程在 1+3+4 结构（如天玑 9200+）上必有 2 线程落小核，
// ggml 每步同步等最慢线程，实测分析阶段 712s（小米14 8Gen3 1+5+2 约 19s）。
// 按 cpuinfo_max_freq 分档：频率 >= 最高频*0.75 视为大核（含超大核），
// 线程数 = 大核数钳制 2..6（8Gen3->6，天玑9200+->4），并绑核到大核集合。
// 频率不可读时回退 4 线程不绑核。poll 保持 0（单变量验证：先只改
// 线程数+绑核，自旋发热问题不回退；若天玑仍慢再评估小 poll 值）。
struct CpuPolicy {
    std::vector<int> bigCores;
    int threads = 4;
    bool detected = false;
    std::string detail;  // 每核频率/容量明细，供诊断日志与设置页显示
};

long readLongFile(const char* path) {
    FILE* f = fopen(path, "r");
    if (!f) return -1;
    long v = -1;
    if (fscanf(f, "%ld", &v) != 1) v = -1;
    fclose(f);
    return v;
}

// 双判据：cpuinfo_max_freq 频率分档（>=最高频*0.75）或 cpu_capacity
// 容量分档（>=最大容量*0.55），任一判大核即算大核。单靠频率时，
// 若 HyperOS 对部分核的 cpufreq 节点限读/限频，8Gen3(1+5+2) 可能
// 只识别出 4 核被锁 4 线程；cpu_capacity 是内核调度容量（大核约
// 850-1024、小核约 300），不受 cpufreq 策略影响，两者互为兜底。
// 8Gen3: 频率判 6 / 容量判 6；天玑9200+: 频率判 4 / 容量判 4。
const CpuPolicy& cpuPolicy() {
    static const CpuPolicy policy = [] {
        CpuPolicy pol;
        struct Core { int id; long khz; long cap; };
        std::vector<Core> cores;
        for (int i = 0; i < 64; i++) {
            char path[128];
            snprintf(path, sizeof(path),
                     "/sys/devices/system/cpu/cpu%d/cpufreq/cpuinfo_max_freq", i);
            long khz = readLongFile(path);
            snprintf(path, sizeof(path),
                     "/sys/devices/system/cpu/cpu%d/cpu_capacity", i);
            long cap = readLongFile(path);
            if (khz > 0 || cap > 0) cores.push_back({i, khz, cap});
        }
        if (cores.size() < 2) {
            pol.detail = "cpu节点不可读";
            LOGE("大核识别失败（cpu 节点不可读），回退 %d 线程不绑核", pol.threads);
            return pol;
        }
        long maxKhz = 0, maxCap = 0;
        for (auto& c : cores) {
            maxKhz = std::max(maxKhz, c.khz);
            maxCap = std::max(maxCap, c.cap);
        }
        std::sort(cores.begin(), cores.end(), [](const Core& a, const Core& b) {
            long sa = a.cap > 0 ? a.cap : a.khz / 10000;
            long sb = b.cap > 0 ? b.cap : b.khz / 10000;
            return sa > sb;
        });
        for (auto& c : cores) {
            bool bigByFreq = maxKhz > 0 && c.khz >= maxKhz * 3 / 4;
            bool bigByCap = maxCap > 0 && c.cap * 100 >= maxCap * 55;
            if ((bigByFreq || bigByCap) && (int)pol.bigCores.size() < 6)
                pol.bigCores.push_back(c.id);
            pol.detail += "cpu" + std::to_string(c.id) + ":" +
                          (c.khz > 0 ? std::to_string(c.khz / 1000) + "MHz" : std::string("?MHz")) +
                          "/cap" + (c.cap > 0 ? std::to_string(c.cap) : std::string("?")) + " ";
        }
        pol.detected = !pol.bigCores.empty();
        pol.threads = std::clamp((int)pol.bigCores.size(), 2, 6);
        std::string cs;
        for (int c : pol.bigCores) cs += std::to_string(c) + ",";
        LOGI("大核识别: %s 大核[%s] 线程数%d", pol.detail.c_str(), cs.c_str(), pol.threads);
        return pol;
    }();
    return policy;
}

int llamaThreads() { return cpuPolicy().threads; }

std::string cpuPolicyInfo() {
    const auto& pol = cpuPolicy();
    std::string cores;
    for (int c : pol.bigCores) cores += std::to_string(c) + ",";
    return "threads=" + std::to_string(pol.threads) +
           " bigCores=[" + cores + "] detected=" + (pol.detected ? "1" : "0") +
           " affinity=" + (pol.detected ? "bigset-free" : "default") +
           " cores: " + pol.detail;
}

LlamaCtx makeLlamaCtx(llama_model* model, llama_context_params cparams) {
    LlamaCtx out;
    out.ctx = llama_init_from_model(model, cparams);
    if (!out.ctx) return out;
    auto tpp = ggml_threadpool_params_default(cparams.n_threads);
    tpp.poll = 0;  // 不自旋，间隙 cond 等待
    const auto& pol = cpuPolicy();
    if (pol.detected) {
        for (int c : pol.bigCores) {
            if (c >= 0 && c < GGML_MAX_N_THREADS) tpp.cpumask[c] = true;
        }
        // strict_cpu=false：每线程的亲和掩码 = 整个大核集合，集合内由
        // 内核自由调度。strict=true 时 ggml 把每线程钉死单个核（见
        // ggml_thread_cpumask_next），主调用线程也被钉死且池释放后不恢复：
        // 超大核线程与大核线程等分工作量却同步等最慢者、无法迁移避开
        // 发热降频核/系统占用核，实测小米14(threads=6)反而变慢。集合掩码
        // 仍保证不落小核（天玑 712s 的根因不复发），同时保留迁移自由。
        tpp.strict_cpu = false;
    }
    out.pool = ggml_threadpool_new(&tpp);
    if (out.pool) {
        llama_attach_threadpool(out.ctx, out.pool, nullptr);
        LOGI("threadpool 就绪: %s affinity=%s", cpuPolicyInfo().c_str(),
             pol.detected ? "bigset-free" : "default");
    } else {
        // 建池失败不挡推理：回退 ggml 自动池（默认 poll），仅记日志
        LOGE("ggml threadpool 创建失败，回退默认池");
    }
    return out;
}

}  // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_lanchong_app_engine_NativeEngine_nativeInfo(JNIEnv* env, jobject) {
    std::string info = "MNN 3.6.2 (CPU) + llama.cpp (GGUF Q8_0), arm64-v8a, " + cpuPolicyInfo();
    return env->NewStringUTF(info.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_lanchong_app_engine_NativeEngine_lastError(JNIEnv* env, jobject) {
    return env->NewStringUTF(g_last_error.c_str());
}

// input: [3*1024*1024] NCHW, 值域[0,1]（黑边 pad 正方形后 resize，无 mean/std 归一化）
// 返回 [256*896] image embedding
JNIEXPORT jfloatArray JNICALL
Java_com_lanchong_app_engine_NativeEngine_visionProjector(
        JNIEnv* env, jobject, jstring visionPath, jstring projectorPath, jfloatArray input) {
    const jsize inLen = env->GetArrayLength(input);
    if (inLen != 3 * 1024 * 1024) {
        setError("vision 输入长度不对: " + std::to_string(inLen));
        return nullptr;
    }
    std::vector<float> in(inLen);
    env->GetFloatArrayRegion(input, 0, inLen, in.data());

    std::vector<float> feats;
    std::vector<int> shape;
    if (!mnnRun(jstr(env, visionPath), {{"input", {1, 3, 1024, 1024}, in.data()}}, feats, shape))
        return nullptr;
    in.clear(); in.shrink_to_fit();
    LOGI("vision out elements=%zu", feats.size());
    if (feats.size() != 256u * 3072u) {
        setError("vision 输出大小不对: " + std::to_string(feats.size()));
        return nullptr;
    }
    std::vector<float> embd;
    if (!mnnRun(jstr(env, projectorPath), {{"input", {1, 256, 3072}, feats.data()}}, embd, shape))
        return nullptr;
    LOGI("projector out elements=%zu", embd.size());
    if (embd.size() != 256u * 896u) {
        setError("projector 输出大小不对: " + std::to_string(embd.size()));
        return nullptr;
    }
    return toJFloatArray(env, embd);
}

// latent [2688] -> head -> [2688]
JNIEXPORT jfloatArray JNICALL
Java_com_lanchong_app_engine_NativeEngine_retouchHead(
        JNIEnv* env, jobject, jstring headPath, jfloatArray latent) {
    const jsize len = env->GetArrayLength(latent);
    if (len != 2688) {
        setError("head 输入长度不对: " + std::to_string(len));
        return nullptr;
    }
    std::vector<float> in(len);
    env->GetFloatArrayRegion(latent, 0, len, in.data());
    std::vector<float> out;
    std::vector<int> shape;
    if (!mnnRun(jstr(env, headPath), {{"input", {1, 2688}, in.data()}}, out, shape))
        return nullptr;
    if (out.size() != 2688u) {
        setError("head 输出大小不对: " + std::to_string(out.size()));
        return nullptr;
    }
    return toJFloatArray(env, out);
}

// decoder 渲染 size^3 LUT：输入像素值域[-1,1]，输出[0,1]
// 返回 [size^3*3]，索引 ((r*size)+g)*size+b，RGB 交织
JNIEXPORT jfloatArray JNICALL
Java_com_lanchong_app_engine_NativeEngine_decoderLut(
        JNIEnv* env, jobject, jstring decoderPath, jfloatArray latent, jint size) {
    const jsize len = env->GetArrayLength(latent);
    if (len != 2688 || size < 2 || size > 65) {
        setError("decoder 参数不对");
        return nullptr;
    }
    std::vector<float> z(len);
    env->GetFloatArrayRegion(latent, 0, len, z.data());
    const int s = size;
    const int pixels = s * s * s;
    // 以 [1,3,s*s,s] 喂入：像素序号 p=((r*s)+g)*s+b 对应 (h=p/s, w=p%s)
    std::vector<float> img(3u * pixels);
    for (int r = 0; r < s; r++)
        for (int g = 0; g < s; g++)
            for (int b = 0; b < s; b++) {
                int p = ((r * s) + g) * s + b;
                img[0 * pixels + p] = (r / float(s - 1) - 0.5f) * 2.0f;
                img[1 * pixels + p] = (g / float(s - 1) - 0.5f) * 2.0f;
                img[2 * pixels + p] = (b / float(s - 1) - 0.5f) * 2.0f;
            }
    std::vector<float> out;
    std::vector<int> shape;
    if (!mnnRun(jstr(env, decoderPath),
                {{"image", {1, 3, s * s, s}, img.data()}, {"latent", {1, 2688}, z.data()}},
                out, shape))
        return nullptr;
    if (out.size() != static_cast<size_t>(3 * pixels)) {
        setError("decoder 输出大小不对: " + std::to_string(out.size()));
        return nullptr;
    }
    // NCHW -> RGB 交织
    std::vector<float> lut(3u * pixels);
    for (int p = 0; p < pixels; p++) {
        lut[3 * p + 0] = out[0 * pixels + p];
        lut[3 * p + 1] = out[1 * pixels + p];
        lut[3 * p + 2] = out[2 * pixels + p];
    }
    return toJFloatArray(env, lut);
}

// GGUF + [256*896] image embedding -> 贪心生成（流式回调英文 piece），
// 捕获三个 retouch token 前一位置 hidden 拼 [2688] 返回；失败/取消返回 null
JNIEXPORT jfloatArray JNICALL
Java_com_lanchong_app_engine_NativeEngine_llmGenerate(
        JNIEnv* env, jobject, jstring ggufPath, jfloatArray imageEmbd,
        jstring promptText, jobject callbackObj) {
    Callback cb{env, callbackObj, nullptr, nullptr, nullptr};
    if (callbackObj) {
        jclass cls = env->GetObjectClass(callbackObj);
        cb.onPiece = env->GetMethodID(cls, "onPiece", "(Ljava/lang/String;)V");
        cb.isCancelled = env->GetMethodID(cls, "isCancelled", "()Z");
        cb.onError = env->GetMethodID(cls, "onError", "(Ljava/lang/String;)V");
        env->DeleteLocalRef(cls);
        env->ExceptionClear();
    }
    const jsize embdLen = env->GetArrayLength(imageEmbd);
    if (embdLen != 256 * 896) {
        cb.error("image embedding 长度不对: " + std::to_string(embdLen));
        return nullptr;
    }
    std::vector<float> embd(embdLen);
    env->GetFloatArrayRegion(imageEmbd, 0, embdLen, embd.data());
    const std::string path = jstr(env, ggufPath);

    static bool backendReady = false;
    if (!backendReady) {
        llama_backend_init();
        backendReady = true;
    }
    auto mparams = llama_model_default_params();
    // mmap 默认开启；权重在外部存储目录，mmap 可用
    std::unique_ptr<llama_model, void (*)(llama_model*)> model(
        llama_model_load_from_file(path.c_str(), mparams), &llama_model_free);
    if (!model) {
        cb.error("LLM 权重加载失败: " + path);
        return nullptr;
    }
    const llama_vocab* vocab = llama_model_get_vocab(model.get());
    const int nEmbd = llama_model_n_embd(model.get());
    if (nEmbd != 896) {
        cb.error("LLM hidden 维度不对: " + std::to_string(nEmbd));
        return nullptr;
    }
    auto cparams = llama_context_default_params();
    cparams.n_ctx = 2048;  // Param 模式 prompt 长达 ~890 token
    cparams.n_batch = 512;
    cparams.n_threads = llamaThreads();
    cparams.n_threads_batch = llamaThreads();
    cparams.embeddings = true;
    cparams.pooling_type = LLAMA_POOLING_TYPE_NONE;
    auto ctx = makeLlamaCtx(model.get(), cparams);  // poll=0 关自旋
    if (!ctx) {
        cb.error("LLM context 创建失败");
        return nullptr;
    }

    // prompt 结构与云端 harness 一致（Auto 模式）；指令文本由设置页传入，
    // 结构标签（system/user/<Auto_Retouch_Task>/im_end/assistant）固定拼接保底。
    // 默认指令文本与 v1.1 硬编码逐字一致（SettingsStore.DEFAULT_PROMPT）。
    std::string instruction = jstr(env, promptText);
    if (instruction.empty()) {
        instruction =
            "Now, you are acting as a Retouch Agent. When I provide an image, "
            "please state the problems found in the image (from 3 aspects: "
            "lighting, global_color, specific color), and give the solution "
            "and retouch tokens.";
    }
    const std::string prefix =
        "<|im_start|>system\nYou are a helpful assistant.<|im_end|>\n"
        "<|im_start|>user\n";
    // 指令以任务标签开头（Style/Professional 模式由 Kotlin 拼好官方 prompt）
    // 时原样使用；否则按 Auto 模式补 <Auto_Retouch_Task> 标签。
    const bool hasTaskTag =
        instruction.rfind("<", 0) == 0 &&
        instruction.find("_Task>") != std::string::npos;
    const std::string suffix =
        (hasTaskTag ? "\n" + instruction
                    : "\n<Auto_Retouch_Task>\n" + instruction) +
        "<|im_end|>\n<|im_start|>assistant\n";

    llama_batch batch = llama_batch_init(512, 0, 1);
    struct BatchGuard {
        llama_batch& b;
        ~BatchGuard() { llama_batch_free(b); }
    } batchGuard{batch};
    llama_pos pos = 0;
    // 分块喂入（规格缺口 2）：batch 容量 512，参数模式 suffix 可超 512，
    // 旧实现单批写入越界。按 512 切块，logits 只在最后一块最后一 token。
    auto decodeTokens = [&](const std::vector<llama_token>& ids) -> bool {
        for (size_t done = 0; done < ids.size();) {
            size_t chunk = std::min<size_t>(ids.size() - done, 512);
            batch.n_tokens = 0;
            for (size_t i = 0; i < chunk; i++) {
                int idx = batch.n_tokens++;
                batch.token[idx] = ids[done + i];
                batch.pos[idx] = pos++;
                batch.n_seq_id[idx] = 1;
                batch.seq_id[idx][0] = 0;
                batch.logits[idx] = (done + i + 1 == ids.size()) ? 1 : 0;
            }
            if (llama_decode(ctx.get(), batch) != 0) return false;
            done += chunk;
        }
        return true;
    };

    if (!decodeTokens(tokenize(vocab, prefix))) {
        cb.error("LLM prompt 前缀 decode 失败");
        return nullptr;
    }
    {
        llama_batch eb = llama_batch_init(256, nEmbd, 1);
        std::memcpy(eb.embd, embd.data(), embd.size() * sizeof(float));
        for (int i = 0; i < 256; i++) {
            eb.pos[i] = pos++;
            eb.n_seq_id[i] = 1;
            eb.seq_id[i][0] = 0;
            eb.logits[i] = 0;
        }
        eb.n_tokens = 256;
        int rc = llama_decode(ctx.get(), eb);
        llama_batch_free(eb);
        if (rc != 0) {
            cb.error("LLM 图像 embedding 注入失败");
            return nullptr;
        }
    }
    embd.clear(); embd.shrink_to_fit();
    if (!decodeTokens(tokenize(vocab, suffix))) {
        cb.error("LLM prompt 后缀 decode 失败");
        return nullptr;
    }

    // 三个 retouch token 的 hidden 按 id 槽位存放（首次出现），拼 [2688]
    std::vector<float> latent(2688, 0.0f);
    bool captured[3] = {false, false, false};
    const int nVocab = llama_vocab_n_tokens(vocab);
    for (int step = 0; step < 700; step++) {
        if (cb.cancelled()) {
            setError("cancelled");
            return nullptr;
        }
        float* logits = llama_get_logits_ith(ctx.get(), -1);
        float* hidden = llama_get_embeddings_ith(ctx.get(), -1);
        if (!logits || !hidden) {
            cb.error("LLM logits/hidden 为空");
            return nullptr;
        }
        int best = 0;
        for (int i = 1; i < nVocab; i++)
            if (logits[i] > logits[best]) best = i;
        if (best >= 151646 && best <= 151648) {
            int slot = best - 151646;
            if (!captured[slot]) {
                // hidden 是预测出该 token 的那一步（特殊 token 前一位置）
                std::memcpy(latent.data() + slot * 896, hidden, 896 * sizeof(float));
                captured[slot] = true;
                double norm = 0;
                for (int i = 0; i < 896; i++) norm += double(hidden[i]) * hidden[i];
                LOGI("retouch token %d step %d hidden_norm=%.2f", best, step, std::sqrt(norm));
            }
        } else if (best != 151645) {
            cb.piece(piece(vocab, best));
        }
        if (best == 151645) break;
        if (!decodeTokens({best})) {
            cb.error("LLM 生成 decode 失败 step=" + std::to_string(step));
            return nullptr;
        }
    }
    if (!(captured[0] && captured[1] && captured[2])) {
        cb.error("模型未完整输出调色 token（light=" + std::to_string(captured[0]) +
                 " color=" + std::to_string(captured[1]) +
                 " mixer=" + std::to_string(captured[2]) + "），请换一张照片重试");
        return nullptr;
    }
    return toJFloatArray(env, latent);
}

// 纯文本生成（翻译第二遍）：完整 chat prompt 由 Kotlin 拼好传入，
// 贪心 + 轻度重复惩罚，遇 EOS/im_end 停。gguf 可为调色大脑或专用翻译模型
// （同一 llama.cpp 通道）。返回生成文本；失败/取消返回 null。
JNIEXPORT jstring JNICALL
Java_com_lanchong_app_engine_NativeEngine_llmTranslate(
        JNIEnv* env, jobject, jstring ggufPath, jstring promptText,
        jint maxTokens, jobject callbackObj) {
    Callback cb{env, callbackObj, nullptr, nullptr, nullptr};
    if (callbackObj) {
        jclass cls = env->GetObjectClass(callbackObj);
        cb.onPiece = env->GetMethodID(cls, "onPiece", "(Ljava/lang/String;)V");
        cb.isCancelled = env->GetMethodID(cls, "isCancelled", "()Z");
        cb.onError = env->GetMethodID(cls, "onError", "(Ljava/lang/String;)V");
        env->DeleteLocalRef(cls);
        env->ExceptionClear();
    }
    const std::string path = jstr(env, ggufPath);
    const std::string prompt = jstr(env, promptText);
    static bool backendReady = false;
    if (!backendReady) {
        llama_backend_init();
        backendReady = true;
    }
    auto mparams = llama_model_default_params();
    std::unique_ptr<llama_model, void (*)(llama_model*)> model(
        llama_model_load_from_file(path.c_str(), mparams), &llama_model_free);
    if (!model) {
        cb.error("翻译模型加载失败: " + path);
        return nullptr;
    }
    const llama_vocab* vocab = llama_model_get_vocab(model.get());
    auto cparams = llama_context_default_params();
    cparams.n_ctx = 2048;
    cparams.n_batch = 512;
    cparams.n_threads = llamaThreads();
    cparams.n_threads_batch = llamaThreads();
    auto ctx = makeLlamaCtx(model.get(), cparams);  // poll=0 关自旋
    if (!ctx) {
        cb.error("翻译 context 创建失败");
        return nullptr;
    }
    auto ids = tokenize(vocab, prompt);
    if (ids.empty() || ids.size() > 1400) {
        cb.error("翻译 prompt 长度异常: " + std::to_string(ids.size()));
        return nullptr;
    }
    llama_batch batch = llama_batch_init(512, 0, 1);
    struct BatchGuard {
        llama_batch& b;
        ~BatchGuard() { llama_batch_free(b); }
    } batchGuard{batch};
    llama_pos pos = 0;
    auto decodeTokens = [&](const std::vector<llama_token>& toks) -> bool {
        size_t done = 0;
        while (done < toks.size()) {
            batch.n_tokens = 0;
            size_t chunk = std::min<size_t>(toks.size() - done, 512);
            for (size_t i = 0; i < chunk; i++) {
                int idx = batch.n_tokens++;
                batch.token[idx] = toks[done + i];
                batch.pos[idx] = pos++;
                batch.n_seq_id[idx] = 1;
                batch.seq_id[idx][0] = 0;
                batch.logits[idx] = (done + i + 1 == toks.size()) ? 1 : 0;
            }
            if (llama_decode(ctx.get(), batch) != 0) return false;
            done += chunk;
        }
        return true;
    };
    if (!decodeTokens(ids)) {
        cb.error("翻译 prompt decode 失败");
        return nullptr;
    }
    const llama_token eos = llama_vocab_eos(vocab);
    const int nVocab = llama_vocab_n_tokens(vocab);
    std::string out;
    std::vector<llama_token> recent;
    const int limit = maxTokens > 0 ? maxTokens : 640;
    for (int step = 0; step < limit; step++) {
        if (cb.cancelled()) {
            setError("cancelled");
            return nullptr;
        }
        float* logits = llama_get_logits_ith(ctx.get(), -1);
        if (!logits) {
            cb.error("翻译 logits 为空");
            return nullptr;
        }
        // 轻度重复惩罚：近 64 token 出现过的降权，防小模型打转
        for (llama_token t : recent) {
            if (t >= 0 && t < nVocab)
                logits[t] = logits[t] > 0 ? logits[t] / 1.12f : logits[t] * 1.12f;
        }
        int best = 0;
        for (int i = 1; i < nVocab; i++)
            if (logits[i] > logits[best]) best = i;
        if (best == eos || best == 151645) break;  // EOS / <|im_end|>
        std::string p = piece(vocab, best);
        out += p;
        cb.piece(p);
        recent.push_back(best);
        if (recent.size() > 64) recent.erase(recent.begin());
        if (!decodeTokens({best})) {
            cb.error("翻译生成 decode 失败 step=" + std::to_string(step));
            return nullptr;
        }
    }
    return env->NewStringUTF(out.c_str());
}

// FrameLite 智能构图（v1.9）：Qwen3.5-0.8B+LoRA 合并的语言 GGUF + mmproj GGUF，
// 经 mtmd 喂图 + 固定英文 prompt，贪心生成 <=32 token，返回生成文本
// （形如 {"crop":[x1,y1,x2,y2]}，解析校验在 Kotlin 侧）。失败/取消返回 null。
// prompt 按官方协议渲染：单轮 user、图在前文在后、无 system、
// enable_thinking=false 的空 think 块预填；图像 token 预算 64-576
// （min_pixels 65536 / max_pixels 589824，每 token 32x32 像素）。
JNIEXPORT jstring JNICALL
Java_com_lanchong_app_engine_NativeEngine_frameliteCrop(
        JNIEnv* env, jobject, jstring llmPath, jstring mmprojPath,
        jbyteArray rgb, jint width, jint height, jobject callbackObj) {
    Callback cb{env, callbackObj, nullptr, nullptr, nullptr};
    if (callbackObj) {
        jclass cls = env->GetObjectClass(callbackObj);
        cb.onPiece = env->GetMethodID(cls, "onPiece", "(Ljava/lang/String;)V");
        cb.isCancelled = env->GetMethodID(cls, "isCancelled", "()Z");
        cb.onError = env->GetMethodID(cls, "onError", "(Ljava/lang/String;)V");
        env->DeleteLocalRef(cls);
        env->ExceptionClear();
    }
    const jsize rgbLen = env->GetArrayLength(rgb);
    if (width <= 0 || height <= 0 ||
        rgbLen != static_cast<jsize>(width) * height * 3) {
        cb.error("构图喂图尺寸不对: " + std::to_string(width) + "x" +
                 std::to_string(height) + " len=" + std::to_string(rgbLen));
        return nullptr;
    }
    std::vector<unsigned char> pixels(rgbLen);
    env->GetByteArrayRegion(rgb, 0, rgbLen,
                            reinterpret_cast<jbyte*>(pixels.data()));
    const std::string llm = jstr(env, llmPath);
    const std::string mmproj = jstr(env, mmprojPath);

    static bool backendReady = false;
    if (!backendReady) {
        llama_backend_init();
        backendReady = true;
    }
    auto mparams = llama_model_default_params();
    std::unique_ptr<llama_model, void (*)(llama_model*)> model(
        llama_model_load_from_file(llm.c_str(), mparams), &llama_model_free);
    if (!model) {
        cb.error("构图模型加载失败: " + llm);
        return nullptr;
    }
    const llama_vocab* vocab = llama_model_get_vocab(model.get());
    auto cparams = llama_context_default_params();
    cparams.n_ctx = 1024;  // <=576 图像 token + prompt + <=32 输出
    cparams.n_batch = 512;
    cparams.n_threads = llamaThreads();
    cparams.n_threads_batch = llamaThreads();
    auto ctx = makeLlamaCtx(model.get(), cparams);  // poll=0 关自旋
    if (!ctx) {
        cb.error("构图 context 创建失败");
        return nullptr;
    }
    mtmd_context_params vparams = mtmd_context_params_default();
    vparams.use_gpu = false;
    vparams.print_timings = false;
    vparams.n_threads = llamaThreads();
    vparams.warmup = false;
    vparams.image_min_tokens = 64;
    vparams.image_max_tokens = 576;
    mtmd::context_ptr vision(
        mtmd_init_from_file(mmproj.c_str(), model.get(), vparams));
    if (!vision) {
        cb.error("构图视觉模型（mmproj）加载失败: " + mmproj);
        return nullptr;
    }
    if (!mtmd_support_vision(vision.get())) {
        cb.error("构图 mmproj 不支持图像输入");
        return nullptr;
    }
    if (cb.cancelled()) {
        setError("cancelled");
        return nullptr;
    }

    mtmd::bitmap bmp(static_cast<uint32_t>(width),
                     static_cast<uint32_t>(height), pixels.data());
    pixels.clear(); pixels.shrink_to_fit();
    if (!bmp.ptr) {
        cb.error("构图 bitmap 创建失败");
        return nullptr;
    }
    // 官方渲染：<|im_start|>user\n<vision>固定prompt<|im_end|>\n
    // <|im_start|>assistant\n<think>\n\n</think>\n\n（media 标记由 mtmd 展开）
    const std::string prompt =
        "<|im_start|>user\n" + std::string(mtmd_default_marker()) +
        "Select one aesthetically pleasing crop for this image. "
        "Return only the requested short structured output."
        "<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n";
    mtmd_input_text text{prompt.c_str(), prompt.size(), false, true};
    const mtmd_bitmap* bitmaps[] = {bmp.ptr.get()};
    mtmd::input_chunks chunks(mtmd_input_chunks_init());
    int32_t rc = mtmd_tokenize(vision.get(), chunks.ptr.get(), &text,
                               bitmaps, 1);
    if (rc != 0) {
        cb.error("构图 prompt tokenize 失败 rc=" + std::to_string(rc));
        return nullptr;
    }
    bmp.ptr.reset();
    llama_pos nPast = 0;
    rc = mtmd_helper_eval_chunks(vision.get(), ctx.get(), chunks.ptr.get(),
                                 0, 0, 512, true, &nPast);
    if (rc != 0) {
        cb.error("构图图像注入失败 rc=" + std::to_string(rc));
        return nullptr;
    }
    chunks.ptr.reset();
    vision.reset();  // 视觉塔用完即释放，峰值不与后续调色叠加
    LOGI("framelite prompt n_past=%d", static_cast<int>(nPast));

    const int nVocab = llama_vocab_n_tokens(vocab);
    std::string out;
    llama_batch batch = llama_batch_init(1, 0, 1);
    struct BatchGuard {
        llama_batch& b;
        ~BatchGuard() { llama_batch_free(b); }
    } batchGuard{batch};
    for (int step = 0; step < 32; step++) {
        if (cb.cancelled()) {
            setError("cancelled");
            return nullptr;
        }
        float* logits = llama_get_logits_ith(ctx.get(), -1);
        if (!logits) {
            cb.error("构图 logits 为空");
            return nullptr;
        }
        int best = 0;
        for (int i = 1; i < nVocab; i++)
            if (logits[i] > logits[best]) best = i;
        if (llama_vocab_is_eog(vocab, best)) break;
        out += piece(vocab, best);
        batch.n_tokens = 1;
        batch.token[0] = best;
        batch.pos[0] = nPast++;
        batch.n_seq_id[0] = 1;
        batch.seq_id[0][0] = 0;
        batch.logits[0] = 1;
        if (llama_decode(ctx.get(), batch) != 0) {
            cb.error("构图生成 decode 失败 step=" + std::to_string(step));
            return nullptr;
        }
    }
    LOGI("framelite output: %s", out.c_str());
    if (out.empty()) {
        cb.error("构图模型无输出");
        return nullptr;
    }
    return env->NewStringUTF(out.c_str());
}

}  // extern "C"
