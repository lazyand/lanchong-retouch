package com.lanchong.app.data

/**
 * EXIF 方向纯逻辑（规格第 11 节缺口 6）：8 种方向全处理，
 * 旋转角 + 是否水平镜像。数值与 ExifInterface ORIENTATION_* 一致。
 */
object OrientationPolicy {
    data class Transform(val rotationDegrees: Float, val flipHorizontal: Boolean)

    fun transform(exifOrientation: Int): Transform = when (exifOrientation) {
        2 -> Transform(0f, true)    // FLIP_HORIZONTAL
        3 -> Transform(180f, false) // ROTATE_180
        4 -> Transform(180f, true)  // FLIP_VERTICAL = 180+水平镜像
        5 -> Transform(90f, true)   // TRANSPOSE
        6 -> Transform(90f, false)  // ROTATE_90
        7 -> Transform(270f, true)  // TRANSVERSE
        8 -> Transform(270f, false) // ROTATE_270
        else -> Transform(0f, false) // NORMAL/UNDEFINED/垃圾值
    }
}
