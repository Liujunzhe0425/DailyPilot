package com.local.dailyautomation.ui

import android.app.TimePickerDialog
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.local.dailyautomation.data.AppConfigEntity
import com.local.dailyautomation.data.AssistantRepository
import com.local.dailyautomation.permissions.PermissionNavigator
import com.local.dailyautomation.permissions.PermissionKind
import com.local.dailyautomation.scheduler.DailyAlarmScheduler
import kotlinx.coroutines.launch
import org.autojs.autojs6.databinding.ActivitySettingsBinding

class SettingsActivity : AppCompatActivity() {
    private val repository by lazy { AssistantRepository(this) }

    private suspend fun updateReminders() {
        val day = java.time.LocalDate.now().toString()
        val cycle = repository.getCycle(day)
        if (cycle?.reminderAnchor != null && cycle.state in setOf("WAITING_UNLOCK", "AWAITING_DECISION")) {
            repository.rearmCycle(day, cycle.reminderAnchor)
        }
        DailyAlarmScheduler(this).syncReminder()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        lifecycleScope.launch {
            val config = repository.getConfig() ?: AppConfigEntity(automationEnabled = false, runMinuteOfDay = 480, failureScreenshotsEnabled = true)
            binding.repeatReminders.isChecked = config.repeatReminders
            binding.repeatInterval.isEnabled = config.repeatReminders
            fun showInterval(minutes: Int) { binding.repeatInterval.text = "提醒间隔：${minutes} 分钟" }
            showInterval(config.repeatMinutes)
            binding.repeatReminders.setOnCheckedChangeListener { _, enabled ->
                binding.repeatInterval.isEnabled = enabled
                lifecycleScope.launch {
                    repository.setRepeatEnabled(enabled)
                    updateReminders()
                }
            }
            binding.repeatInterval.setOnClickListener {
                lifecycleScope.launch {
                    val input = android.widget.EditText(this@SettingsActivity).apply {
                        inputType = android.text.InputType.TYPE_CLASS_NUMBER
                        setSingleLine()
                        setText((repository.getConfig() ?: config).repeatMinutes.toString())
                        selectAll()
                    }
                    val dialog = androidx.appcompat.app.AlertDialog.Builder(this@SettingsActivity)
                        .setTitle("提醒间隔（1～1439 分钟）").setView(input)
                        .setPositiveButton("保存", null).setNegativeButton("取消", null).show()
                    dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                        val minutes = input.text.toString().toIntOrNull()
                        if (minutes == null || minutes !in 1..1439) input.error = "请输入 1～1439 的整数"
                        else {
                            lifecycleScope.launch {
                                repository.setRepeatMinutes(minutes)
                                updateReminders()
                                showInterval(minutes)
                            }
                            dialog.dismiss()
                        }
                    }
                }
            }
            binding.failureScreenshots.isChecked = config.failureScreenshotsEnabled
            binding.scheduleTime.text = "%02d:%02d".format(config.runMinuteOfDay / 60, config.runMinuteOfDay % 60)
            binding.failureScreenshots.setOnCheckedChangeListener { _, checked -> lifecycleScope.launch { repository.saveConfig((repository.getConfig() ?: config).copy(failureScreenshotsEnabled = checked)) } }
            binding.scheduleTime.setOnClickListener {
                TimePickerDialog(this@SettingsActivity, { _, hour, minute -> lifecycleScope.launch {
                    val updated = (repository.getConfig() ?: config).copy(runMinuteOfDay = hour * 60 + minute)
                    repository.saveConfig(updated); DailyAlarmScheduler(this@SettingsActivity).scheduleNext(updated); recreate()
                } }, config.runMinuteOfDay / 60, config.runMinuteOfDay % 60, true).show()
            }
        }
        binding.permissionAccessibility.setOnClickListener { PermissionNavigator(this).open(PermissionKind.ACCESSIBILITY) }
        binding.permissionOverlay.setOnClickListener { PermissionNavigator(this).open(PermissionKind.OVERLAY) }
        binding.permissionExactAlarm.setOnClickListener { PermissionNavigator(this).open(PermissionKind.EXACT_ALARM) }
        binding.permissionBattery.setOnClickListener { PermissionNavigator(this).open(PermissionKind.BATTERY_UNRESTRICTED) }
        binding.permissionAutostart.setOnClickListener { PermissionNavigator(this).open(PermissionKind.XIAOMI_AUTOSTART) }
        binding.cleanup.setOnClickListener { lifecycleScope.launch { repository.deleteExpired(Long.MAX_VALUE) } }
    }
}
