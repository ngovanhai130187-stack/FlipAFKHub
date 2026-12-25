package vn.chrelay.dexbpersonal2.feature.automation.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import vn.chrelay.dexbpersonal2.core.designsystem.LocalDexbSemantics
import vn.chrelay.dexbpersonal2.core.designsystem.OneUiSectionCard
import vn.chrelay.dexbpersonal2.core.designsystem.StatusPill
import vn.chrelay.dexbpersonal2.core.designsystem.StatusTone
import vn.chrelay.dexbpersonal2.core.model.AutomationActionType
import vn.chrelay.dexbpersonal2.core.model.AutomationTriggerType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutomationScreen(
    viewModel: AutomationViewModel,
    modifier: Modifier = Modifier
) {
    val ui by viewModel.uiState.collectAsState()
    val sem = LocalDexbSemantics.current

    var ruleName by remember { mutableStateOf("") }
    var selectedTrigger by remember { mutableStateOf(AutomationTriggerType.ON_EXTERNAL_DISPLAY_CONNECTED) }
    var selectedAction by remember { mutableStateOf(AutomationActionType.START_ONEUI_DESKTOP) }
    var delaySecInput by remember { mutableStateOf("1") }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "auto_rules_list") {
            OneUiSectionCard(
                title = "Trung tâm Tự động hóa (Module F)",
                subtitle = "Quy tắc lưu bền vững trong Room và chạy qua DisplayMonitorService",
                trailing = {
                    StatusPill(
                        label = "${ui.enabledCount}/${ui.rules.size} bật",
                        tone = if (ui.enabledCount > 0) StatusTone.VERIFIED else StatusTone.NEUTRAL
                    )
                }
            ) {
                if (!ui.feedbackMessage.isNullOrBlank()) {
                    Surface(color = sem.infoContainer, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(ui.feedbackMessage.orEmpty(), color = sem.infoContent, fontSize = 12.sp, modifier = Modifier.padding(12.dp))
                    }
                }

                val fmt = SimpleDateFormat("HH:mm · dd/MM", Locale.getDefault())
                ui.rules.forEach { rule ->
                    val trig = AutomationTriggerType.fromKey(rule.triggerType)
                    val act = AutomationActionType.fromKey(rule.actionType)
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(rule.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${trig.labelVi} → ${act.labelVi}",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    val lastText = if (rule.lastTriggeredMs > 0L) {
                                        "Chạy gần nhất: ${fmt.format(Date(rule.lastTriggeredMs))}"
                                    } else {
                                        "Chưa kích hoạt · Trễ ${rule.delaySeconds}s"
                                    }
                                    Text(lastText, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(
                                    checked = rule.enabled,
                                    onCheckedChange = { viewModel.toggleRule(rule.id, it) }
                                )
                                IconButton(onClick = { viewModel.deleteRule(rule.id) }) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Xóa quy tắc", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "auto_add_rule") {
            OneUiSectionCard(
                title = "Tạo quy tắc tự động mới",
                subtitle = "Chọn sự kiện hệ thống thật và hành động tương ứng"
            ) {
                OutlinedTextField(
                    value = ruleName,
                    onValueChange = { ruleName = it },
                    label = { Text("Tên quy tắc (tùy chọn)") },
                    placeholder = { Text("VD: Cắm màn hình Dell tự mở DeX") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Khi xảy ra sự kiện:", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AutomationTriggerType.entries.forEach { trigger ->
                        FilterChip(
                            selected = selectedTrigger == trigger,
                            onClick = { selectedTrigger = trigger },
                            label = { Text(trigger.labelVi, fontSize = 12.sp) }
                        )
                    }
                }

                Text("Thực hiện hành động:", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AutomationActionType.entries.forEach { action ->
                        FilterChip(
                            selected = selectedAction == action,
                            onClick = { selectedAction = action },
                            label = { Text(action.labelVi, fontSize = 12.sp) }
                        )
                    }
                }

                OutlinedTextField(
                    value = delaySecInput,
                    onValueChange = { delaySecInput = it.filter(Char::isDigit).take(2) },
                    label = { Text("Độ trễ trước khi chạy (giây)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Button(
                    onClick = {
                        viewModel.addRule(
                            name = ruleName,
                            trigger = selectedTrigger,
                            action = selectedAction,
                            delaySeconds = delaySecInput.toIntOrNull() ?: 0
                        )
                        ruleName = ""
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Outlined.Add, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Lưu quy tắc mới")
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}
