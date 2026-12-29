package vn.chrelay.dexbpersonal2.core.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.chrelay.dexbpersonal2.core.ipc.PhonePanelPolicy.Action

class PhonePanelPolicyTest {
    private val policy = PhonePanelPolicy(idleMs = 8_000L).apply { start(0L) }

    @Test
    fun panelStaysOnWhileThePhoneIsUsed() {
        assertEquals(Action.NONE, policy.onTick(7_000L))
        assertEquals(Action.NONE, policy.onActivity(7_500L))
        assertEquals(Action.NONE, policy.onTick(15_000L))
        assertEquals(Action.TURN_OFF, policy.onTick(15_500L))
        assertEquals(Action.NONE, policy.onTick(16_500L))
    }

    @Test
    fun anyUseTurnsThePanelBackOn() {
        policy.onTick(8_000L)
        assertEquals("nhiễu lúc vừa tắt", Action.NONE, policy.onActivity(8_100L, touch = true))
        assertTrue(policy.panelOff)
        assertEquals(Action.TURN_ON, policy.onActivity(9_000L, touch = true))
        assertFalse(policy.panelOff)
        policy.onTick(17_000L)
        assertEquals("nút nguồn không bao giờ bị bỏ qua", Action.TURN_ON, policy.onActivity(17_001L))
    }

    @Test
    fun powerButtonTurnsThePanelOffAtOnce() {
        assertTrue(policy.turnOffNow(100L))
        assertFalse(policy.turnOffNow(200L))
        policy.onTurnOffFailed(300L)
        assertFalse(policy.panelOff)
        assertEquals(Action.NONE, policy.onTick(8_200L))
    }

    @Test
    fun findsPowerButtonTouchscreenAndHinge() {
        val nodes = PhoneInputNode.parse(DUMP)
        assertEquals(
            listOf(
                PhoneInputNode("/dev/input/event0", touch = false, power = true, fold = false, volume = true),
                PhoneInputNode("/dev/input/event3", touch = false, power = false, fold = true),
                PhoneInputNode("/dev/input/event5", touch = true, power = false, fold = false)
            ),
            nodes
        )
    }

    private companion object {
        val DUMP = """
add device 1: /dev/input/event7
  name:     "sec_e-pen"
  events:
    KEY (0001): BTN_TOOL_PEN
  input props:
    <none>
add device 2: /dev/input/event0
  name:     "gpio_keys"
  events:
    KEY (0001): KEY_VOLUMEDOWN        KEY_POWER
  input props:
    <none>
add device 3: /dev/input/event3
  name:     "hall_ic"
  events:
    SW  (0005): SW_LID
  input props:
    <none>
add device 4: /dev/input/event5
  name:     "sec_touchscreen"
  events:
    KEY (0001): BTN_TOUCH
    ABS (0003): ABS_MT_SLOT           : value 0, min 0, max 9, fuzz 0, flat 0, resolution 0
                ABS_MT_POSITION_X     : value 0, min 0, max 4095, fuzz 0, flat 0, resolution 0
  input props:
    INPUT_PROP_DIRECT
could not get driver version for /dev/input/mice, Not a typewriter
""".trimIndent()
    }
}
