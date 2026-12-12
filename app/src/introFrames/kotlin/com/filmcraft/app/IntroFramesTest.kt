package com.filmcraft.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.filmcraft.app.onboarding.BootIntro
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders the real intro composable at fixed times on a phone-sized screen and writes PNGs to
 * app/build/intro-frames, to check the sequence frame by frame without a device. Off by default
 * (needs -PintroFrames): it downloads the Robolectric Android runtime.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class IntroFramesTest {
    @get:Rule val compose = createComposeRule()

    @Test fun renderFrames() {
        assumeTrue(System.getProperty("introFrames").orEmpty().isNotEmpty())
        val out = File("build/intro-frames").apply { mkdirs() }
        var time by androidx.compose.runtime.mutableFloatStateOf(0f)
        compose.setContent { BootIntro(onGetStarted = {}, onSkip = {}, timeMs = time) }
        val times = (System.getProperty("introTimes")?.split(',')?.map { it.toFloat() })
            ?: (0..60).map { it * 100f }
        for (t in times) {
            time = t
            compose.waitForIdle()
            val bmp = compose.onRoot().captureToImage().asAndroidBitmap()
            File(out, "t%05d.png".format(t.toInt())).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
