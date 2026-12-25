package com.flipafk.hub.data

import com.flipafk.hub.model.PixdeskSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class SystemAutoRotateTest {

    @Test
    fun systemAutoRotateOn_followsSensorAndDropsManualAngle() {
        val s = SystemAutoRotate.mirror(
            PixdeskSettings(coverAutoRotateEnabled = false, coverRotationDegrees = 90), systemAutoRotate = true
        )
        assertEquals(CoverRotationPolicy(autoSensor = true, manualDegrees = 0), SystemAutoRotate.policyOf(s))
        assertEquals(0, s.coverRotationDegrees)
    }

    @Test
    fun systemRotationLocked_keepsChosenAngleAndIgnoresSensor() {
        val s = SystemAutoRotate.mirror(
            PixdeskSettings(coverAutoRotateEnabled = true, coverRotationDegrees = 270), systemAutoRotate = false
        )
        assertEquals(CoverRotationPolicy(autoSensor = false, manualDegrees = 270), SystemAutoRotate.policyOf(s))
    }

    @Test
    fun remainingRotation_neverRotatesTwiceWhenSystemAlreadyRotated() {
        assertEquals(0, SystemAutoRotate.remainingRotation(90, 90))
        assertEquals(270, SystemAutoRotate.remainingRotation(0, 90))
        assertEquals(180, SystemAutoRotate.remainingRotation(90, 270))
    }
}
