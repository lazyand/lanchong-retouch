package com.lanchong.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 调色结果缓存落盘（规格第 15 节）：应用私有目录 result-cache/<key>/。
 * 读写失败一律降级（命中当未命中、写入静默放弃），不挡调色不闪退。
 * 阻塞 IO，须在后台线程调用。
 */
object ResultCache {

    data class Cached(
        val bitmap: Bitmap,
        val sourceBitmap: Bitmap,
        val analysisEn: String,
        val analysisZh: String,
        val cropApplied: Boolean,
        val cropAreaRatio: Float?,
        val cropNote: String?,
        val headLatent: FloatArray,
        val previewLutSize: Int,
        val exportAsPng: Boolean,
        val exportCapped: Boolean
    )

    private fun root(context: Context): File =
        File(context.filesDir, "result-cache").apply { mkdirs() }

    /** 原图标识字段：大小/修改时间取不到以 0 占位（键仍含 Uri）。 */
    fun sourceIdentity(context: Context, uri: Uri): Pair<Long, Long> {
        var size = 0L
        var modified = 0L
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.SIZE, "last_modified"),
                null, null, null
            )?.use { c ->
                if (c.moveToFirst()) {
                    val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                    val mi = c.getColumnIndex("last_modified")
                    if (mi >= 0 && !c.isNull(mi)) modified = c.getLong(mi)
                }
            }
        }
        return size to modified
    }

    /** 权重指纹：调色/构图/翻译全部权重文件 名:大小:修改时间。 */
    fun weightFingerprint(context: Context): List<String> {
        val dirs = listOf(
            ModelStore.modelsDir(context),
            ModelStore.frameliteDir(context),
            ModelStore.translateDir(context)
        )
        return dirs.flatMap { dir ->
            dir.listFiles()?.filter { it.isFile }?.map {
                "${it.name}:${it.length()}:${it.lastModified()}"
            } ?: emptyList()
        }
    }

    fun load(context: Context, key: String): Cached? = runCatching {
        val dir = File(root(context), key)
        if (!dir.isDirectory) return null
        val meta = File(dir, "meta.txt").readLines()
        fun field(name: String): String =
            meta.firstOrNull { it.startsWith("$name=") }?.substringAfter('=') ?: ""
        val asPng = field("exportAsPng") == "1"
        val bitmap = decode(File(dir, if (asPng) "result.png" else "result.jpg"))
            ?: return null
        val source = decode(File(dir, "source.jpg")) ?: return null
        val latentBytes = File(dir, "latent.bin").readBytes()
        if (latentBytes.isEmpty() || latentBytes.size % 4 != 0) return null
        val latent = FloatArray(latentBytes.size / 4)
        ByteBuffer.wrap(latentBytes).order(ByteOrder.LITTLE_ENDIAN)
            .asFloatBuffer().get(latent)
        // 命中刷新 lastAccess，LRU 淘汰不先杀刚用过的
        File(dir, "access").apply { writeText(System.currentTimeMillis().toString()) }
        Cached(
            bitmap = bitmap,
            sourceBitmap = source,
            analysisEn = File(dir, "analysis_en.txt")
                .let { if (it.isFile) it.readText() else "" },
            analysisZh = File(dir, "analysis_zh.txt")
                .let { if (it.isFile) it.readText() else "" },
            cropApplied = field("cropApplied") == "1",
            cropAreaRatio = field("cropAreaRatio").toFloatOrNull(),
            cropNote = field("cropNote").takeIf { it.isNotEmpty() },
            headLatent = latent,
            previewLutSize = field("previewLutSize").toIntOrNull()
                ?: SettingsStore.DEFAULT_LUT_PREVIEW,
            exportAsPng = asPng,
            exportCapped = field("exportCapped") == "1"
        )
    }.getOrNull()

    fun store(context: Context, key: String, cached: Cached) {
        runCatching {
            val dir = File(root(context), key).apply { mkdirs() }
            val resultFile = File(
                dir, if (cached.exportAsPng) "result.png" else "result.jpg"
            )
            resultFile.outputStream().use { outs ->
                val format = if (cached.exportAsPng) {
                    Bitmap.CompressFormat.PNG
                } else {
                    Bitmap.CompressFormat.JPEG
                }
                cached.bitmap.compress(format, 97, outs)
            }
            File(dir, "source.jpg").outputStream().use { outs ->
                cached.sourceBitmap.compress(Bitmap.CompressFormat.JPEG, 97, outs)
            }
            val buf = ByteBuffer.allocate(cached.headLatent.size * 4)
                .order(ByteOrder.LITTLE_ENDIAN)
            buf.asFloatBuffer().put(cached.headLatent)
            File(dir, "latent.bin").writeBytes(buf.array())
            File(dir, "analysis_en.txt").writeText(cached.analysisEn)
            File(dir, "analysis_zh.txt").writeText(cached.analysisZh)
            File(dir, "meta.txt").writeText(
                listOf(
                    "cropApplied=${if (cached.cropApplied) 1 else 0}",
                    "cropAreaRatio=${cached.cropAreaRatio ?: ""}",
                    "cropNote=${cached.cropNote?.replace("\n", " ") ?: ""}",
                    "previewLutSize=${cached.previewLutSize}",
                    "exportAsPng=${if (cached.exportAsPng) 1 else 0}",
                    "exportCapped=${if (cached.exportCapped) 1 else 0}"
                ).joinToString("\n")
            )
            File(dir, "access").writeText(System.currentTimeMillis().toString())
            prune(context)
        }
    }

    private fun decode(file: File): Bitmap? =
        if (file.isFile) BitmapFactory.decodeFile(file.absolutePath) else null

    private fun entries(context: Context): List<ResultCachePolicy.Entry> =
        root(context).listFiles()?.filter { it.isDirectory }?.map { dir ->
            val access = runCatching {
                File(dir, "access").readText().trim().toLong()
            }.getOrDefault(dir.lastModified())
            ResultCachePolicy.Entry(
                key = dir.name,
                bytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() },
                lastAccessMs = access
            )
        } ?: emptyList()

    private fun prune(context: Context) {
        for (key in ResultCachePolicy.evictions(entries(context))) {
            runCatching { File(root(context), key).deleteRecursively() }
        }
    }

    fun totalBytes(context: Context): Long = entries(context).sumOf { it.bytes }

    fun entryCount(context: Context): Int = entries(context).size

    fun clear(context: Context) {
        runCatching { root(context).deleteRecursively() }
        root(context)
    }
}
