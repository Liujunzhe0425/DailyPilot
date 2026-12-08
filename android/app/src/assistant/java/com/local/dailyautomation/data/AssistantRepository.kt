package com.local.dailyautomation.data

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import java.time.LocalDate
import java.time.ZoneId
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

class AssistantRepository(
    private val context: Context,
    private val database: AssistantDatabase = AssistantDatabase.get(context),
) {
    private val screenshotDirectory = File(context.filesDir, SCREENSHOT_DIRECTORY).apply { mkdirs() }

    fun observeConfig(): Flow<AppConfigEntity?> = database.appConfigDao().observe()

    suspend fun getConfig(): AppConfigEntity? = database.appConfigDao().get()

    fun observeModules(): Flow<List<ModuleConfigEntity>> = database.moduleConfigDao().observeAll()

    suspend fun getModules(): List<ModuleConfigEntity> = database.moduleConfigDao().getAll()

    suspend fun setModuleEnabled(moduleId: String, enabled: Boolean) {
        check(database.moduleConfigDao().setEnabled(moduleId, enabled) == 1) { "Unknown module: $moduleId" }
    }

    suspend fun saveConfig(config: AppConfigEntity) = database.appConfigDao().upsert(config)
    suspend fun setRepeatEnabled(enabled: Boolean) = database.appConfigDao().setRepeatEnabled(enabled)
    suspend fun setRepeatMinutes(minutes: Int) = database.appConfigDao().setRepeatMinutes(minutes)

    suspend fun saveModuleOrder(ids: List<String>) = database.withTransaction {
        require(ids.distinct().size == ids.size) { "Module order contains duplicate IDs" }
        val current = database.moduleConfigDao().getAll().associateBy(ModuleConfigEntity::moduleId)
        require(ids.toSet() == current.keys) { "Module order must contain every configured module exactly once" }
        database.moduleConfigDao().upsertAll(ids.mapIndexed { index, id -> current.getValue(id).copy(sortOrder = index) })
    }

    suspend fun seedModules(modules: List<ModuleConfigEntity>) = database.moduleConfigDao().upsertAll(modules)

    suspend fun createCycle(
        cycleId: String,
        scheduledAt: Long = System.currentTimeMillis(),
        state: String = "SCHEDULED",
    ): Boolean = database.cycleDao().insert(
        CycleEntity(cycleId, scheduledAt, null, null, state),
    ) != -1L

    suspend fun getCycle(cycleId: String): CycleEntity? = database.cycleDao().get(cycleId)

    private fun dayBounds(date: LocalDate): Pair<Long, Long> {
        val zone = ZoneId.systemDefault()
        return date.atStartOfDay(zone).toInstant().toEpochMilli() to
            date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    }

    fun observePromptAllowed(id: String): Flow<Boolean> {
        val (start, end) = dayBounds(LocalDate.parse(id))
        return combine(database.cycleDao().observePromptAllowed(id), database.moduleRunDao().observeUnfinished(start, end)) {
            allowed, remaining -> allowed && remaining.isNotEmpty()
        }.distinctUntilChanged()
    }

    suspend fun waitingForUnlock(): List<CycleEntity> = database.cycleDao().waitingForUnlock()

    suspend fun deferCycle(id: String, now: Long) = database.cycleDao().defer(id, now)
    suspend fun repeatDue(id: String, anchor: Long) = database.cycleDao().repeatDue(id, anchor) == 1
    suspend fun rearmCycle(id: String, now: Long) = database.cycleDao().rearm(id, now)

    suspend fun restoreInterruptedPrompt(id: String, now: Long) {
        val cycle = getCycle(id) ?: return
        if (cycle.state == "AWAITING_DECISION") {
            val timeout = com.local.dailyautomation.decision.DecisionOverlayService.DECISION_TIMEOUT_MILLIS
            deferCycle(id, minOf(now, (cycle.decisionShownAt ?: now) + timeout))
        }
        else if (cycle.state == "RUNNING" && cycle.reminderAnchor != null) rearmCycle(id, now)
    }

    private suspend fun remainingModules(day: LocalDate): List<String> {
        val (start, end) = dayBounds(day)
        return database.moduleRunDao().unfinishedEnabled(start, end)
    }

    suspend fun enabledModulesCompletedToday(): Boolean = remainingModules(LocalDate.now()).isEmpty()

    suspend fun finishCycleIfComplete(id: String): Boolean = database.withTransaction {
        val day = LocalDate.now()
        val cycle = getCycle(id) ?: return@withTransaction false
        if (id != day.toString() || cycle.state == "EXPIRED") return@withTransaction false
        if (cycle.state == "COMPLETED") return@withTransaction true
        if (remainingModules(day).isNotEmpty()) return@withTransaction false
        markDecision(id, "ALL_COMPLETED", "COMPLETED")
        true
    }

    suspend fun claimScheduledModules(id: String): List<String> = database.withTransaction {
        val day = LocalDate.now()
        val cycle = getCycle(id) ?: return@withTransaction emptyList()
        val config = getConfig() ?: return@withTransaction emptyList()
        if (id != day.toString() || cycle.state != "AWAITING_DECISION" || !config.automationEnabled ||
            cycle.reminderAnchor != null && !config.repeatReminders) return@withTransaction emptyList()
        val remaining = remainingModules(day)
        if (remaining.isEmpty()) markDecision(id, "ALL_COMPLETED", "COMPLETED")
        else markDecision(id, "RUN_NOW", "RUNNING")
        remaining
    }

    suspend fun restoreFailedStart(id: String) {
        database.cycleDao().transition(id, "RUNNING", "AWAITING_DECISION", null)
    }

    suspend fun claimDecisionOverlay(cycleId: String, shownAt: Long = System.currentTimeMillis()): Boolean =
        database.cycleDao().claimDecisionOverlay(cycleId, shownAt) == 1

    suspend fun markDecision(
        cycleId: String,
        decision: String,
        state: String = "RUNNING",
    ) {
        check(database.cycleDao().markDecision(cycleId, decision, state) == 1) {
            "Unknown cycle: $cycleId"
        }
    }

    suspend fun upsertRun(run: RunEntity) = database.runDao().upsert(run)

    suspend fun heartbeat(runId: String, at: Long) {
        check(database.runDao().heartbeat(runId, at) == 1) { "Unknown run: $runId" }
    }

    suspend fun finishRun(runId: String, state: String, finishedAt: Long) {
        check(database.runDao().finish(runId, state, finishedAt) == 1) { "Unknown run: $runId" }
    }

    suspend fun latestActiveRun(): RunEntity? = database.runDao().latestActive()

    suspend fun allRuns(): List<RunEntity> = database.runDao().getAll()

    suspend fun getRun(id: String): RunEntity? = database.runDao().get(id)

    suspend fun runsStartedSince(since: Long): List<RunEntity> = database.runDao().startedSince(since)

    suspend fun moduleRuns(runId: String): List<ModuleRunEntity> = database.moduleRunDao().forRun(runId)

    suspend fun recordModuleResult(result: ModuleRunEntity) = database.moduleRunDao().upsert(result)

    suspend fun recordFailureScreenshot(screenshot: FailureScreenshotEntity) {
        require(isPrivateScreenshot(File(screenshot.path))) { "Screenshot must stay in app-private storage" }
        database.failureScreenshotDao().upsert(screenshot)
    }

    fun newFailureScreenshotFile(runId: String, moduleId: String): File {
        val safeRun = runId.replace(UNSAFE_FILE_CHARS, "_")
        val safeModule = moduleId.replace(UNSAFE_FILE_CHARS, "_")
        return File(screenshotDirectory, "${safeRun}_${safeModule}_${UUID.randomUUID()}.png")
    }

    suspend fun deleteExpired(now: Long): RetentionResult = database.withTransaction {
        val screenshotCutoff = now - SCREENSHOT_RETENTION_MILLIS
        val expiredScreenshots = database.failureScreenshotDao().olderThan(screenshotCutoff)
        expiredScreenshots.forEach { record ->
            File(record.path).takeIf(::isPrivateScreenshot)?.delete()
        }
        val screenshotsDeleted = database.failureScreenshotDao().deleteOlderThan(screenshotCutoff)
        val runsDeleted = database.runDao().deleteStartedBefore(now - LOG_RETENTION_MILLIS)
        RetentionResult(runsDeleted, screenshotsDeleted)
    }

    private fun isPrivateScreenshot(file: File): Boolean = runCatching {
        file.canonicalPath.startsWith(screenshotDirectory.canonicalPath + File.separator)
    }.getOrDefault(false)

    data class RetentionResult(val runsDeleted: Int, val screenshotsDeleted: Int)

    companion object {
        const val SCREENSHOT_DIRECTORY = "failure-screenshots"
        val LOG_RETENTION_MILLIS: Long = TimeUnit.DAYS.toMillis(30)
        val SCREENSHOT_RETENTION_MILLIS: Long = TimeUnit.DAYS.toMillis(7)
        private val UNSAFE_FILE_CHARS = Regex("[^A-Za-z0-9._-]")
    }
}
