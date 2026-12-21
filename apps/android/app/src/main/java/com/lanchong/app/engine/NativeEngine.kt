package com.lanchong.app.engine

/**
 * 双运行时引擎 JNI 入口（liblanchong_jni.so）：
 * MNN 3.6.2 跑视觉侧四件套，llama.cpp 跑 Qwen2 GGUF 生成并捕获 latent。
 * 全部方法为阻塞调用，必须在后台线程执行；失败返回 null，原因见 [lastError]。
 */
object NativeEngine {

    /**
     * 加载失败原因（审计 P1-5）：.so 缺失/架构不符/损坏时 loadLibrary
     * 抛 UnsatisfiedLinkError（Error 不是 Exception），旧实现 init 里
     * 直接抛，首次触碰本对象即闪退且无中文出口。现在接住记录，
     * [isLoaded] 为 false 时调用方走中文错误呈现，绝不调 external
     * 方法（调了仍会抛 UnsatisfiedLinkError）。
     */
    @Volatile
    var loadError: String? = null
        private set

    val isLoaded: Boolean get() = loadError == null

    init {
        try {
            System.loadLibrary("c++_shared")
            System.loadLibrary("MNN")
            System.loadLibrary("lanchong_jni")
        } catch (t: Throwable) {
            loadError = "${t.javaClass.simpleName}: ${t.message ?: "未知原因"}"
        }
    }

    /** LLM 流式生成回调（在调用线程回调）。 */
    interface Callback {
        fun onPiece(piece: String)
        fun isCancelled(): Boolean
        fun onError(message: String)
    }

    external fun nativeInfo(): String
    external fun lastError(): String

    /** input: [3*1024*1024] NCHW 值域[0,1]；返回 [256*896] image embedding。 */
    external fun visionProjector(
        visionPath: String,
        projectorPath: String,
        input: FloatArray
    ): FloatArray?

    /** latent [2688] -> retouch head -> [2688]。 */
    external fun retouchHead(headPath: String, latent: FloatArray): FloatArray?

    /**
     * decoder 渲染 size^3 LUT（输入[-1,1] 输出[0,1]）。
     * 返回 [size^3*3]，索引 ((r*size)+g)*size+b，RGB 交织。
     */
    external fun decoderLut(decoderPath: String, latent: FloatArray, size: Int): FloatArray?

    /**
     * GGUF + [256*896] image embedding -> 贪心生成，英文 piece 流式回调，
     * 返回三个 retouch token 前一位置 hidden 拼接的 latent [2688]。
     * [prompt] 为用户可编辑的 Auto 指令文本（设置页），native 负责拼接
     * <Auto_Retouch_Task> 等结构标签；改动指令可能影响 retouch token 输出。
     */
    external fun llmGenerate(
        ggufPath: String,
        imageEmbd: FloatArray,
        prompt: String,
        callback: Callback
    ): FloatArray?

    /**
     * 纯文本生成（翻译第二遍）：[prompt] 为完整 chat 模板文本，
     * 贪心生成返回全文；gguf 可为调色大脑或专用翻译模型（同一通道）。
     * 失败/取消返回 null，原因见 [lastError]。
     */
    external fun llmTranslate(
        ggufPath: String,
        prompt: String,
        maxTokens: Int,
        callback: Callback
    ): String?

    /**
     * FrameLite 智能构图（v1.9）：语言 GGUF + mmproj GGUF 两件套，经 mtmd
     * 喂图（[rgb] 为 w*h*3 字节 RGBRGB…）+ 固定英文 prompt，贪心生成
     * ≤32 token，返回生成文本（形如 {"crop":[x1,y1,x2,y2]}，坐标解析与
     * 校验在 Kotlin 侧 FrameLiteCrop）。失败/取消返回 null，原因见 [lastError]；
     * callback.onPiece 不回调（短输出无需流式），isCancelled 逐 token 检查。
     */
    external fun frameliteCrop(
        llmPath: String,
        mmprojPath: String,
        rgb: ByteArray,
        width: Int,
        height: Int,
        callback: Callback
    ): String?
}
