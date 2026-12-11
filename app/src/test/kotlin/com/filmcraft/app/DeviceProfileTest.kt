package com.filmcraft.app

import com.filmcraft.app.device.DeviceProfile
import com.filmcraft.app.device.DeviceProfile.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceProfileTest {
    @Test fun tiersByMemoryAndPerformanceClass() {
        assertEquals(Tier.HIGH, DeviceProfile.classify(12_000, false, 35).tier) // flagship
        assertEquals(Tier.HIGH, DeviceProfile.classify(6_000, false, 33).tier)  // declares class 13
        assertEquals(Tier.MID, DeviceProfile.classify(6_000, false, 0).tier)
        assertEquals(Tier.MID, DeviceProfile.classify(4_000, false, 0).tier)
        assertEquals(Tier.LOW, DeviceProfile.classify(3_000, false, 0).tier)
        assertEquals(Tier.LOW, DeviceProfile.classify(8_000, true, 0).tier)    // Android Go
    }

    @Test fun commonStillSizesFitTheirTier() {
        assertTrue(4080L * 3060 <= DeviceProfile.classify(12_000, false, 0).maxStillPixels)
        assertTrue(4000L * 3000 <= DeviceProfile.classify(6_000, false, 0).maxStillPixels)
        assertTrue(3264L * 2448 <= DeviceProfile.classify(3_000, false, 0).maxStillPixels)
        // A 50 MP output is never processed whole, even on the top tier.
        assertTrue(8160L * 6120 > DeviceProfile.classify(16_000, false, 35).maxStillPixels)
        assertFalse(DeviceProfile.classify(3_000, false, 0).hdrAllowed)
    }
}
