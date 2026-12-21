package com.lanchong.app.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.util.zip.ZipInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 图片加载（降采样 + EXIF 方向校正）与保存副本（MediaStore，不覆盖原图）。 */
object ImageStore {

    /**
     * 加载结果（规格「导出尺寸」）：图、来源标注（RAW 显影/回退内嵌预览，
     * 非 RAW 为 null）、是否因长边超 maxDim 被缩小，全部随返回值走。
     * 不用全局单值标志——预览解码与调色流水线并发时不会串话（审查 P2-2）。
     */
    data class LoadResult(val bitmap: Bitmap, val note: String?, val capped: Boolean)

    /**
     * 解码预览图：最长边不超过 maxDim，自然比例不拉伸。失败返回 null。
     * RAW（按文件头魔数判定，见 RawDeveloper）先走 LibRaw 显影，
     * 显影失败回退下方 BitmapFactory 内嵌预览原路径并标注；
     * 非 RAW 路径与此前完全一致。
     */
    fun loadPreview(
        context: Context, uri: Uri, maxDim: Int = 1600, fullSize: Boolean = false
    ): LoadResult? {
        var note: String? = null
        if (RawDeveloper.isRaw(context, uri)) {
            // fullSize=true 为调色/导出路径：全尺寸显影，半尺寸只用于首页预览
            val developed = RawDeveloper.develop(context, uri, maxDim, fullSize)
            if (developed != null) {
                val rawNote = if (fullSize) "RAW 显影（LibRaw 全尺寸）" else "RAW 显影（LibRaw 半尺寸预览）"
                return LoadResult(developed.bitmap, rawNote, developed.capped)
            }
            note = "RAW 显影失败，基于内嵌预览图"
            // 落入下方原路径：BitmapFactory 对 RAW 自动提取内嵌 JPEG 预览
        }
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val capped = ExportSizePolicy.cappedSize(
            bounds.outWidth, bounds.outHeight, maxDim
        ).capped
        // 采样只作内存保护：fullSize（调色/导出）不做 2 的幂次减半，
        // 全尺寸解码后由下方 smoothScale 平滑缩到 maxDim 上限，避免
        // 长边 8191 全尺寸、8192 突然减半的悬崖。预览路径同理平滑缩放。
        val sample = if (fullSize) 1 else ExportSizePolicy.sampleSize(
            bounds.outWidth, bounds.outHeight, maxDim
        )
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: return null
        // EXIF 8 种方向全处理（旋转+镜像，OrientationPolicy 规格缺口 6）
        val transform = try {
            resolver.openInputStream(uri)?.use { input ->
                OrientationPolicy.transform(
                    ExifInterface(input).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
                    )
                )
            } ?: OrientationPolicy.Transform(0f, false)
        } catch (e: Exception) {
            OrientationPolicy.Transform(0f, false)
        }
        val oriented = if (transform.rotationDegrees == 0f && !transform.flipHorizontal) bitmap else {
            val matrix = Matrix().apply {
                if (transform.flipHorizontal) postScale(-1f, 1f)
                postRotate(transform.rotationDegrees)
            }
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) bitmap.recycle()
            rotated
        }
        return LoadResult(smoothScaleDown(oriented, maxDim), note, capped)
    }

    /**
     * 平滑等比缩到长边不超过 maxDim（maxDim<=0 不缩）；已不超限原样返回。
     * 尺寸计算走 ExportSizePolicy（全仓唯一取整规则：长边恰为 maxDim、
     * 短边四舍五入），本函数只负责 Bitmap 缩放与回收。
     */
    fun smoothScaleDown(bitmap: Bitmap, maxDim: Int): Bitmap {
        val target = ExportSizePolicy.cappedSize(bitmap.width, bitmap.height, maxDim)
        if (!target.capped) return bitmap
        val scaled = Bitmap.createScaledBitmap(bitmap, target.width, target.height, true)
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }

    /** 是否存在实际透明像素（逐行扫描，命中即停；无 alpha 通道直接 false）。 */
    fun hasTransparentPixels(bitmap: Bitmap): Boolean {
        if (!bitmap.hasAlpha()) return false
        val row = IntArray(bitmap.width)
        for (y in 0 until bitmap.height) {
            bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
            if (ExportSizePolicy.hasTransparentArgb(row)) return true
        }
        return false
    }

    /**
     * 保存副本到 Pictures/懒虫调色，永不覆盖原图。
     * 引擎未接入时保存的是原图字节副本（界面已明确标注占位），不假装调色。
     * 返回新文件的 Uri，失败返回 null。
     */
    fun saveCopy(context: Context, source: Uri): Uri? {
        val resolver = context.contentResolver
        val mime = resolver.getType(source) ?: "image/jpeg"
        val ext = when (mime) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/heic" -> "heic"
            "image/heif" -> "heif"
            else -> "jpg"
        }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "lanchong_$stamp.$ext")
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + "/懒虫调色"
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val target = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return null
        return try {
            val input = resolver.openInputStream(source) ?: throw IllegalStateException("无法读取原图")
            val output = resolver.openOutputStream(target) ?: throw IllegalStateException("无法写入副本")
            input.use { ins -> output.use { outs -> ins.copyTo(outs, 64 * 1024) } }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(target, values, null, null)
            }
            target
        } catch (e: Exception) {
            runCatching { resolver.delete(target, null, null) }
            null
        }
    }

    /**
     * 保存调色结果图到 Pictures/懒虫调色，永不覆盖原图。quality 来自设置。
     * asPng=true（源图含透明像素）时按 PNG 保存保留透明通道，不再无提示转 JPEG。
     */
    fun saveBitmap(
        context: Context, bitmap: Bitmap, quality: Int = 95, asPng: Boolean = false
    ): Uri? {
        val resolver = context.contentResolver
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(
                MediaStore.Images.Media.DISPLAY_NAME,
                if (asPng) "lanchong_$stamp.png" else "lanchong_$stamp.jpg"
            )
            put(
                MediaStore.Images.Media.MIME_TYPE,
                if (asPng) "image/png" else "image/jpeg"
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + "/懒虫调色"
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val target = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return null
        return try {
            val output = resolver.openOutputStream(target)
                ?: throw IllegalStateException("无法写入结果图")
            output.use { outs ->
                val format = if (asPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                if (!bitmap.compress(format, quality.coerceIn(50, 100), outs)) {
                    throw IllegalStateException("结果图编码失败")
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(target, values, null, null)
            }
            target
        } catch (e: Exception) {
            runCatching { resolver.delete(target, null, null) }
            null
        }
    }

    fun shareIntent(uri: Uri): Intent = Intent(Intent.ACTION_SEND).apply {
        type = "image/*"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /**
     * 把结果图写到缓存目录并生成分享 Intent（详情页分享用，未保存也能分享）。
     * 阻塞 IO，须在后台线程调用；失败返回 null。
     */
    fun shareBitmapIntent(
        context: Context, bitmap: Bitmap, quality: Int = 95, asPng: Boolean = false
    ): Intent? {
        return try {
            val dir = File(context.cacheDir, "share").apply { mkdirs() }
            val file = File(dir, if (asPng) "lanchong_share.png" else "lanchong_share.jpg")
            file.outputStream().use { outs ->
                val format = if (asPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                if (!bitmap.compress(format, quality.coerceIn(50, 100), outs)) {
                    return null
                }
            }
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context, "com.lanchong.app.fileprovider", file
            )
            shareIntent(uri)
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * 用户设置（SharedPreferences 持久化，真实生效）：
 * Auto 模式提示词、分析是否翻译成中文、保存 JPEG 质量、LUT 精度（预览/导出）。
 */
object SettingsStore {

    /** Auto 模式默认提示词（与云端 harness / v1.1 native 硬编码逐字一致）。 */
    const val DEFAULT_PROMPT =
        "Now, you are acting as a Retouch Agent. When I provide an image, " +
            "please state the problems found in the image (from 3 aspects: " +
            "lighting, global_color, specific color), and give the solution " +
            "and retouch tokens."

    private const val PREFS = "lanchong_settings"
    private const val KEY_PROMPT = "auto_prompt"
    private const val KEY_TRANSLATE = "translate_analysis"
    private const val KEY_QUALITY = "jpeg_quality"
    private const val KEY_SMART_CROP = "smart_crop"
    private const val KEY_LUT_PREVIEW = "lut_preview_size"
    private const val KEY_LUT_EXPORT = "lut_export_size"
    private const val KEY_THEME = "app_theme"

    /** LUT 精度可选档位（边长，实际为 size³ 个采样点）；native decoder 上限 65。 */
    val LUT_SIZES = listOf(17, 33, 65)
    const val DEFAULT_LUT_PREVIEW = 33
    const val DEFAULT_LUT_EXPORT = 65

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun prompt(context: Context): String =
        prefs(context).getString(KEY_PROMPT, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_PROMPT

    fun setPrompt(context: Context, value: String) {
        prefs(context).edit().putString(KEY_PROMPT, value.trim()).apply()
    }

    fun resetPrompt(context: Context) {
        prefs(context).edit().remove(KEY_PROMPT).apply()
    }

    fun theme(context: Context): String =
        prefs(context).getString(KEY_THEME, "light") ?: "light"

    fun setTheme(context: Context, value: String) {
        prefs(context).edit().putString(KEY_THEME, value).apply()
    }

    // ---- 主题防锁死守卫（规格见 ThemeGuard）----
    // 坏值自愈改写；单次未确认（被杀/强停）不重置，连续两次未确认
    // （崩溃循环）才回退浅色；崩溃兜底仅限启动未确认期。
    private const val KEY_LAUNCH_PENDING = "theme_launch_pending" // 旧版布尔标记，迁移用
    private const val KEY_LAUNCH_UNCONFIRMED = "theme_launch_unconfirmed"

    @Volatile private var launchConfirmed = false

    /** MainActivity.onCreate 最早期调用。返回 true 表示已回退/自愈为浅色。 */
    fun beginLaunchGuard(context: Context): Boolean {
        val p = prefs(context)
        val raw = p.getString(KEY_THEME, null)
        // 旧版布尔标记迁移为计数 1
        var unconfirmed = p.getInt(KEY_LAUNCH_UNCONFIRMED, -1)
        if (unconfirmed < 0) unconfirmed = if (p.getBoolean(KEY_LAUNCH_PENDING, false)) 1 else 0
        val (action, nextCount) = ThemeGuard.decideLaunch(raw, unconfirmed)
        val e = p.edit().remove(KEY_LAUNCH_PENDING)
            .putInt(KEY_LAUNCH_UNCONFIRMED, nextCount)
        if (action != ThemeGuard.LaunchAction.KEEP) e.putString(KEY_THEME, ThemeGuard.FALLBACK)
        e.commit()
        launchConfirmed = action != ThemeGuard.LaunchAction.KEEP || raw == ThemeGuard.FALLBACK
        return action != ThemeGuard.LaunchAction.KEEP
    }

    fun markLaunchOk(context: Context) {
        launchConfirmed = true
        prefs(context).edit().putInt(KEY_LAUNCH_UNCONFIRMED, 0).apply()
    }

    /** 崩溃兜底：仅启动未确认期重置主题；稳定后崩溃不丢偏好。 */
    fun resetThemeOnCrash(context: Context) {
        if (!ThemeGuard.shouldResetOnCrash(launchConfirmed)) return
        runCatching {
            prefs(context).edit().putString(KEY_THEME, ThemeGuard.FALLBACK)
                .putInt(KEY_LAUNCH_UNCONFIRMED, 0).commit()
        }
    }

    fun translate(context: Context): Boolean =
        prefs(context).getBoolean(KEY_TRANSLATE, true)

    fun setTranslate(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_TRANSLATE, value).apply()
    }

    fun jpegQuality(context: Context): Int =
        prefs(context).getInt(KEY_QUALITY, 95).coerceIn(70, 100)

    fun setJpegQuality(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_QUALITY, value.coerceIn(70, 100)).apply()
    }

    /** 智能构图（FrameLite 先裁后调）开关，默认开；模型未导入时自动降级不裁。 */
    fun smartCrop(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SMART_CROP, true)

    fun setSmartCrop(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_SMART_CROP, value).apply()
    }

    /** 预览 LUT 精度（调色结果图烘焙档位），默认 33；非法存值回退默认。 */
    fun lutPreviewSize(context: Context): Int =
        prefs(context).getInt(KEY_LUT_PREVIEW, DEFAULT_LUT_PREVIEW)
            .takeIf { it in LUT_SIZES } ?: DEFAULT_LUT_PREVIEW

    fun setLutPreviewSize(context: Context, value: Int) {
        if (value !in LUT_SIZES) return
        prefs(context).edit().putInt(KEY_LUT_PREVIEW, value).apply()
    }

    /** 导出 LUT 精度（保存/分享时重新烘焙档位），默认 65；非法存值回退默认。 */
    fun lutExportSize(context: Context): Int =
        prefs(context).getInt(KEY_LUT_EXPORT, DEFAULT_LUT_EXPORT)
            .takeIf { it in LUT_SIZES } ?: DEFAULT_LUT_EXPORT

    fun setLutExportSize(context: Context, value: Int) {
        if (value !in LUT_SIZES) return
        prefs(context).edit().putInt(KEY_LUT_EXPORT, value).apply()
    }
}

/** 模型权重管理：app 外部私有目录 files/models（Android/data/com.lanchong.app/files/models/）。 */
object ModelStore {

    const val VISION = "fastvithd-fp16.mnn"
    const val PROJECTOR = "mm_projector-fp16.mnn"
    const val HEAD = "retouch_head-fp16.mnn"
    const val DECODER = "retouch_decoder-fp16.mnn"
    const val GGUF_Q8 = "veraretouch-qwen2-q8_0-tied.gguf"
    const val GGUF_Q4 = "veraretouch-qwen2-q4_k_m-tied.gguf"

    /** 必需权重：文件名 -> (中文名, 参考大小字节)。大小仅作完整性参考（<90% 视为不完整）。 */
    val REQUIRED: List<Triple<String, String, Long>> = listOf(
        Triple(VISION, "视觉模型", 235_000_000L),
        Triple(PROJECTOR, "投影层", 6_800_000L),
        Triple(HEAD, "调色方案头", 18_000_000L),
        Triple(DECODER, "渲染器", 5_000_000L),
        Triple(GGUF_Q8, "语言模型（Q8）", 531_000_000L)
    )

    /**
     * 调色大脑 GGUF 槽位：优先 Q8，其次 Q4。
     * 注意：不能再「任意 .gguf 取最大」——用户导入的专用翻译模型可能更大，
     * 会劫持大脑槽位导致调色失效（v1.3 修正）。回退只认 veraretouch 命名。
     */
    fun ggufFile(context: Context): File? {
        val dir = modelsDir(context)
        val q8 = File(dir, GGUF_Q8)
        if (q8.isFile && q8.length() > 100_000_000L) return q8
        val q4 = File(dir, GGUF_Q4)
        if (q4.isFile && q4.length() > 100_000_000L) return q4
        return dir.listFiles()
            ?.filter {
                it.isFile && it.name.endsWith(".gguf", true) &&
                    it.name.contains("veraretouch", true) && it.length() > 100_000_000L
            }
            ?.maxByOrNull { it.length() }
    }

    // ---- 专用翻译模型槽位（可选；没有则复用调色大脑第二遍翻译）----
    const val TRANSLATE_GGUF = "translate-model.gguf"

    fun translateDir(context: Context): File =
        File(modelsDir(context), "translate").apply { if (!exists()) mkdirs() }

    /** 已导入的专用翻译 GGUF（固定文件名槽位），没有返回 null。 */
    fun translateFile(context: Context): File? {
        val f = File(translateDir(context), TRANSLATE_GGUF)
        return if (f.isFile && f.length() > 50_000_000L) f else null
    }

    /**
     * 导入专用翻译模型：流式复制到 translate/translate-model.gguf 槽位
     * （保留原始文件名记录在同目录 name.txt 供设置页展示）。
     * 只接受 .gguf；先写临时文件再改名，失败不破坏已有翻译模型。
     */
    fun importTranslateModel(context: Context, uri: Uri): File? {
        val name = displayName(context, uri)
        if (!name.endsWith(".gguf", true)) return null
        val dir = translateDir(context)
        val tmp = File(dir, "$TRANSLATE_GGUF.importing")
        val dest = File(dir, TRANSLATE_GGUF)
        return try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("无法读取所选文件")
            input.use { ins -> tmp.outputStream().use { outs -> ins.copyTo(outs, 256 * 1024) } }
            if (tmp.length() < 50_000_000L) throw IllegalStateException("文件太小，不像翻译模型")
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) throw IllegalStateException("导入改名失败")
            runCatching { File(dir, "name.txt").writeText(name) }
            dest
        } catch (e: Exception) {
            runCatching { if (tmp.exists()) tmp.delete() }
            null
        }
    }

    fun translateModelName(context: Context): String? {
        if (translateFile(context) == null) return null
        return runCatching {
            File(translateDir(context), "name.txt").readText().trim()
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: TRANSLATE_GGUF
    }

    fun deleteTranslateModel(context: Context) {
        runCatching { File(translateDir(context), TRANSLATE_GGUF).delete() }
        runCatching { File(translateDir(context), "name.txt").delete() }
        for (name in com.lanchong.app.translate.OpusTranslator.FILES) {
            runCatching { File(translateDir(context), name).delete() }
        }
    }

    // ---- OPUS-MT 专用 NMT 翻译包（v1.4，优先于旧 GGUF 翻译模型）----

    /** OPUS-MT 翻译包是否已完整导入。 */
    fun opusTranslateReady(context: Context): Boolean =
        com.lanchong.app.translate.OpusTranslator.isReady(translateDir(context)) &&
            manifestStatus(translateDir(context), "translate") !=
            WeightManifestPolicy.Status.Incompatible

    /**
     * 导入 OPUS-MT 翻译包 zip：只解压四件套文件到 translate/ 目录，
     * 逐个临时文件改名。返回成功导入的文件名列表。
     */
    fun importOpusTranslateZip(context: Context, uri: Uri): List<String> {
        val dir = translateDir(context)
        val wanted = com.lanchong.app.translate.OpusTranslator.FILES.toSet()
        val imported = mutableListOf<String>()
        val input = context.contentResolver.openInputStream(uri) ?: return emptyList()
        ZipInputStream(input.buffered()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val base = entry.name.substringAfterLast('/')
                if (!entry.isDirectory && base in wanted) {
                    val tmp = File(dir, "$base.importing")
                    val dest = File(dir, base)
                    try {
                        tmp.outputStream().use { outs -> zip.copyTo(outs, 256 * 1024) }
                        if (dest.exists()) dest.delete()
                        if (tmp.renameTo(dest)) imported += base
                        else runCatching { tmp.delete() }
                    } catch (e: Exception) {
                        runCatching { if (tmp.exists()) tmp.delete() }
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return imported
    }

    // ---- FrameLite 智能构图模型（v1.9，可选；缺失时降级不裁，不进 REQUIRED 门禁）----
    const val FRAMELITE_LLM = "framelite-llm.gguf"
    const val FRAMELITE_MMPROJ = "framelite-mmproj.gguf"

    fun frameliteDir(context: Context): File =
        File(modelsDir(context), "framelite").apply { if (!exists()) mkdirs() }

    /** 已导入的 FrameLite 语言 GGUF（固定槽位），没有/太小返回 null。 */
    fun frameliteLlmFile(context: Context): File? {
        val f = File(frameliteDir(context), FRAMELITE_LLM)
        return if (f.isFile && f.length() > 100_000_000L) f else null
    }

    /** 已导入的 FrameLite mmproj GGUF（固定槽位），没有/太小返回 null。 */
    fun frameliteMmprojFile(context: Context): File? {
        val f = File(frameliteDir(context), FRAMELITE_MMPROJ)
        return if (f.isFile && f.length() > 50_000_000L) f else null
    }

    /** 构图模型两件套是否齐全。 */
    fun frameliteReady(context: Context): Boolean =
        frameliteLlmFile(context) != null && frameliteMmprojFile(context) != null &&
            manifestStatus(frameliteDir(context), "framelite") !=
            WeightManifestPolicy.Status.Incompatible

    /** 设置页展示用：已导入构图模型总大小（字节），未导入为 0。 */
    fun frameliteBytes(context: Context): Long {
        val dir = frameliteDir(context)
        return listOf(FRAMELITE_LLM, FRAMELITE_MMPROJ)
            .sumOf { File(dir, it).let { f -> if (f.isFile) f.length() else 0L } }
    }

    /**
     * 导入 FrameLite 构图模型包 zip：白名单两件套解压到 framelite/ 子目录。
     * 条目名映射：固定槽位名直接认；其余含 "mmproj" 的 .gguf 进 mmproj 槽位，
     * 含 "framelite" 的 .gguf 进语言槽位。逐个临时文件改名，失败不留半成品。
     * 返回成功导入的槽位文件名列表。
     */
    fun importFrameliteZip(context: Context, uri: Uri): List<String> {
        val dir = frameliteDir(context)
        val imported = mutableListOf<String>()
        val input = context.contentResolver.openInputStream(uri) ?: return emptyList()
        ZipInputStream(input.buffered()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val base = entry.name.substringAfterLast('/')
                val slot = when {
                    entry.isDirectory || !base.endsWith(".gguf", true) -> null
                    base.equals(FRAMELITE_MMPROJ, true) ||
                        base.contains("mmproj", true) -> FRAMELITE_MMPROJ
                    base.equals(FRAMELITE_LLM, true) ||
                        base.contains("framelite", true) -> FRAMELITE_LLM
                    else -> null
                }
                if (slot != null) {
                    val tmp = File(dir, "$slot.importing")
                    val dest = File(dir, slot)
                    try {
                        tmp.outputStream().use { outs -> zip.copyTo(outs, 256 * 1024) }
                        if (dest.exists()) dest.delete()
                        if (tmp.renameTo(dest)) imported += slot
                        else runCatching { tmp.delete() }
                    } catch (e: Exception) {
                        runCatching { if (tmp.exists()) tmp.delete() }
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return imported
    }

    fun deleteFrameliteModel(context: Context) {
        runCatching { File(frameliteDir(context), FRAMELITE_LLM).delete() }
        runCatching { File(frameliteDir(context), FRAMELITE_MMPROJ).delete() }
        runCatching { File(frameliteDir(context), "name.txt").delete() }
    }

    /** 缺失或不完整的必需文件（GGUF 槽位有任意合格 .gguf 即算齐）。 */
    fun missingFiles(context: Context): List<Triple<String, String, Long>> {
        val dir = modelsDir(context)
        return REQUIRED.filter { (name, _, approx) ->
            if (name == GGUF_Q8) {
                ggufFile(context) == null
            } else {
                val f = File(dir, name)
                !f.isFile || f.length() < approx * 9 / 10
            }
        }
    }

    /** 权重清单状态（规格缺口 5）：无清单 Legacy 兼容，不兼容判未就绪。 */
    fun manifestStatus(dir: File, pack: String): WeightManifestPolicy.Status {
        val f = File(dir, WeightManifestPolicy.MANIFEST_NAME)
        val text = if (f.isFile) runCatching { f.readText() }.getOrNull() else null
        return WeightManifestPolicy.status(text, pack)
    }

    fun writeManifest(dir: File, pack: String, packVersion: String, appVersion: String) {
        runCatching {
            File(dir, WeightManifestPolicy.MANIFEST_NAME).writeText(
                WeightManifestPolicy.build(pack, packVersion, appVersion)
            )
        }
    }

    fun isComplete(context: Context): Boolean =
        missingFiles(context).isEmpty() &&
            manifestStatus(modelsDir(context), "retouch") !=
            WeightManifestPolicy.Status.Incompatible

    /**
     * 导入权重包 zip：只解压 .mnn/.gguf 条目（取文件名，忽略目录层级），
     * 逐个写临时文件再改名，避免半成品冒充已导入。返回成功导入的文件名列表。
     */
    fun importWeightsZip(context: Context, uri: Uri): List<String> {
        val dir = modelsDir(context)
        val imported = mutableListOf<String>()
        val input = context.contentResolver.openInputStream(uri) ?: return emptyList()
        ZipInputStream(input.buffered()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val base = entry.name.substringAfterLast('/')
                if (!entry.isDirectory &&
                    (base.endsWith(".mnn", true) || base.endsWith(".gguf", true))
                ) {
                    val safe = base.replace(Regex("""[/\\:*?"<>|]"""), "_")
                    val tmp = File(dir, "$safe.importing")
                    val dest = File(dir, safe)
                    try {
                        tmp.outputStream().use { outs -> zip.copyTo(outs, 256 * 1024) }
                        if (dest.exists()) dest.delete()
                        if (tmp.renameTo(dest)) imported += safe
                        else runCatching { tmp.delete() }
                    } catch (e: Exception) {
                        runCatching { if (tmp.exists()) tmp.delete() }
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return imported
    }

    fun modelsDir(context: Context): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        return File(base, "models").apply { if (!exists()) mkdirs() }
    }

    fun listModels(context: Context): List<File> =
        modelsDir(context).listFiles()
            ?.filter { it.isFile }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

    fun totalBytes(context: Context): Long = listModels(context).sumOf { it.length() }

    fun displayName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                cursor.getString(idx)?.let { return it }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "model.bin"
    }

    /**
     * 通过系统文件选择器导入权重：流式复制到 models 目录（大文件不进内存）。
     * 同名文件先写临时文件再改名覆盖，避免半成品冒充已导入。成功返回目标文件。
     */
    fun importModel(context: Context, uri: Uri): File? {
        val safeName = displayName(context, uri)
            .replace(Regex("""[/\\:*?"<>|]"""), "_")
            .ifBlank { "model.bin" }
        val dir = modelsDir(context)
        val tmp = File(dir, "$safeName.importing")
        val dest = File(dir, safeName)
        return try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("无法读取所选文件")
            input.use { ins -> tmp.outputStream().use { outs -> ins.copyTo(outs, 256 * 1024) } }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) throw IllegalStateException("导入改名失败")
            dest
        } catch (e: Exception) {
            runCatching { if (tmp.exists()) tmp.delete() }
            null
        }
    }

    fun formatSize(bytes: Long): String = when {
        bytes <= 0 -> "0 B"
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        bytes < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024))
        else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024 * 1024))
    }
}
