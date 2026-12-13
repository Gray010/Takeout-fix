package com.gray.takeoutfix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MatcherTest {
    private val js = listOf(
        "IMG_1.jpg.supplemental-metadata.json",
        "IMG_1.jpg.supplemental-metadata(1).json",
        "PXL_20230101.jpg.json",
        "IMG_10.HEIC.supplemental-meta.json",
        "Screenshot_20230512-101010_Some Very Long App.json",
    )

    @Test fun matches() {
        assertEquals(js[0], Matcher.findJson("IMG_1.jpg", js))
        assertEquals(js[1], Matcher.findJson("IMG_1(1).jpg", js))
        assertEquals(js[0], Matcher.findJson("IMG_1-edited.jpg", js))
        assertEquals(js[2], Matcher.findJson("PXL_20230101.jpg", js))
        assertEquals(js[3], Matcher.findJson("IMG_10.HEIC", js))
        assertEquals(js[3], Matcher.findJson("IMG_10.MP4", js))
        assertEquals(js[4], Matcher.findJson("Screenshot_20230512-101010_Some Very Long App Name.jpg", js))
        assertNull(Matcher.findJson("IMG_2.jpg", js))
    }
}
