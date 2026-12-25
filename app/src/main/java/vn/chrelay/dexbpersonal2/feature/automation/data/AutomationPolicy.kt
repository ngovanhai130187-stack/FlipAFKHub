package vn.chrelay.dexbpersonal2.feature.automation.data

import vn.chrelay.dexbpersonal2.core.database.AutomationRuleEntity
import vn.chrelay.dexbpersonal2.core.model.AutomationActionType
import vn.chrelay.dexbpersonal2.core.model.AutomationTriggerType

/** Phần quyết định của Tự động hóa, tách khỏi Android để kiểm thử được. */
object AutomationPolicy {

    sealed interface AutoStart {
        data object Skip : AutoStart

        /** [ruleId] là `null` khi DeX mở theo công tắc chung hoặc hồ sơ màn hình, không theo quy tắc riêng. */
        data class Start(val delaySeconds: Int, val ruleId: Long?) : AutoStart
    }

    /** Các cặp sự kiện và hành động mà Pixdesk thật sự thực hiện. */
    val creatableRules = listOf(
        AutomationTriggerType.ON_EXTERNAL_DISPLAY_CONNECTED to AutomationActionType.START_ONEUI_DESKTOP,
        AutomationTriggerType.ON_DEX_VERIFIED_ACTIVE to AutomationActionType.TURN_OFF_PHONE_SCREEN
    )

    /** Trả màn hình về mặc định và đồng bộ bàn phím ảo luôn chạy, nên không hiện như quy tắc bật/tắt được. */
    fun isUserRule(rule: AutomationRuleEntity): Boolean =
        rule.actionType == AutomationActionType.START_ONEUI_DESKTOP.storageKey ||
            rule.actionType == AutomationActionType.TURN_OFF_PHONE_SCREEN.storageKey

    fun isAutoStartRule(rule: AutomationRuleEntity): Boolean =
        rule.triggerType == AutomationTriggerType.ON_EXTERNAL_DISPLAY_CONNECTED.storageKey &&
            rule.actionType == AutomationActionType.START_ONEUI_DESKTOP.storageKey

    fun matchesDisplay(rule: AutomationRuleEntity, displayKey: String): Boolean =
        rule.targetDisplayKey == ANY_DISPLAY || rule.targetDisplayKey == displayKey

    fun decideAutoStart(
        enabledRules: List<AutomationRuleEntity>,
        displayKey: String,
        autoOpenEnabled: Boolean,
        profileAutoLaunch: Boolean
    ): AutoStart {
        val startRules = enabledRules.filter(::isAutoStartRule)
        val match = startRules.filter { matchesDisplay(it, displayKey) }.minByOrNull { it.delaySeconds }
        return when {
            autoOpenEnabled && match != null -> AutoStart.Start(match.delaySeconds, match.id)
            // Công tắc vừa bật nhưng quy tắc chưa kịp đồng bộ.
            autoOpenEnabled && startRules.isEmpty() -> AutoStart.Start(0, null)
            profileAutoLaunch -> AutoStart.Start(0, null)
            else -> AutoStart.Skip
        }
    }

    /** Các quy tắc tắt màn hình điện thoại cần chạy sau khi DeX đã lên trên [displayKey]. */
    fun phoneScreenOffRules(enabledRules: List<AutomationRuleEntity>, displayKey: String): List<AutomationRuleEntity> =
        enabledRules
            .filter {
                it.actionType == AutomationActionType.TURN_OFF_PHONE_SCREEN.storageKey &&
                    it.triggerType in PHONE_OFF_TRIGGERS &&
                    matchesDisplay(it, displayKey)
            }
            .sortedBy { it.delaySeconds }

    const val ANY_DISPLAY = "*"

    private val PHONE_OFF_TRIGGERS = setOf(
        AutomationTriggerType.ON_DEX_VERIFIED_ACTIVE.storageKey,
        AutomationTriggerType.ON_EXTERNAL_DISPLAY_CONNECTED.storageKey
    )
}
