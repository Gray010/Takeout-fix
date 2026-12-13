package com.gray.takeoutfix

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile

/** Re-joins Takeout's split motion photos (JPG + short MP4) into one Google Motion Photo file. */
object Motion {
    private val XMP_HDR = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.US_ASCII)

    private fun ext(n: String) = n.substringAfterLast('.', "").lowercase()
    private fun key(n: String) = n.substringBeforeLast('.').lowercase().removeSuffix(".mp")

    /** jpg name -> mp4 name, for files in one folder sharing a stem (PXL_x.MP.jpg + PXL_x.MP.mp4, MVIMG_x.jpg + MVIMG_x.MP4). */
    fun pairs(names: List<String>): Map<String, String> {
        val vids = names.filter { ext(it) == "mp4" }.associateBy { key(it) }
        return names.filter { ext(it) == "jpg" || ext(it) == "jpeg" }
            .mapNotNull { j -> vids[key(j)]?.let { j to it } }.toMap()
    }

    fun alreadyMotion(jpg: File): Boolean {
        val buf = ByteArray(minOf(jpg.length(), 65536L).toInt())
        RandomAccessFile(jpg, "r").use { it.readFully(buf) }
        val s = String(buf, Charsets.ISO_8859_1)
        return "MotionPhoto" in s || "MicroVideo" in s
    }

    fun xmp(videoLen: Long) = """<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">""" +
        """<rdf:Description rdf:about="" xmlns:GCamera="http://ns.google.com/photos/1.0/camera/" """ +
        """xmlns:Container="http://ns.google.com/photos/1.0/container/" xmlns:Item="http://ns.google.com/photos/1.0/container/item/" """ +
        """GCamera:MotionPhoto="1" GCamera:MotionPhotoVersion="1" GCamera:MotionPhotoPresentationTimestampUs="-1" """ +
        """GCamera:MicroVideo="1" GCamera:MicroVideoVersion="1" GCamera:MicroVideoOffset="$videoLen" GCamera:MicroVideoPresentationTimestampUs="-1">""" +
        """<Container:Directory><rdf:Seq>""" +
        """<rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="image/jpeg" Item:Semantic="Primary" Item:Length="0" Item:Padding="0"/></rdf:li>""" +
        """<rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="video/mp4" Item:Semantic="MotionPhoto" Item:Length="$videoLen" Item:Padding="0"/></rdf:li>""" +
        """</rdf:Seq></Container:Directory></rdf:Description></rdf:RDF></x:xmpmeta>"""

    /** Replaces the JPG's XMP with motion-photo XMP and appends the video. Writes via a temp file. */
    fun join(jpg: File, video: File) {
        val img = jpg.readBytes()
        require(img.size > 4 && img[0] == 0xFF.toByte() && img[1] == 0xD8.toByte()) { "not a JPEG" }
        val vlen = video.length()
        val xmpBytes = XMP_HDR + xmp(vlen).toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream(img.size + xmpBytes.size + 8)
        out.write(img, 0, 2)
        var inserted = false
        fun writeXmp() {
            val l = xmpBytes.size + 2
            out.write(0xFF); out.write(0xE1); out.write(l shr 8); out.write(l and 0xFF); out.write(xmpBytes)
            inserted = true
        }
        var pos = 2
        while (pos + 4 <= img.size && img[pos] == 0xFF.toByte()) {
            val m = img[pos + 1].toInt() and 0xFF
            if (m == 0xDA) break // start of scan: the rest is image data
            val len = ((img[pos + 2].toInt() and 0xFF) shl 8) or (img[pos + 3].toInt() and 0xFF)
            val end = pos + 2 + len
            require(end <= img.size) { "broken JPEG" }
            val isXmp = m == 0xE1 && len - 2 >= XMP_HDR.size &&
                img.copyOfRange(pos + 4, pos + 4 + XMP_HDR.size).contentEquals(XMP_HDR)
            if (!inserted && m != 0xE0 && m != 0xE1) writeXmp() // after APP0/EXIF, before the rest
            if (!isXmp) out.write(img, pos, end - pos)
            pos = end
        }
        if (!inserted) writeXmp()
        out.write(img, pos, img.size - pos)

        val tmp = File(jpg.path + ".tmp")
        tmp.outputStream().use { o -> out.writeTo(o); video.inputStream().use { it.copyTo(o) } }
        require(tmp.length() == out.size() + vlen) { "write incomplete" }
        if (!tmp.renameTo(jpg)) { tmp.copyTo(jpg, overwrite = true); tmp.delete() }
    }
}
