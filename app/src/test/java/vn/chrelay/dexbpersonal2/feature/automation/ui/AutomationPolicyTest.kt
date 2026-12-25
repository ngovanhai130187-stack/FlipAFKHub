package vn.chrelay.dexbpersonal2.feature.automation.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.chrelay.dexbpersonal2.core.database.AutomationRuleEntity
import vn.chrelay.dexbpersonal2.core.model.AutomationActionType
import vn.chrelay.dexbpersonal2.core.model.AutomationTriggerType
import vn.chrelay.dexbpersonal2.feature.automation.data.AutomationPolicy
import vn.chrelay.dexbpersonal2.feature.automation.data.AutomationPolicy.AutoStart

class AutomationPolicyTest {

    private fun rule(trigger: AutomationTriggerType, action: AutomationActionType, id: Long, key: String = "*", delay: Int = 0) =
        AutomationRuleEntity(
            id = id, name = "r", triggerType = trigger.storageKey, targetDisplayKey = key,
            actionType = action.storageKey, delaySeconds = delay, enabled = true
        )

    private fun startRule(id: Long, key: String = "*", delay: Int = 0) =
        rule(AutomationTriggerType.ON_EXTERNAL_DISPLAY_CONNECTED, AutomationActionType.START_ONEUI_DESKTOP, id, key, delay)

    @Test
    fun autoStartFollowsSwitchRuleAndProfile() {
        val rules = listOf(startRule(1, delay = 3), startRule(2, key = "dell", delay = 1))
        assertEquals(AutoStart.Start(1, 2), AutomationPolicy.decideAutoStart(rules, "dell", true, false))
        assertEquals(AutoStart.Start(3, 1), AutomationPolicy.decideAutoStart(rules, "tv", true, false))
        assertEquals(AutoStart.Skip, AutomationPolicy.decideAutoStart(rules, "tv", false, false))
        assertEquals(AutoStart.Start(0, null), AutomationPolicy.decideAutoStart(emptyList(), "tv", false, true))
        assertEquals(AutoStart.Skip, AutomationPolicy.decideAutoStart(listOf(startRule(2, key = "dell")), "tv", true, false))
    }

    @Test
    fun phoneScreenOffRulesMatchDisplayInDelayOrder() {
        val off = AutomationActionType.TURN_OFF_PHONE_SCREEN
        val active = AutomationTriggerType.ON_DEX_VERIFIED_ACTIVE
        val rules = listOf(rule(active, off, 1, delay = 5), rule(active, off, 2, delay = 1), rule(active, off, 3, key = "tv"), startRule(4))
        assertEquals(listOf(2L, 1L), AutomationPolicy.phoneScreenOffRules(rules, "dell").map { it.id })
        assertTrue(AutomationPolicy.isUserRule(rules.first()))
    }
}
