package com.everydayta.app

import org.junit.Assert.assertTrue
import org.junit.Test

class PalettesTest {
    @Test fun defaultPalettesSeparateTheirFirstTwoValues() {
        Palettes.shades.dropLast(1).forEach { shades ->
            val red = ((shades[0] shr 16) and 0xff) - ((shades[1] shr 16) and 0xff)
            val green = ((shades[0] shr 8) and 0xff) - ((shades[1] shr 8) and 0xff)
            val blue = (shades[0] and 0xff) - (shades[1] and 0xff)
            val distance = kotlin.math.sqrt((red * red + green * green + blue * blue).toDouble())
            assertTrue("First two palette values are too similar: $distance", distance >= 55.0)
        }
    }

    @Test fun elevenLevelScalesGiveTheFirstTwoLevelsDifferentColors() {
        (0 until Palettes.shades.size).forEach { palette ->
            val first = Palettes.colorFor(palette, 1, 11)
            val second = Palettes.colorFor(palette, 2, 11)
            assertTrue("Palette $palette maps levels 1 and 2 to the same color", first != second)
        }
    }
}
