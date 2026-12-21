package com.lanchong.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** 规格第 11 节缺口 5/6 测试：权重清单 + EXIF 方向。 */
class SpecGapDataTest {
    @Test fun `无清单应按Legacy兼容旧包`() {
        assertEquals(WeightManifestPolicy.Status.Legacy,
            WeightManifestPolicy.status(null, "retouch"))
        assertEquals(WeightManifestPolicy.Status.Legacy,
            WeightManifestPolicy.status("", "retouch"))
    }
    @Test fun `清单损坏应按Legacy不误杀`() =
        assertEquals(WeightManifestPolicy.Status.Legacy,
            WeightManifestPolicy.status("{broken", "retouch"))
    @Test fun `自产清单往返应Ok`() {
        val text = WeightManifestPolicy.build("framelite", "models-v1", "9.9.9-test")
        assertEquals(WeightManifestPolicy.Status.Ok,
            WeightManifestPolicy.status(text, "framelite"))
        // appVersion 由调用方注入（BuildConfig），清单原样记录不硬编码
        assertEquals("9.9.9-test", WeightManifestPolicy.parse(text)?.appVersion)
    }
    @Test fun `pack不符应不兼容`() {
        val text = WeightManifestPolicy.build("translate", "models-v1", "9.9.9-test")
        assertEquals(WeightManifestPolicy.Status.Incompatible,
            WeightManifestPolicy.status(text, "retouch"))
    }
    @Test fun `未来formatVersion应不兼容`() =
        assertEquals(WeightManifestPolicy.Status.Incompatible,
            WeightManifestPolicy.status(
                """{"pack":"retouch","formatVersion":99}""", "retouch"))
    @Test fun `EXIF八方向全映射`() {
        assertEquals(OrientationPolicy.Transform(0f, false), OrientationPolicy.transform(1))
        assertEquals(OrientationPolicy.Transform(0f, true), OrientationPolicy.transform(2))
        assertEquals(OrientationPolicy.Transform(180f, false), OrientationPolicy.transform(3))
        assertEquals(OrientationPolicy.Transform(180f, true), OrientationPolicy.transform(4))
        assertEquals(OrientationPolicy.Transform(90f, true), OrientationPolicy.transform(5))
        assertEquals(OrientationPolicy.Transform(90f, false), OrientationPolicy.transform(6))
        assertEquals(OrientationPolicy.Transform(270f, true), OrientationPolicy.transform(7))
        assertEquals(OrientationPolicy.Transform(270f, false), OrientationPolicy.transform(8))
    }
    @Test fun `EXIF垃圾值应原样`() {
        assertEquals(OrientationPolicy.Transform(0f, false), OrientationPolicy.transform(0))
        assertEquals(OrientationPolicy.Transform(0f, false), OrientationPolicy.transform(99))
    }
}
