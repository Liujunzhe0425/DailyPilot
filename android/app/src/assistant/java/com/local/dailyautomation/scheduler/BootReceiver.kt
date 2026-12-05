package com.local.dailyautomation.scheduler

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.local.dailyautomation.data.AssistantRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, ACTION_QUICK_BOOT)) return
        reschedule(context)
    }

    private fun reschedule(context: Context) {
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val repo = AssistantRepository(context)
                repo.restoreInterruptedPrompt(java.time.LocalDate.now().toString(), System.currentTimeMillis())
                repo.getConfig()?.let { DailyAlarmScheduler(context).scheduleNext(it) }
                com.local.dailyautomation.unlock.UnlockGate(context, repo).resumeWaitingCycles()
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_QUICK_BOOT = "android.intent.action.QUICKBOOT_POWERON"
    }
}
