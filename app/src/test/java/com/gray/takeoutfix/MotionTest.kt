package com.gray.takeoutfix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MotionTest {
    @Test fun pairs() {
        val p = Motion.pairs(listOf("PXL_1.MP.jpg", "PXL_1.MP.mp4", "MVIMG_2.jpg", "MVIMG_2.MP4",
            "PXL_3.MP.jpg", "PXL_3.mp4", "IMG_4.jpg", "VID_5.mp4", "x.json"))
        assertEquals(mapOf("PXL_1.MP.jpg" to "PXL_1.MP.mp4", "MVIMG_2.jpg" to "MVIMG_2.MP4", "PXL_3.MP.jpg" to "PXL_3.mp4"), p)
    }

    private fun seg(marker: Int, payload: ByteArray): ByteArray {
        val l = payload.size + 2
        return byteArrayOf(0xFF.toByte(), marker.toByte(), (l shr 8).toByte(), l.toByte()) + payload
    }

    @Test fun join() {
        val xmpHdr = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray()
        val jpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte()) +
            seg(0xE1, "Exif\u0000\u0000EXIFDATA".toByteArray()) +
            seg(0xE1, xmpHdr + "<old/>".toByteArray()) +
            seg(0xDB, ByteArray(10)) +
            byteArrayOf(0xFF.toByte(), 0xDA.toByte()) + "SCANDATA".toByteArray() + byteArrayOf(0xFF.toByte(), 0xD9.toByte())
        val f = File.createTempFile("tfx", ".jpg").apply { writeBytes(jpg) }
        val v = File.createTempFile("tfx", ".mp4").apply { writeBytes("VIDEO".toByteArray()) }
        assertFalse(Motion.alreadyMotion(f))
        Motion.join(f, v)
        val out = f.readBytes()
        val s = String(out, Charsets.ISO_8859_1)
        assertTrue(s.startsWith("ÿØ"))
        assertFalse("<old/>" in s)
        assertEquals(1, s.split("http://ns.adobe.com/xap/1.0/").size - 1)
        assertTrue("Item:Length=\"5\"" in s && "MicroVideoOffset=\"5\"" in s)
        assertTrue(s.indexOf("EXIFDATA") < s.indexOf("MotionPhoto") && s.indexOf("MotionPhoto") < s.indexOf("SCANDATA"))
        assertTrue(s.endsWith("SCANDATAÿÙVIDEO"))
        assertTrue(Motion.alreadyMotion(f))
        f.delete(); v.delete()
    }
}
