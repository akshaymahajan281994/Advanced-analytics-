package com.akshay.nseema

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class AppPalettesTest {
    @Test fun exposesEighteenUniquePalettes() {
        assertEquals(18, AppPalettes.all.size)
        assertEquals(18, AppPalettes.all.map { it.name }.distinct().size)
    }
    @Test fun ivoryForestIsTheDefaultPalette() {
        assertEquals("Ivory Forest", AppPalettes.default.name)
        assertNotNull(AppPalettes.find("ivory forest"))
    }
    @Test fun everyPaletteHasDistinctLightAndDarkSurfaces() {
        AppPalettes.all.forEach { palette ->
            assertNotEquals("Light and dark backgrounds must differ for ${palette.name}",palette.light.background,palette.dark.background)
            assertNotEquals("Light and dark text must differ for ${palette.name}",palette.light.text,palette.dark.text)
        }
    }
}
