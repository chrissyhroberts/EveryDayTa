package com.everydayta.app

import android.app.NotificationManager
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Tap course-dose notification → one recorded outcome → close to previous Android surface. */
class CourseQuickEntryActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getLongExtra("course_tracker_id", -1L)
        val day = runCatching { LocalDate.parse(intent.getStringExtra("course_day")) }.getOrNull()
        val slot = intent.getIntExtra("course_slot", -1)
        if (id <= 0L || day == null || slot !in 0..3) { finishAndRemoveTask(); return }
        setAppLockedContent {
            EveryDayTaTheme {
                var pending by remember { mutableStateOf<Pair<Tracker, ScheduledOccurrence>?>(null) }
                var error by remember { mutableStateOf("") }
                var saving by remember { mutableStateOf(false) }
                LaunchedEffect(id, day, slot) {
                    pending = withContext(Dispatchers.IO) {
                        Store(this@CourseQuickEntryActivity).use { db ->
                            val t = db.trackers().firstOrNull { it.id == id && !it.paused }
                            val covered = id in coveredIndividualTrackerIds(db.groups())
                            val plan = db.fixedCourse(id)
                            val event = plan?.eventsOn(day)?.firstOrNull { it.slot == slot }
                            if (t != null && !covered && plan?.remindersEnabled == true &&
                                day == AppDay.now() && event != null &&
                                db.courseRecords(id)[OccurrenceKey(day,slot)] == null) t to event
                            else null
                        }
                    }
                    if (pending == null) finishAndRemoveTask()
                }
                BackHandler { finishAndRemoveTask() }
                Surface(Modifier.fillMaxSize(), color = DayStyle.canvas) {
                    Column(Modifier.fillMaxSize().systemBarsPadding().padding(22.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Row(Modifier.fillMaxWidth()) {
                            EveryDayTaHeading(Modifier.weight(1f), color = DayStyle.teal)
                            TextButton(onClick={finishAndRemoveTask()}) { Text("Close") }
                        }
                        val event = pending
                        if(event == null) CircularProgressIndicator()
                        else {
                            Text(event.first.name,style=MaterialTheme.typography.headlineLarge,
                                fontWeight=FontWeight.Bold)
                            Text("${event.second.doseLabel} · ${event.second.time} · $day",
                                style=MaterialTheme.typography.titleLarge)
                            Text("What happened for this scheduled entry?", color=DayStyle.subdued)
                            listOf(DoseStatus.TAKEN to "Taken",DoseStatus.NOT_TAKEN to "Not taken",
                                DoseStatus.SKIPPED to "Skipped").forEach { (outcome, label) ->
                                Button(
                                    onClick={
                                        if (!saving) {
                                            saving=true
                                            lifecycleScope.launch {
                                                try {
                                                    withContext(Dispatchers.IO) {
                                                        Store(this@CourseQuickEntryActivity).use { db ->
                                                            db.withTransaction {
                                                                val before = db.courseRecords(id)[OccurrenceKey(day, slot)]?.status
                                                                db.recordCourseDose(id, day, slot, outcome)
                                                                SyncCoordinator(this@CourseQuickEntryActivity).enqueueCourseDose(
                                                                    db, id, day, slot, outcome, changed = before != outcome
                                                                )
                                                            }
                                                        }
                                                        Scheduler.schedule(this@CourseQuickEntryActivity)
                                                        GridWidget.refresh(this@CourseQuickEntryActivity)
                                                    }
                                                    getSystemService(NotificationManager::class.java).cancel(
                                                        "course:$id:$day:$slot",0)
                                                    finishAndRemoveTask()
                                                } catch(e:Exception) {
                                                    error = e.message ?: "Could not save entry"
                                                    saving=false
                                                }
                                            }
                                        }
                                    },
                                    enabled=!saving, shape=RoundedCornerShape(12.dp),
                                    modifier=Modifier.fillMaxWidth().heightIn(min=58.dp),
                                    colors=ButtonDefaults.buttonColors(containerColor=when(outcome){
                                        DoseStatus.TAKEN -> Color(0xFF238767)
                                        DoseStatus.NOT_TAKEN -> Color(0xFFC85F62)
                                        DoseStatus.SKIPPED -> Color(0xFFBD8C40)
                                    })
                                ) { Text(label) }
                            }
                            if(error.isNotEmpty()) Text(error,color=DayStyle.error)
                        }
                    }
                }
            }
        }
    }
}
