package com.local.dailyautomation.decision

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import com.local.dailyautomation.data.AppConfigEntity
import com.local.dailyautomation.data.AssistantRepository
import com.local.dailyautomation.data.ModuleRunEntity
import com.local.dailyautomation.data.RunEntity
import com.local.dailyautomation.scheduler.DailyAlarmScheduler
import com.local.dailyautomation.unlock.UnlockGate
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.time.LocalDate

/** Exercises the real overlay and AlarmManager only in a separate, opt-in test installation. */
class DecisionReminderDeviceTest {
    @Test fun deferredPromptRepeatsAndVerifiedResultsDismissIt(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext
        assumeTrue(app.packageName.endsWith(".remindertest") &&
            InstrumentationRegistry.getArguments().getString("liveReminders") == "true")
        val ui = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        val repo = AssistantRepository(app)
        val id = LocalDate.now().toString()
        val scheduler = DailyAlarmScheduler(app)
        repo.saveConfig(AppConfigEntity(automationEnabled = true, runMinuteOfDay = 870, failureScreenshotsEnabled = false,
            repeatReminders = true, repeatMinutes = 1))
        val modules = repo.getModules().filter { it.enabled }
        assertTrue("A fresh test installation needs enabled modules", modules.size >= 2)
        assertTrue("Use a fresh isolated test installation", repo.createCycle(id, state = "WAITING_UNLOCK"))
        fun buttons(): List<AccessibilityNodeInfo> {
            val result = mutableListOf<AccessibilityNodeInfo>()
            fun visit(node: AccessibilityNodeInfo) {
                if (node.className == "android.widget.Button" && node.isVisibleToUser) result += node
                else for (i in 0 until node.childCount) node.getChild(i)?.let(::visit)
            }
            ui.windows.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM }
                .mapNotNull { it.root }.filter { it.packageName == app.packageName }.forEach(::visit)
            return result
        }
        suspend fun waitState(state: String, ms: Long) = withTimeout(ms) {
            while (repo.getCycle(id)?.state != state) delay(100)
        }
        suspend fun promptButtons() = withTimeout(8_000) {
            var found = buttons()
            while (found.size < 2) { delay(120); found = buttons() }
            assertEquals(setOf("运行", "稍后运行"), found.map { it.text.toString() }.toSet())
            val bounds = found.map { Rect().also(it::getBoundsInScreen) }
            assertTrue(kotlin.math.abs(bounds[0].width() - bounds[1].width()) <= 1)
            assertEquals(bounds[0].height(), bounds[1].height())
            found
        }
        suspend fun complete(module: String) {
            val now = System.currentTimeMillis()
            repo.upsertRun(RunEntity(module, null, "RUN_ONE_MANUAL", "COMPLETED", now, now, now, null))
            repo.recordModuleResult(ModuleRunEntity(module, module, "SUCCEEDED", now, now, 0, null))
        }

        modules.dropLast(1).forEach { complete(it.moduleId) }
        UnlockGate(app, repo).onScheduledCycle(id)
        promptButtons()
        waitState("WAITING_REPEAT", 20_000) // countdown expires
        val deferredAt = SystemClock.elapsedRealtime()
        waitState("AWAITING_DECISION", 85_000)
        assertTrue(SystemClock.elapsedRealtime() - deferredAt >= 58_000)
        val later = promptButtons().single { it.text == "稍后运行" }
        assertTrue(later.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        waitState("WAITING_REPEAT", 4_000)
        waitState("AWAITING_DECISION", 85_000)
        promptButtons()
        complete(modules.last().moduleId)
        scheduler.syncReminder()
        waitState("COMPLETED", 4_000)
        withTimeout(5_000) { while (buttons().isNotEmpty()) delay(150) }
        delay(63_000)
        assertEquals("COMPLETED", repo.getCycle(id)?.state)
        assertTrue(buttons().isEmpty())
    }
}
