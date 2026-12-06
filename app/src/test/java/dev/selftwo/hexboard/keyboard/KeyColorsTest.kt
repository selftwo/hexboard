package dev.selftwo.hexboard.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeyColorsTest {
    @Test
    fun materialYouIsDefaultTheme() {
        assertEquals(KeyColor.MaterialYou, KeyColor.of(null))
        assertEquals(KeyColor.MaterialYou, KeyColor.of("unknown"))
        assertEquals(KeyColor.Black, KeyColor.of("black"))
        assertEquals(KeyColor.Automatic, KeyColor.of("automatic"))
        assertNull(KeyColor.MaterialYou.keys)
    }
}
