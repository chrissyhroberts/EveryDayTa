package com.everydayta.app

import android.app.DatePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val courseTaken = Color(0xFF238767)
private val courseNotTaken = Color(0xFFC85F62)
private val courseSkipped = Color(0xFFBD8C40)
private val coursePending = Color(0xFFB9C8CC)
private val courseInactive = Color(0xFFECEFF0)

private fun statusColor(status: DoseStatus?): Color = when (status) {
    DoseStatus.TAKEN -> courseTaken
    DoseStatus.NOT_TAKEN -> courseNotTaken
    DoseStatus.SKIPPED -> courseSkipped
    null -> coursePending
}

private data class StageForm(val duration: String, val label: String, val times: String)

/** A single tracker owns all consecutive stages. Times are comma separated, never inferred. */
@Composable
fun CourseEditor(
    tracker: Tracker?,
    existing: FixedCourse?,
    hasRecordedDoses: Boolean = false,
    existingNames: List<Pair<Long, String>> = emptyList(),
    onBack: () -> Unit,
    onSave: (FixedCourse) -> Unit = {},
    onCreate: (String, FixedCourse) -> Unit = { _, _ -> },
    saving: Boolean = false,
    saveError: String? = null
) {
    val editorKey = tracker?.uuid ?: "new-fixed-course"
    var courseName by remember(editorKey) { mutableStateOf(tracker?.name.orEmpty()) }
    val validName = courseName.trim().isNotBlank() && courseName.trim().length <= 200 &&
        TrackerNameRules.isUnique(courseName, existingNames, tracker?.id ?: 0L)
    var start by remember(editorKey) { mutableStateOf(existing?.start ?: AppDay.now()) }
    val stages = remember(editorKey) {
        mutableStateListOf<StageForm>().apply {
            existing?.stages?.forEach { add(StageForm(it.days.toString(), it.doseLabel,
                it.times.joinToString(", ") { time -> time.format(DateTimeFormatter.ofPattern("HH:mm")) })) }
            if (isEmpty()) add(StageForm("7", "Dose", "08:00"))
        }
    }
    var error by remember { mutableStateOf("") }
    var remindersEnabled by remember(editorKey) { mutableStateOf(existing?.remindersEnabled ?: true) }
    var stoppedFrom by remember(editorKey) { mutableStateOf(existing?.stoppedFrom) }
    val context = LocalContext.current
    val validation = runCatching {
        FixedCourse(start, stages.map { s ->
            CourseStage(s.duration.trim().toInt(), s.label.trim(),
                s.times.split(',').map { LocalTime.parse(it.trim(), DateTimeFormatter.ofPattern("H:mm")) })
        }, stoppedFrom, remindersEnabled).also { it.validate() }
    }
    val preview = validation.getOrNull()

    Column(Modifier.fillMaxSize().background(DayStyle.canvas)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                EveryDayTaHeading()
                Text(if (tracker == null) "New fixed course" else "Course · ${tracker.name}",
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            TextButton(onClick = onBack) { Text("Cancel") }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (tracker == null) item {
                DayPanel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("1 · Name your course", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(
                            value = courseName,
                            onValueChange = { courseName = it.take(200) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Course name") },
                            placeholder = { Text("e.g. Antibiotic course") },
                            isError = courseName.isNotBlank() && !validName
                        )
                        Text("A course is one tracker, even when its schedule changes between stages.",
                            style = MaterialTheme.typography.bodySmall, color = DayStyle.subdued)
                        if (courseName.isNotBlank() && !validName) {
                            Text("Choose a different name (names must be unique).",
                                style = MaterialTheme.typography.bodySmall, color = DayStyle.error)
                        }
                    }
                }
            }
            item {
                DayPanel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("2 · Start date & reminders", style = MaterialTheme.typography.titleMedium)
                        OutlinedButton(enabled = !hasRecordedDoses, onClick = {
                            DatePickerDialog(context, { _, y, m, d -> start = LocalDate.of(y,m+1,d) },
                                start.year, start.monthValue-1, start.dayOfMonth).show()
                        }) { Text(start.format(DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.UK))) }
                        if (hasRecordedDoses) Text("This course has recorded entries. Stage dates and labels are locked to protect its history; reminders and stop date can still change.",
                            style = MaterialTheme.typography.bodySmall, color = DayStyle.subdued)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Remind at each scheduled time", Modifier.weight(1f))
                            Switch(checked = remindersEnabled, onCheckedChange = { remindersEnabled = it })
                        }
                        Text("If this course belongs to a reminder group, matching group time slots manage its alerts. Individual reminders stay suppressed.",
                            style = MaterialTheme.typography.bodySmall, color = DayStyle.subdued)
                        if (existing != null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Stop course early", Modifier.weight(1f))
                                TextButton(onClick = {
                                    val d = stoppedFrom ?: AppDay.now()
                                    DatePickerDialog(context, { _, y, m, day ->
                                        stoppedFrom = LocalDate.of(y,m+1,day)
                                    },d.year,d.monthValue-1,d.dayOfMonth).show()
                                }) { Text(stoppedFrom?.toString() ?: "Choose date") }
                                if (stoppedFrom != null) TextButton(onClick = { stoppedFrom = null }) { Text("Undo") }
                            }
                            Text("No new occurrences are due on or after the stop date. Previously recorded doses are never automatically removed.",
                                style = MaterialTheme.typography.bodySmall, color = DayStyle.subdued)
                        }
                        Text("Add consecutive stages; each can have its own dose label and 1–4 daily times.",
                            style = MaterialTheme.typography.bodySmall, color = DayStyle.subdued)
                    }
                }
            }
            items(stages.size) { index ->
                val stage = stages[index]
                DayPanel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Stage ${index+1}", Modifier.weight(1f),
                                fontWeight = FontWeight.SemiBold)
                            if (stages.size > 1 && !hasRecordedDoses) TextButton(onClick = { stages.removeAt(index) }) { Text("Remove") }
                        }
                        OutlinedTextField(value=stage.duration,onValueChange={ stages[index]=stage.copy(duration=it) },
                            enabled = !hasRecordedDoses, label={ Text("Number of days") },singleLine=true,modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(value=stage.label,onValueChange={ stages[index]=stage.copy(label=it) },
                            enabled = !hasRecordedDoses, label={ Text("Dose label (e.g. 18 mg)") },singleLine=true,modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(value=stage.times,onValueChange={ stages[index]=stage.copy(times=it) },
                            enabled = !hasRecordedDoses, label={ Text("Times (e.g. 08:00, 20:00)") },modifier=Modifier.fillMaxWidth(),
                            supportingText={ Text("Up to four different times, earliest first") })
                        if (preview != null) {
                            val before = preview.stages.take(index).sumOf { it.days }
                            val end = before + preview.stages[index].days - 1
                            Text("${preview.start.plusDays(before.toLong())} — ${preview.start.plusDays(end.toLong())}",
                                color = DayStyle.subdued, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            item {
                OutlinedButton(onClick = { stages.add(StageForm("7", "New dose", "08:00")) },
                    enabled = stages.size < 12 && !hasRecordedDoses) { Text("+ Add next stage") }
                Spacer(Modifier.height(12.dp))
                Text(if (preview == null) "Check the number of days, dose labels and HH:mm times: ${validation.exceptionOrNull()?.message ?: "invalid values"}"
                    else "${preview.stages.sumOf{it.days}} planned days · ${preview.start} to ${preview.end}" +
                        (preview.stoppedFrom?.let { " · stopped from $it" } ?: ""),
                    color = if (preview == null) DayStyle.error else DayStyle.subdued)
                Text("Courses can have up to 12 consecutive stages, with 1–4 separate entries each day.",
                    style = MaterialTheme.typography.bodySmall, color = DayStyle.subdued)
                Text("EveryDayTa records a schedule; it does not verify medication dosing. Follow your prescribed instructions.",
                    style = MaterialTheme.typography.bodySmall, color = DayStyle.subdued)
                if (tracker == null && courseName.isBlank()) {
                    Text("Enter a course name to enable Create course", color = DayStyle.subdued,
                        style = MaterialTheme.typography.bodySmall)
                }
                if (saveError != null) Text(saveError, color = DayStyle.error)
                if(error.isNotEmpty()) Text(error,color=DayStyle.error)
            }
        }
        if (tracker == null && (!validName || preview == null) && !saving) {
            val explanation = when {
                courseName.isBlank() -> "Enter a course name before creating the course"
                !validName -> "Use a different, unique course name"
                else -> "Correct the stage details before creating the course"
            }
            Text(explanation, modifier = Modifier.padding(start = 18.dp, end = 18.dp),
                color = DayStyle.error, style = MaterialTheme.typography.bodySmall)
        }
        Button(modifier = Modifier.fillMaxWidth().padding(16.dp).height(54.dp),
            enabled = !saving && preview != null && (tracker != null || validName),
            onClick = {
                preview?.let { plan ->
                    if (tracker == null) {
                        if (validName) onCreate(courseName.trim(), plan)
                    } else onSave(plan)
                }
            }) {
            Text(if (saving) "Creating course…" else if (tracker == null) "Create course" else "Save course")
        }
    }
}

/** Render the same one/two/four-cell geometry across all calendar modes. */
@Composable
fun CourseDayCell(
    date: LocalDate?, plan: FixedCourse, records: Map<OccurrenceKey, DoseRecord>,
    modifier: Modifier = Modifier, showNumber: Boolean = false,
    onTap: (LocalDate) -> Unit
) {
    val events = date?.let(plan::eventsOn).orEmpty()
    val summary = if (date == null) "Empty calendar position" else if (events.isEmpty())
        "$date: outside course" else "$date: " + events.joinToString("; ") { e ->
        "${e.time} ${e.doseLabel}: ${records[OccurrenceKey(date,e.slot)]?.status?.name?.lowercase()?.replace('_',' ') ?: "not recorded"}"
    }
    Box(modifier.clip(RoundedCornerShape(3.dp))
        .then(if(date==null) Modifier else Modifier.clickable { onTap(date) })
        .semantics { contentDescription = summary }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w=size.width;val h=size.height
            val count = events.size
            val cols = (0 until count).map { index -> statusColor(records[OccurrenceKey(date!!,index)]?.status) }
            when(CourseCellRules.shape(count)) {
                CourseCellRules.Shape.EMPTY -> drawRect(courseInactive)
                CourseCellRules.Shape.WHOLE -> drawRect(cols[0])
                CourseCellRules.Shape.TWO_TRIANGLES -> {
                    val top = Path().apply { moveTo(0f,0f); lineTo(w,0f); lineTo(0f,h); close() }
                    val bottom = Path().apply { moveTo(w,0f); lineTo(w,h); lineTo(0f,h); close() }
                    drawPath(top,cols[0]); drawPath(bottom,cols[1])
                    drawLine(Color.White, Offset(w,0f),Offset(0f,h), strokeWidth=(w/15).coerceAtLeast(1f))
                }
                CourseCellRules.Shape.FOUR_QUADRANTS -> {
                    for(index in 0..3) {
                        drawRect(if(index<count) cols[index] else courseInactive,
                            Offset(if(index%2==0)0f else w/2,if(index<2)0f else h/2),
                            androidx.compose.ui.geometry.Size(w/2,h/2))
                    }
                    drawLine(Color.White,Offset(w/2,0f),Offset(w/2,h),strokeWidth=(w/18).coerceAtLeast(1f))
                    drawLine(Color.White,Offset(0f,h/2),Offset(w,h/2),strokeWidth=(w/18).coerceAtLeast(1f))
                    if (count==3) {
                        // Diagonal hatch distinguishes unused fourth quadrant from unrecorded.
                        drawLine(Color(0xFF97A3A6),Offset(w*.59f,h*.95f),Offset(w*.95f,h*.59f),
                            strokeWidth=(w/19).coerceAtLeast(1f))
                    }
                }
            }
        }
        if(showNumber && date!=null) {
            Text(date.dayOfMonth.toString(),fontSize=8.sp,color=Color(0xFF183D37),
                modifier=Modifier.background(Color.White.copy(alpha=.72f), RoundedCornerShape(2.dp))
                    .padding(horizontal=2.dp))
        }
    }
}

@Composable
private fun CourseMonthGrid(
    month: YearMonth, plan: FixedCourse, records: Map<OccurrenceKey,DoseRecord>,
    chosen: LocalDate,onTap:(LocalDate)->Unit, large: Boolean, numbers: Boolean
) {
    Column(verticalArrangement = Arrangement.spacedBy(if(large)4.dp else 1.dp)) {
        if(large) Row {
            listOf("M","T","W","T","F","S","S").forEach { day ->
                Text(day,Modifier.weight(1f),textAlign=TextAlign.Center,
                    style=MaterialTheme.typography.labelSmall,color=DayStyle.subdued)
            }
        }
        for(week in 0 until calendarWeekCount(month)) {
            Row(Modifier.fillMaxWidth()) {
                for(dow in 0..6) {
                    val date=calendarDateAt(month,week*7+dow)
                    CourseDayCell(date,plan,records,
                        modifier=Modifier.weight(1f).padding(if(large)2.dp else 1.dp)
                            .then(if(large) Modifier.height(46.dp) else Modifier.aspectRatio(1f))
                            .then(if(date==chosen && large) Modifier.background(DayStyle.paleTeal) else Modifier),
                        showNumber=numbers || large, onTap=onTap)
                }
            }
        }
    }
}

@Composable
private fun CourseYearWall(year:Int,plan:FixedCourse,records:Map<OccurrenceKey,DoseRecord>,
    numbers:Boolean,onTap:(LocalDate)->Unit,onMonth:(Int)->Unit) {
    Column(verticalArrangement=Arrangement.spacedBy(13.dp)) {
        for(row in 0..3) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(9.dp)) {
            for(col in 0..2) {
                val m=row*3+col+1
                Column(Modifier.weight(1f)) {
                    Text(YearMonth.of(year,m).month.name.take(3).lowercase().replaceFirstChar{it.uppercase()},
                        Modifier.align(Alignment.CenterHorizontally).clickable { onMonth(m) }.padding(3.dp),
                        fontWeight=FontWeight.Bold,style=MaterialTheme.typography.labelSmall)
                    CourseMonthGrid(YearMonth.of(year,m),plan,records,LocalDate.MIN,
                        onTap,large=false,numbers=numbers)
                }
            }
        }
    }
}

@Composable
private fun CourseWeeks(year:Int,plan:FixedCourse,records:Map<OccurrenceKey,DoseRecord>,onTap:(LocalDate)->Unit) {
    val first=LocalDate.of(year,1,1)
    val offset=first.dayOfWeek.value-1
    val weeks=(offset+first.lengthOfYear()+6)/7
    Column(verticalArrangement=Arrangement.spacedBy(2.dp)) {
        for(weekday in 0..6) Row {
            Text(listOf("M","T","W","T","F","S","S")[weekday],
                Modifier.width(15.dp),fontSize=9.sp,color=DayStyle.subdued)
            for(week in 0 until weeks) {
                val date=first.plusDays((week*7+weekday-offset).toLong())
                    .takeIf{it.year==year}
                CourseDayCell(date,plan,records,Modifier.weight(1f).aspectRatio(1f),false,onTap)
            }
        }
    }
}

@Composable
private fun CourseBlock(year:Int,plan:FixedCourse,records:Map<OccurrenceKey,DoseRecord>,onTap:(LocalDate)->Unit) {
    val first=LocalDate.of(year,1,1)
    val total=first.lengthOfYear()
    val cols=26
    Column(verticalArrangement=Arrangement.spacedBy(2.dp)) {
        for(row in 0 until (total+cols-1)/cols) Row {
            for(col in 0 until cols) {
                val day=row*cols+col
                CourseDayCell(first.plusDays(day.toLong()).takeIf{day<total},plan,records,
                    Modifier.weight(1f).aspectRatio(1f),false,onTap)
            }
        }
    }
}

@Composable
fun CourseTrackerPage(
    tracker:Tracker, plan:FixedCourse, records:Map<OccurrenceKey,DoseRecord>,
    onEditCourse:()->Unit, onPause:()->Unit,onRecord:(LocalDate,Int,DoseStatus?)->Unit,
    onExport:()->Unit, onShareImage:(Int,Int)->Unit
) {
    val editorKey = tracker.uuid
    var year by remember(editorKey) { mutableIntStateOf(AppDay.now().year) }
    var layout by remember(editorKey) { mutableIntStateOf(2) }
    var chosen by remember(editorKey) { mutableStateOf(AppDay.now().coerceIn(plan.start,plan.end)) }
    var month by remember(editorKey) { mutableIntStateOf(0) }
    var numbers by remember(editorKey) { mutableStateOf(false) }
    BackHandler(month>0) { month=0 }
    Column(Modifier.fillMaxSize().background(DayStyle.canvas).padding(horizontal=16.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tracker.name, style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
                Text("Fixed course · ${plan.start}–${plan.end}",
                    color=DayStyle.subdued,style=MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick=onPause) {Text(if(tracker.paused)"Resume" else "Pause")}
            TextButton(onClick=onEditCourse){Text("Edit course")}
        }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            listOf("Weeks","Block","Calendar").forEachIndexed { i,label ->
                FilterChip(selected=layout==i,onClick={layout=i;month=0},label={Text(label)})
            }
        }
        Row(verticalAlignment=Alignment.CenterVertically) {
            TextButton(onClick={year--;month=0}){Text("‹")}
            Text(year.toString(),style=MaterialTheme.typography.titleMedium)
            TextButton(onClick={year++;month=0}){Text("›")}
            Spacer(Modifier.weight(1f))
            TextButton(onClick={numbers=!numbers}){Text(if(numbers)"Dates on" else "Dates off")}
            TextButton(onClick={onShareImage(year,layout)}){Text("Share image")}
            TextButton(onClick=onExport){Text("CSV")}
        }
        LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(15.dp),
            contentPadding=PaddingValues(bottom=24.dp)) {
            item {
                if(layout==2 && month>0) {
                    TextButton(onClick={month=0}){Text("‹ Full year")}
                    Text(YearMonth.of(year,month).month.name.lowercase().replaceFirstChar{it.uppercase()},
                        style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                    CourseMonthGrid(YearMonth.of(year,month),plan,records,chosen,
                        {chosen=it},large=true,numbers=true)
                } else when(layout) {
                    0 -> CourseWeeks(year,plan,records){chosen=it}
                    1 -> CourseBlock(year,plan,records){chosen=it}
                    else -> CourseYearWall(year,plan,records,numbers,
                        onTap={chosen=it;month=it.monthValue},onMonth={m->month=m;chosen=YearMonth.of(year,m).atDay(1)})
                }
            }
            item {
                DayPanel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                        Text(chosen.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy",Locale.UK)),
                            style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                        val slots=plan.eventsOn(chosen)
                        if(slots.isEmpty()) Text("No scheduled entries",color=DayStyle.subdued)
                        slots.forEach { event ->
                            val rec=records[OccurrenceKey(chosen,event.slot)]
                            Text("${event.time} · ${event.doseLabel}",fontWeight=FontWeight.SemiBold)
                            Text(rec?.status?.name?.replace('_',' ') ?: "Not recorded",
                                color=DayStyle.subdued,style=MaterialTheme.typography.bodySmall)
                            val editable = !tracker.paused && dateEntryAllowed(chosen,AppDay.now(),tracker.allowPastEntries,false)
                            if(editable) {
                                Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                                    listOf(DoseStatus.TAKEN,DoseStatus.NOT_TAKEN,DoseStatus.SKIPPED).forEach{state->
                                        Button(onClick={onRecord(chosen,event.slot,state)},
                                            contentPadding=PaddingValues(horizontal=7.dp),
                                            modifier=Modifier.weight(1f),
                                            colors=ButtonDefaults.buttonColors(containerColor=statusColor(state))) {
                                            Text(state.name.lowercase().replace('_',' ').replaceFirstChar{it.uppercase()},
                                                fontSize=11.sp)
                                        }
                                    }
                                }
                                if(rec!=null) TextButton(onClick={onRecord(chosen,event.slot,null)}) {Text("Clear this entry")}
                            }
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    listOf("Taken" to courseTaken,"Not taken" to courseNotTaken,
                        "Skipped" to courseSkipped,"Pending" to coursePending,"Inactive" to courseInactive)
                        .forEach { (label,c) ->
                            Column(horizontalAlignment=Alignment.CenterHorizontally) {
                                Box(Modifier.size(12.dp).background(c,RoundedCornerShape(2.dp)))
                                Text(label,fontSize=9.sp,color=DayStyle.subdued)
                            }
                        }
                }
            }
        }
    }
}

@Composable
fun CourseTrackerDataPage(
    tracker: Tracker, plan: FixedCourse, store: Store, revision: Int,
    onEditCourse: () -> Unit, onPause: () -> Unit,
    onRecord: (LocalDate,Int,DoseStatus?) -> Unit, onExport: () -> Unit,
    onShareImage: (Int,Int) -> Unit
) {
    val records by produceState(initialValue = emptyMap<OccurrenceKey,DoseRecord>(), tracker.id, revision) {
        val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { store.courseRecords(tracker.id) }
        value = loaded
    }
    CourseTrackerPage(tracker,plan,records,onEditCourse,onPause,onRecord,onExport,onShareImage)
}
