package com.lanchong.app.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import com.homesoft.photo.libraw.LibRaw
import com.lanchong.app.service.DiagLog

/**
 * RAW 显影原型（LibRaw 0.21.2，经 AndroidLibRaw 2.0.7 JNI 动态链接，
 * LGPL-2.1 说明见仓库根目录 NOTICE）。
 *
 * 分流只看文件头魔数，不看扩展名/MIME（选图器给的 MIME 不可靠）：
 * - TIFF 头 II*\0 / MM\0*：NEF / CR2 / ARW / DNG / PEF / SRW / RWL / IIQ /
 *   3FR / ERF / KDC / DCR 等绝大多数 RAW。普通 TIFF 也会命中并尝试显影，
 *   LibRaw 打不开时由调用方回退 BitmapFactory 原路径，无副作用。
 * - 各家非 TIFF 特征：CR3（ISO-BMFF ftyp + crx 品牌）、RAF（富士）、
 *   ORF（奥林巴斯 IIRO/MMOR）、RW2（松下 IIU\0）、CRW（佳能 HEAPCCDR）、
 *   X3F（适马 FOVb）、MRW（美能达 \0MRM）。
 * JPEG/PNG/WebP/HEIC 等魔数均不命中，走原路径零改动。
 *
 * 显影参数克制、贴近相机直出，不做额外美化：
 * 相机白平衡（use_camera_wb）、高光混合重建（highlight=2 blend）、
 * LibRaw 默认标准色调曲线（不改 gamma / 不改亮度系数）、sRGB 输出、
 * 8bit；预览半尺寸（half_size）求快，调色/导出全尺寸显影（fullSize），
 * 之后按 maxDim 平滑等比缩小（maxDim<=0 不缩）。
 * 方向由 LibRaw 按 EXIF 自动校正（user_flip 默认 -1，输出已摆正），
 * 因此这里不再叠加 EXIF 旋转，避免二次旋转。
 */
object RawDeveloper {

    private const val TAG = "RawDeveloper"

    /** 显影结果：图与是否因长边超 maxDim 被缩小随返回值走，不用全局标志。 */
    data class DevelopResult(val bitmap: Bitmap, val capped: Boolean)

    /** 只读文件头 32 字节判断是否为 RAW。读不到/太短一律按非 RAW 处理。 */
    fun isRaw(context: Context, uri: Uri): Boolean {
        val head = try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(32)
                var off = 0
                while (off < buf.size) {
                    val n = input.read(buf, off, buf.size - off)
                    if (n <= 0) break
                    off += n
                }
                if (off == 0) null else buf.copyOf(off)
            }
        } catch (e: Exception) {
            null
        } ?: return false
        return isRawHeader(head)
    }

    /** 魔数判定（纯函数，便于单测/复核）。 */
    fun isRawHeader(h: ByteArray): Boolean {
        fun ascii(off: Int, s: String): Boolean {
            if (h.size < off + s.length) return false
            for (i in s.indices) if (h[off + i] != s[i].code.toByte()) return false
            return true
        }
        fun bytes(off: Int, vararg v: Int): Boolean {
            if (h.size < off + v.size) return false
            for (i in v.indices) if (h[off + i] != v[i].toByte()) return false
            return true
        }
        return when {
            // TIFF 家族：NEF/CR2/ARW/DNG/PEF/SRW/RWL/IIQ/3FR/ERF/KDC/DCR…
            bytes(0, 0x49, 0x49, 0x2A, 0x00) -> true // II*\0 小端
            bytes(0, 0x4D, 0x4D, 0x00, 0x2A) -> true // MM\0* 大端
            // 奥林巴斯 ORF
            ascii(0, "IIRO") || ascii(0, "MMOR") || ascii(0, "IIRS") -> true
            // 松下 RW2
            bytes(0, 0x49, 0x49, 0x55, 0x00) -> true // IIU\0
            // 富士 RAF
            ascii(0, "FUJIFILMCCD-RAW") -> true
            // 适马 X3F
            ascii(0, "FOVb") -> true
            // 美能达 MRW
            bytes(0, 0x00, 0x4D, 0x52, 0x4D) -> true // \0MRM
            // 佳能 CRW：II + HEAPCCDR（偏移 6）
            ascii(0, "II") && ascii(6, "HEAPCCDR") -> true
            // 佳能 CR3：ISO-BMFF，偏移 4 为 ftyp、偏移 8 品牌为 crx
            ascii(4, "ftyp") && ascii(8, "crx") -> true
            else -> false
        }
    }

    /**
     * 显影为软件 Bitmap（ARGB_8888，可 getPixels 喂现有流水线），
     * 长边不超过 maxDim。任何失败返回 null，调用方回退内嵌预览。
     * 阻塞 IO+计算，须在后台线程调用。注意：预览与调色各调一次，
     * 原型阶段不做缓存，真机耗时待测。
     */
    fun develop(context: Context, uri: Uri, maxDim: Int, fullSize: Boolean = false): DevelopResult? {
        val t0 = System.nanoTime()
        return try {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                ?: return fail(context, "无法打开文件描述符")
            // detachFd 把 fd 所有权交给 LibRaw（openFd 内 fdopen，流析构时 fclose），
            // 之后 pfd.close() 为空操作，不要再自己关 fd。
            val fd = pfd.detachFd()
            pfd.close()
            val bitmap = LibRaw().use { libRaw ->
                val openRc = libRaw.openFd(fd) // 内含 open_datastream + unpack
                if (openRc != 0) {
                    Log.w(TAG, "LibRaw openFd 失败 rc=$openRc")
                    return@use null
                }
                // 克制显影参数（须在 dcrawProcess 前设置；openFd 已 unpack 不影响这些项）
                libRaw.setCameraWhiteBalance(true)   // 相机白平衡
                libRaw.setAutoWhiteBalance(false)    // 不用自动白平衡
                libRaw.setUseCameraMatrix(LibRaw.USE_CAMERA_MATRIX_DEFAULT)
                libRaw.setHighlightMode(2)           // 高光混合重建（blend，克制）
                libRaw.setOutputColorSpace(LibRaw.COLORSPACE_SRGB)
                libRaw.setOutputBps(8)
                libRaw.setHalfSize(!fullSize)        // 预览半尺寸求快；调色/导出全尺寸
                libRaw.setQuality(3)                 // AHD 去马赛克（库内 decodeBitmap 同款）
                libRaw.setFbddNoiseReduction(0)      // 不做额外降噪
                libRaw.setBrightness(1.0f)           // 亮度系数不动；gamma 用默认标准曲线
                val rc = libRaw.dcrawProcess()
                if (rc != 0) {
                    Log.w(TAG, "LibRaw dcrawProcess 失败 rc=$rc")
                    return@use null
                }
                // 用 getMutableBitmap 拿软件 Bitmap：getBitmap(ARGB_8888) 在
                // API>=29 返回 HARDWARE Bitmap，流水线 getPixels 会抛异常。
                libRaw.getMutableBitmap(Bitmap.Config.ARGB_8888)
            } ?: return fail(context, "LibRaw 显影返回空")
            val (scaled, capped) = scaleDown(bitmap, maxDim)
            val ms = (System.nanoTime() - t0) / 1_000_000
            val msg = "RAW 显影成功 ${scaled.width}x${scaled.height} 耗时 ${ms}ms（LibRaw ${if (fullSize) "全尺寸" else "半尺寸"}）"
            Log.i(TAG, msg)
            DiagLog.log(context, msg)
            DevelopResult(scaled, capped)
        } catch (e: Exception) {
            fail(context, "RAW 显影异常 ${e.javaClass.simpleName}: ${e.message}")
        } catch (e: LinkageError) {
            // .so 加载失败等：同样回退内嵌预览，不让选图崩掉
            fail(context, "RAW 显影库加载失败 ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun fail(context: Context, reason: String): DevelopResult? {
        Log.w(TAG, "$reason，回退内嵌预览图")
        DiagLog.log(context, "$reason，回退内嵌预览图（基于预览图）")
        return null
    }

    /** 尺寸走 ExportSizePolicy（与普通解码同一取整规则），capped 随返回值走。 */
    private fun scaleDown(bitmap: Bitmap, maxDim: Int): Pair<Bitmap, Boolean> {
        val target = ExportSizePolicy.cappedSize(bitmap.width, bitmap.height, maxDim)
        if (!target.capped) return bitmap to false
        val scaled = Bitmap.createScaledBitmap(bitmap, target.width, target.height, true)
        if (scaled !== bitmap) bitmap.recycle()
        return scaled to true
    }
}
