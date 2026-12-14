package com.everydayta.app

import android.app.NotificationManager
import android.os.Bundle
import android.content.Intent
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** A short-lived, separate task. Notification → score → next score → Android launcher.
 * It never navigates to the full EveryDayTa UI or adds a screen to its back stack.
 */
class QuickEntryActivity : FragmentActivity() {
    private val groupId by lazy { intent.getLongExtra(QuickCheckIn.EXTRA_GROUP, -1L) }
    private val slotId by lazy { intent.getStringExtra(QuickCheckIn.EXTRA_SLOT) }
    private val trackerId by lazy { intent.getLongExtra(QuickCheckIn.EXTRA_TRACKER, -1L) }
    private val requestedDay by lazy { intent.getStringExtra(QuickCheckIn.EXTRA_DAY) }
    private val requestedDailySlot by lazy { intent.getIntExtra(QuickCheckIn.EXTRA_DAILY_SLOT,-1).takeIf { it>=0 } }
    private val isDemo by lazy { intent.getBooleanExtra(QuickCheckIn.EXTRA_DEMO, false) }
    private val isGroupDemo by lazy { DemoCheckIn.isGroupDemo(intent) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setAppLockedContent {
            EveryDayTaTheme {
                var state by remember { mutableStateOf<QuickEntryState?>(null) }
                var error by remember { mutableStateOf<String?>(null) }
                var saving by remember { mutableStateOf(false) }
                var completed by remember { mutableIntStateOf(0) }
                var initialCount by remember { mutableIntStateOf(0) }

                fun refresh() {
                    lifecycleScope.launch {
                        val loaded = if (isGroupDemo) {
                            DemoCheckIn.groupState(this@QuickEntryActivity, intent)?.let { step ->
                                initialCount = DemoCheckIn.demoGroup.size
                                completed = step.step
                                QuickEntryState("Test 10:00 group · nothing saved", listOf(step.tracker))
                            }
                        } else if (isDemo) {
                            if (DemoCheckIn.isValidRequest(intent))
                                QuickEntryState("Test check-in · nothing saved",
                                    listOfNotNull(DemoCheckIn.trackerFor(trackerId)))
                            else null
                        } else withContext(Dispatchers.IO) {
                            Store(this@QuickEntryActivity).use { db ->
                                QuickCheckIn.current(db, groupId, slotId, trackerId, requestedDay, requestedDailySlot)
                            }
                        }
                        if (loaded == null || loaded.items.isEmpty()) {
                            val hasPendingMeasure = if(!isDemo && !isGroupDemo && groupId>=0)
                                withContext(Dispatchers.IO) { Store(this@QuickEntryActivity).use { db ->
                                    db.groupMeasurePending(groupId,slotId).isNotEmpty()
                                }} else false
                            if(hasPendingMeasure){
                                startActivity(Intent(this@QuickEntryActivity,MeasureQuickEntryActivity::class.java)
                                    .putExtra(MeasureQuickEntryActivity.GROUP_ID,groupId)
                                    .putExtra(MeasureQuickEntryActivity.SLOT_ID,slotId)
                                    .putExtra(MeasureQuickEntryActivity.DAY,AppDay.now().toString())
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                            }
                            finishAndRemoveTask()
                        } else {
                            if (initialCount == 0) initialCount = loaded.items.size
                            state = loaded
                        }
                    }
                }
                LaunchedEffect(groupId, slotId, trackerId, requestedDay) { refresh() }
                BackHandler { finishAndRemoveTask() }

                val currentItem = state?.items?.firstOrNull()
                val current = currentItem?.tracker
                Surface(Modifier.fillMaxSize(), color = DayStyle.canvas) {
                    Column(
                        Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 22.dp, vertical = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically) {
                            EveryDayTaHeading(Modifier.weight(1f), color = DayStyle.teal)
                            TextButton(onClick = { finishAndRemoveTask() }) { Text("Close") }
                        }
                        if (current == null) {
                            CircularProgressIndicator()
                        } else {
                            Text(state?.title.orEmpty(), style = MaterialTheme.typography.titleMedium,
                                color = DayStyle.subdued)
                            Text("${completed + 1} of ${initialCount.coerceAtLeast(completed + 1)}",
                                style = MaterialTheme.typography.labelLarge, color = DayStyle.subdued)
                            Text(current.name, style = MaterialTheme.typography.headlineLarge,
                                fontWeight = FontWeight.Bold, color = DayStyle.ink)
                            Text(if (currentItem?.occurrence != null) {
                                "${currentItem.occurrence.doseLabel} · ${currentItem.occurrence.time} · ${currentItem.occurrence.date}"
                            } else if (currentItem?.dailySlot != null) {
                                "${current.recordingTimes()[currentItem.dailySlot]} · entry ${currentItem.dailySlot+1} of ${current.recordingTimes().size}"
                            } else when (current.scaleType) {
                                ScaleSemantics.DONE_NOT_DONE -> "Did you complete it?"
                                ScaleSemantics.ZERO_TO_TEN -> "Choose a score from 0 to 10"
                                ScaleSemantics.LIKERT -> "How would you rate today?"
                                else -> "Choose a level"
                            }, style = MaterialTheme.typography.bodyLarge,
                                color = DayStyle.subdued)
                            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                val courseEvent = currentItem?.occurrence
                                if (courseEvent != null) {
                                    listOf(DoseStatus.TAKEN to "Taken", DoseStatus.NOT_TAKEN to "Not taken",
                                        DoseStatus.SKIPPED to "Skipped").forEach { (result, label) ->
                                        Button(onClick = {
                                            if (!saving) {
                                                saving = true
                                                error = null
                                                lifecycleScope.launch {
                                                    val saved = withContext(Dispatchers.IO) {
                                                        runCatching {
                                                            synchronized(QuickCheckIn) {
                                                                Store(this@QuickEntryActivity).use { db ->
                                                                    val fresh = QuickCheckIn.current(db, groupId, slotId,
                                                                        trackerId, requestedDay)
                                                                    val first = fresh?.items?.firstOrNull()
                                                                    require(first?.tracker?.id == current.id &&
                                                                        first?.occurrence == courseEvent) {
                                                                        "This scheduled entry has already changed."
                                                                    }
                                                                    db.withTransaction {
                                                                        val before = db.courseRecords(current.id)[OccurrenceKey(
                                                                            courseEvent.date, courseEvent.slot
                                                                        )]?.status
                                                                        db.recordCourseDose(current.id, courseEvent.date,
                                                                            courseEvent.slot, result)
                                                                        SyncCoordinator(this@QuickEntryActivity).enqueueCourseDose(
                                                                            db, current.id, courseEvent.date, courseEvent.slot,
                                                                            result, changed = before != result
                                                                        )
                                                                        QuickCheckIn.updateNotification(this@QuickEntryActivity,
                                                                            db, groupId, slotId, trackerId)
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                    saving = false
                                                    saved.onSuccess { completed++; refresh() }
                                                        .onFailure { error = it.message ?: "Unable to save"; refresh() }
                                                }
                                            }
                                        }, enabled = !saving,
                                            modifier = Modifier.fillMaxWidth().heightIn(min = 58.dp),
                                            shape = RoundedCornerShape(14.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = when(result) {
                                                    DoseStatus.TAKEN -> androidx.compose.ui.graphics.Color(0xFF238767)
                                                    DoseStatus.NOT_TAKEN -> androidx.compose.ui.graphics.Color(0xFFC85F62)
                                                    DoseStatus.SKIPPED -> androidx.compose.ui.graphics.Color(0xFFBD8C40)
                                                }
                                            )) { Text(label) }
                                    }
                                } else current.labels.indices.filterNot { it in current.retiredLabelIndices }.chunked(
                                    if (current.labels.size > 6) 4 else 1
                                ).forEach { row ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                        row.forEach { index ->
                                            val level = index + 1
                                            Button(
                                                modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                                                enabled = !saving,
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = androidx.compose.ui.graphics.Color(Palettes.color(current, level))
                                                ),
                                                shape = RoundedCornerShape(14.dp),
                                                onClick = {
                                                    if (!saving) {
                                                        if (isGroupDemo) {
                                                            val accepted = DemoCheckIn.advanceGroup(
                                                                this@QuickEntryActivity, intent, current.id, level, false)
                                                            if (accepted) {
                                                                ReminderNotifications.updateGroupQuickEntryTest(this@QuickEntryActivity)
                                                                refresh()
                                                            } else {
                                                                error = "Test session changed. Please start another test."
                                                            }
                                                        } else if (isDemo) {
                                                            ReminderNotifications.dismissQuickEntryTest(this@QuickEntryActivity)
                                                            android.widget.Toast.makeText(this@QuickEntryActivity,
                                                                "Test complete · nothing saved", android.widget.Toast.LENGTH_SHORT).show()
                                                            finishAndRemoveTask()
                                                        } else {
                                                        saving = true
                                                        error = null
                                                        lifecycleScope.launch {
                                                            val result = withContext(Dispatchers.IO) {
                                                                runCatching {
                                                                    synchronized(QuickCheckIn) {
                                                                        Store(this@QuickEntryActivity).use { db ->
                                                                        // Re-check today's due ownership before committing.
                                                                        val fresh = QuickCheckIn.current(db, groupId, slotId,
                                                                            trackerId, requestedDay, requestedDailySlot)
                                                                        require(fresh?.items?.firstOrNull()?.let { it.tracker.id == current.id &&
                                                                            it.occurrence == null && it.dailySlot == currentItem?.dailySlot } == true) {
                                                                            "This check-in has already changed."
                                                                        }
                                                                        db.withTransaction {
                                                                        if (currentItem?.dailySlot != null) {
                                                                            db.recordDailySlot(current.id,AppDay.now(),currentItem.dailySlot,level)
                                                                            current.timesOn(AppDay.now()).getOrNull(currentItem.dailySlot)?.let { time ->
                                                                                SyncCoordinator(this@QuickEntryActivity).enqueueDailyScoreAtTime(
                                                                                    db, current.id, AppDay.now(), time, level
                                                                                )
                                                                            }
                                                                        } else {
                                                                            db.score(current.id, AppDay.now(), level)
                                                                            SyncCoordinator(this@QuickEntryActivity).enqueueDailyScore(
                                                                                db, current.id, AppDay.now(), level
                                                                            )
                                                                        }
                                                                        QuickCheckIn.updateNotification(
                                                                            this@QuickEntryActivity, db, groupId, slotId, trackerId,
                                                                            currentItem?.dailySlot)
                                                                        }
                                                                        Scheduler.schedule(this@QuickEntryActivity)
                                                                        }
                                                                    }
                                                                }
                                                            }
                                                            saving = false
                                                            result.onSuccess { completed++; refresh() }
                                                                .onFailure { error = it.message ?: "Unable to save"; refresh() }
                                                        }
                                                        }
                                                    }
                                                }
                                            ) {
                                                Text(QuickEntryRules.display(current, level),
                                                    textAlign = TextAlign.Center,
                                                    color = if (androidx.compose.ui.graphics.Color(
                                                        Palettes.color(current, level)).luminance() < 0.45f)
                                                        androidx.compose.ui.graphics.Color.White
                                                    else androidx.compose.ui.graphics.Color.Black)
                                            }
                                        }
                                        repeat((if (current.labels.size > 6) 4 else 1) - row.size) {
                                            Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                            TextButton(onClick = { finishAndRemoveTask() }, modifier = Modifier.fillMaxWidth()) {
                                Text("Finish later")
                            }
                        }
                    }
                }
            }
        }
    }
}

internal data class QuickCheckInItem(val tracker: Tracker, val occurrence: ScheduledOccurrence? = null,
                                     val dailySlot: Int? = null)
internal data class QuickEntryState(
    val title: String,
    val pending: List<Tracker>,
    val items: List<QuickCheckInItem> = pending.map { QuickCheckInItem(it) }
)

/** Shared resolution for notification actions and the focused Activity; never trusts stale extras. */
object QuickCheckIn {
    const val EXTRA_GROUP = "quick_group"
    const val EXTRA_SLOT = "quick_slot"
    const val EXTRA_TRACKER = "quick_tracker"
    const val EXTRA_DAY = "quick_day"
    const val EXTRA_DAILY_SLOT = "quick_daily_slot"
    const val ACTION_INLINE = "com.everydayta.app.QUICK_INLINE"
    const val EXTRA_DEMO = "quick_demo"

    internal fun current(db: Store, groupId: Long, slotId: String?, trackerId: Long, day: String?, dailySlot: Int? = null): QuickEntryState? {
        // A notification sent yesterday must never be used to record today's score.
        if (day != AppDay.now().toString()) return null
        val groups = db.groups()
        val trackers = db.trackers()
        val scores = db.scoresOn(AppDay.now())
        if (groupId >= 0) {
            val group = groups.firstOrNull { it.id == groupId } ?: return null
            val slot = group.effectiveReminderSlots().firstOrNull { it.id == slotId } ?: return null
            val today = AppDay.now()
            val due = QuickEntryRules.pending(group, slot, groups, trackers, today, scores)
            val assignedCourses = trackers.filter { it.hasCourse && it.id in slot.trackerIds }
            val plans = assignedCourses.mapNotNull { t -> db.fixedCourse(t.id)?.let { t.id to it } }.toMap()
            val records = assignedCourses.associate { it.id to db.courseRecords(it.id) }
            val courseDue = groupCourseEntries(group, slot, groups, trackers, plans, records, today)
            val multiTrackers=trackers.filter { it.hasMultipleDailyTimes() && it.id in slot.trackerIds }
            val multiRecords=multiTrackers.associate { it.id to db.dailySlotScores(it.id) }
            val multiDue=groupDailySlotEntries(group,slot,groups,trackers,multiRecords,today)
            val items = slot.trackerIds.flatMap { id ->
                due.filter { it.id == id }.map { QuickCheckInItem(it) } +
                    courseDue.filter { it.tracker.id == id }.map { QuickCheckInItem(it.tracker, it.occurrence) } +
                    multiDue.filter { it.tracker.id == id }.map { QuickCheckInItem(it.tracker,dailySlot=it.slot) }
            }
            return QuickEntryState(if (slot.id == "legacy") group.name else "${group.name} · ${slot.name}", due, items)
        }
        val tracker=trackers.firstOrNull { it.id==trackerId }
        if (tracker?.selectionMode == SelectionMode.MULTIPLE) return null
        if (tracker?.hasMultipleDailyTimes()==true) {
            if (!tracker.reminder || tracker.paused || tracker.id in coveredIndividualTrackerIds(groups) ||
                !tracker.schedule.dueOn(AppDay.now())) return null
            val today=AppDay.now()
            val records=db.dailySlotScores(trackerId)
            val validSlots = tracker.recordingTimes().indices.filter { slot ->
                records[OccurrenceKey(today,slot)] == null && (dailySlot==null || slot==dailySlot)
            }
            return QuickEntryState("Daily check-in", emptyList(),
                validSlots.map { QuickCheckInItem(tracker,dailySlot=it) })
        }
        val due = QuickEntryRules.pending(null, null, groups, trackers, AppDay.now(), scores, trackerId)
        return QuickEntryState("Daily check-in", due)
    }

    fun updateNotification(context: android.content.Context, db: Store,
                           groupId: Long, slotId: String?, trackerId: Long, dailySlot: Int? = null) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (groupId >= 0) {
            val group = db.groups().firstOrNull { it.id == groupId } ?: return
            val slot = group.effectiveReminderSlots().firstOrNull { it.id == slotId } ?: return
            val groups = db.groups()
            val trackers = db.trackers()
            val today = AppDay.now()
            val scores = db.scoresOn(today)
            val courseMembers = trackers.filter { it.hasCourse && it.id in slot.trackerIds }
            val plans = courseMembers.mapNotNull { t -> db.fixedCourse(t.id)?.let { t.id to it } }.toMap()
            val records = courseMembers.associate { it.id to db.courseRecords(it.id) }
            val coursesDue = groupCourseEntries(group, slot, groups, trackers, plans, records, today)
            val multi=trackers.filter { it.hasMultipleDailyTimes() && it.id in slot.trackerIds }
            val multiRecords=multi.associate { it.id to db.dailySlotScores(it.id) }
            val multiDue=groupDailySlotEntries(group,slot,groups,trackers,multiRecords,today)
            val multiAll=groupDailySlotEntries(group,slot,groups,trackers,emptyMap(),today)
            val allCourses = groupCourseEntries(group, slot, groups, trackers, plans, emptyMap(), today)
            val measures=db.measureTrackers()
            val completed=slot.measureIds.associateWith{db.measureCompleted(it,today)}
            val measuresDue=groupMeasureEntries(group,slot,groups,measures,completed,today)
            val measuresAll=groupMeasureEntries(group,slot,groups,measures,emptyMap(),today)
            val missing = groupNotificationTrackerIds(group, slot, groups, trackers, today, scores).size + coursesDue.size + multiDue.size + measuresDue.size
            if (missing == 0) manager.cancel("group:${group.uuid}:${slot.id}", 0)
            else ReminderNotifications.postGroup(context, group, slot, missing,
                groupNotificationTrackerIds(group, slot, groups, trackers, today, emptyMap()).size + allCourses.size + multiAll.size + measuresAll.size)
        } else {
            if (dailySlot == null) manager.cancel(trackerId.toInt())
            else manager.cancel("daily-slot:$trackerId:${AppDay.now()}:$dailySlot",0)
        }
        GridWidget.refresh(context)
    }
}
