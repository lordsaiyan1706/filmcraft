package com.filmcraft.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.filmcraft.app.validation.SelfTest
import com.filmcraft.engine.validation.CheckStatus
import com.filmcraft.gpu.StillRenderer
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs the GPU checks of the self-test on a connected device:
 *   ./gradlew connectedDebugAndroidTest
 * No camera is needed; the input is the synthetic parity chart.
 */
@RunWith(AndroidJUnit4::class)
class GpuValidationTest {
    companion object {
        private lateinit var still: StillRenderer
        private lateinit var selfTest: SelfTest

        @BeforeClass @JvmStatic fun setUp() {
            still = StillRenderer()
            selfTest = SelfTest(InstrumentationRegistry.getInstrumentation().targetContext, still, perf = null, captureLog = null)
        }

        @AfterClass @JvmStatic fun tearDown() { still.release() }
    }

    @Test fun gpuStillPathMatchesEngine() = runBlocking {
        val results = selfTest.gpuParity()
        results.forEach { println("${it.status} ${it.title}: ${it.detail}") }
        assertEquals(SelfTest.PARITY_RECIPES.size, results.size)
        results.forEach { assertEquals(it.detail, CheckStatus.PASS, it.status) }
    }

    @Test fun rotationAndMirroringAreCorrect() = runBlocking {
        val r = selfTest.gpuGeometry()
        println("${r.status} ${r.title}: ${r.detail}")
        assertEquals(r.detail, CheckStatus.PASS, r.status)
    }

    @Test fun rawDevelopmentMatchesReference() = runBlocking {
        val r = selfTest.rawParity()
        println("${r.status} ${r.title}: ${r.detail}")
        assert(r.status == CheckStatus.PASS || r.status == CheckStatus.SKIPPED) { r.detail }
    }

    @Test fun hdrMergeMatchesReference() = runBlocking {
        val r = selfTest.hdrParity()
        println("${r.status} ${r.title}: ${r.detail}")
        assert(r.status == CheckStatus.PASS || r.status == CheckStatus.SKIPPED) { r.detail }
    }

    @Test fun rawHdrMergeMatchesReference() = runBlocking {
        val r = selfTest.rawHdrParity()
        println("${r.status} ${r.title}: ${r.detail}")
        assert(r.status == CheckStatus.PASS || r.status == CheckStatus.SKIPPED) { r.detail }
    }

    @Test fun reportsGpuInfo() = runBlocking {
        val r = selfTest.gpuInfo()
        println("${r.status} ${r.title}: ${r.detail}")
        assert(r.status == CheckStatus.PASS || r.status == CheckStatus.WARN)
    }
}
