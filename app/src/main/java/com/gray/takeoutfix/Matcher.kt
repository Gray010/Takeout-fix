package com.gray.takeoutfix

/** Finds the Google Takeout sidecar JSON for a media file, from the JSON names in its folder. */
object Matcher {
    private val NUM = Regex("^(.*?)(\\(\\d+\\))?$") // "name(1)" -> "name", "(1)"

    private fun splitNum(name: String): Pair<String, String> {
        val m = NUM.matchEntire(name)!!
        return m.groupValues[1] to m.groupValues[2]
    }

    fun findJson(media: String, jsons: List<String>): String? {
        val dot = media.lastIndexOf('.')
        if (dot < 0) return null
        val ext = media.substring(dot)
        // edited copies share the original's JSON; IMG(1).jpg uses IMG.jpg(1).json
        val (stem, num) = splitNum(media.substring(0, dot).removeSuffix("-edited"))
        val full = stem + ext
        val keys = jsons.mapNotNull { j ->
            val (k, n) = splitNum(j.dropLast(5))
            if (n == num) j to k else null
        }
        // name.ext[.supplemental-metadata, possibly truncated]
        keys.firstOrNull { (_, k) -> k == full || k.startsWith("$full.") }?.let { return it.first }
        // Google truncated the media name itself
        keys.firstOrNull { (_, k) -> k.length >= 30 && full.startsWith(k) }?.let { return it.first }
        // live-photo video: IMG.MP4 uses IMG.HEIC's JSON
        keys.firstOrNull { (_, k) -> k.startsWith("$stem.") }?.let { return it.first }
        return null
    }
}
