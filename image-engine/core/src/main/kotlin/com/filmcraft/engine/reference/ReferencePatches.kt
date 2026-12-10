package com.filmcraft.engine.reference

/**
 * Approximate sRGB (8-bit, D65) values of a 24-patch colour checker. Used by tests and by the
 * in-app profile comparison to evaluate rendering of skin, sky, foliage and neutrals.
 */
object ReferencePatches {
    data class Patch(val name: String, val r: Int, val g: Int, val b: Int) {
        fun encoded() = doubleArrayOf(r / 255.0, g / 255.0, b / 255.0)
    }

    val CHECKER = listOf(
        Patch("dark_skin", 115, 82, 68), Patch("light_skin", 194, 150, 130),
        Patch("blue_sky", 98, 122, 157), Patch("foliage", 87, 108, 67),
        Patch("blue_flower", 133, 128, 177), Patch("bluish_green", 103, 189, 170),
        Patch("orange", 214, 126, 44), Patch("purplish_blue", 80, 91, 166),
        Patch("moderate_red", 193, 90, 99), Patch("purple", 94, 60, 108),
        Patch("yellow_green", 157, 188, 64), Patch("orange_yellow", 224, 163, 46),
        Patch("blue", 56, 61, 150), Patch("green", 70, 148, 73),
        Patch("red", 175, 54, 60), Patch("yellow", 231, 199, 31),
        Patch("magenta", 187, 86, 149), Patch("cyan", 8, 133, 161),
        Patch("white", 243, 243, 242), Patch("neutral_8", 200, 200, 200),
        Patch("neutral_65", 160, 160, 160), Patch("neutral_5", 122, 122, 121),
        Patch("neutral_35", 85, 85, 85), Patch("black", 52, 52, 52),
    )

    val SKIN = CHECKER.filter { it.name.endsWith("skin") }
    val NEUTRALS = CHECKER.filter { it.name.startsWith("neutral") || it.name == "white" || it.name == "black" }
}
