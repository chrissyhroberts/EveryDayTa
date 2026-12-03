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
import androidx.compose.ui.graphics.luminance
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


/** Ordinary daily trackers use the same split-cell geometry as fixed courses,
 * but each segment is a full Likert / numerical / binary score, not a dose status.
 */
@Composable
fun DailySlotDayCell(
    date: LocalDate?, tracker: Tracker, scores: Map<OccurrenceKey,Int>,
    modifier: Modifier = Modifier, showNumber: Boolean = false,
    onTap: (LocalDate) -> Unit
) {
    val times = if (date != null && (tracker.dueOn(date) ||
        tracker.timesOn(date).indices.any { scores.containsKey(OccurrenceKey(date,it)) }))
        tracker.timesOn(date) else emptyList()
    val colors = times.indices.map { slot -> Color(Palettes.color(tracker,scores[OccurrenceKey(date!!,slot)] ?: 0)) }
    val summary = if (date == null) "Empty calendar position" else
        "$date: " + if (times.isEmpty()) "not scheduled" else times.indices.joinToString("; ") { slot ->
            "${times[slot]} ${scores[OccurrenceKey(date,slot)]?.let { tracker.itemNameAt(it - 1) } ?: "not recorded"}"
        }
    Box(modifier.clip(RoundedCornerShape(3.dp))
        .then(if(date==null) Modifier else Modifier.clickable { onTap(date) })
        .semantics { contentDescription = summary }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w=size.width;val h=size.height
            when(CourseCellRules.shape(colors.size)) {
                CourseCellRules.Shape.EMPTY -> drawRect(Color(0xFFECEFF0))
                CourseCellRules.Shape.WHOLE -> drawRect(colors[0])
                CourseCellRules.Shape.TWO_TRIANGLES -> {
                    val top=Path().apply{moveTo(0f,0f);lineTo(w,0f);lineTo(0f,h);close()}
                    val bottom=Path().apply{moveTo(w,0f);lineTo(w,h);lineTo(0f,h);close()}
                    drawPath(top,colors[0]);drawPath(bottom,colors[1])
                    drawLine(Color.White,Offset(w,0f),Offset(0f,h),strokeWidth=(w/15).coerceAtLeast(1f))
                }
                CourseCellRules.Shape.FOUR_QUADRANTS -> {
                    for(index in 0..3) drawRect(colors.getOrNull(index) ?: Color(0xFFECEFF0),
                        Offset(if(index%2==0)0f else w/2,if(index<2)0f else h/2),
                        androidx.compose.ui.geometry.Size(w/2,h/2))
                    drawLine(Color.White,Offset(w/2,0f),Offset(w/2,h),strokeWidth=(w/18).coerceAtLeast(1f))
                    drawLine(Color.White,Offset(0f,h/2),Offset(w,h/2),strokeWidth=(w/18).coerceAtLeast(1f))
                    if(colors.size==3) drawLine(Color(0xFF97A3A6),Offset(w*.59f,h*.95f),
                        Offset(w*.95f,h*.59f),strokeWidth=(w/19).coerceAtLeast(1f))
                }
            }
        }
        if(showNumber && date!=null) Text(date.dayOfMonth.toString(),fontSize=8.sp,
            color=Color(0xFF183D37),modifier=Modifier.background(Color.White.copy(alpha=.72f),
                RoundedCornerShape(2.dp)).padding(horizontal=2.dp))
    }
}

@Composable
private fun DailySlotMonthGrid(
    month: YearMonth, tracker: Tracker, scores: Map<OccurrenceKey,Int>,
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
                    DailySlotDayCell(date,tracker,scores,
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
private fun DailySlotYearWall(year:Int,tracker:Tracker,scores:Map<OccurrenceKey,Int>,
    numbers:Boolean,onTap:(LocalDate)->Unit,onMonth:(Int)->Unit) {
    Column(verticalArrangement=Arrangement.spacedBy(13.dp)) {
        for(row in 0..3) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(9.dp)) {
            for(col in 0..2) {
                val m=row*3+col+1
                Column(Modifier.weight(1f)) {
                    Text(YearMonth.of(year,m).month.name.take(3).lowercase().replaceFirstChar{it.uppercase()},
                        Modifier.align(Alignment.CenterHorizontally).clickable { onMonth(m) }.padding(3.dp),
                        fontWeight=FontWeight.Bold,style=MaterialTheme.typography.labelSmall)
                    DailySlotMonthGrid(YearMonth.of(year,m),tracker,scores,LocalDate.MIN,
                        onTap,large=false,numbers=numbers)
                }
            }
        }
    }
}

@Composable
private fun DailySlotWeeks(year:Int,tracker:Tracker,scores:Map<OccurrenceKey,Int>,onTap:(LocalDate)->Unit) {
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
                DailySlotDayCell(date,tracker,scores,Modifier.weight(1f).aspectRatio(1f),false,onTap)
            }
        }
    }
}

@Composable
private fun DailySlotBlock(year:Int,tracker:Tracker,scores:Map<OccurrenceKey,Int>,onTap:(LocalDate)->Unit) {
    val first=LocalDate.of(year,1,1)
    val total=first.lengthOfYear()
    val cols=26
    Column(verticalArrangement=Arrangement.spacedBy(2.dp)) {
        for(row in 0 until (total+cols-1)/cols) Row {
            for(col in 0 until cols) {
                val day=row*cols+col
                DailySlotDayCell(first.plusDays(day.toLong()).takeIf{day<total},tracker,scores,
                    Modifier.weight(1f).aspectRatio(1f),false,onTap)
            }
        }
    }
}


@Composable
fun DailySlotTrackerPage(
    tracker: Tracker, store: Store, revision: Int,
    onEdit: () -> Unit, onPause: () -> Unit,
    onRecord: (LocalDate,Int,Int?) -> Unit,
    onRecordHistorical: (LocalDate,LocalTime,Int?) -> Unit,
    onExport: () -> Unit, onShareImage: (Int,Int) -> Unit
) {
    val times=tracker.recordingTimes()
    val scores by produceState(initialValue=emptyMap<OccurrenceKey,Int>(),tracker.id,revision) {
        val loaded=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {store.dailySlotScores(tracker.id)}
        value=loaded
    }
    val allTimed by produceState(initialValue=emptyList<TimedObservation>(),tracker.id,revision) {
        val loaded=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {store.timedObservations(tracker.id)}
        value=loaded
    }
    var year by remember(tracker.uuid) {mutableIntStateOf(LocalDate.now().year)}
    var layout by remember(tracker.uuid) {mutableIntStateOf(2)}
    var chosen by remember(tracker.uuid) {mutableStateOf(LocalDate.now())}
    var month by remember(tracker.uuid) {mutableIntStateOf(0)}
    var numbers by remember(tracker.uuid) {mutableStateOf(false)}
    BackHandler(month>0) {month=0}
    Column(Modifier.fillMaxSize().background(DayStyle.canvas).padding(horizontal=16.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tracker.name,style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
                Text("${times.size} times per day · ${tracker.schedule.description()}",
                    color=DayStyle.subdued,style=MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick=onPause) {Text(if(tracker.paused)"Resume" else "Pause")}
            TextButton(onClick=onEdit) {Text("Edit")}
        }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            listOf("Weeks","Block","Calendar").forEachIndexed { i,label ->
                FilterChip(selected=layout==i,onClick={layout=i;month=0},label={Text(label)})
            }
        }
        Row(verticalAlignment=Alignment.CenterVertically) {
            TextButton(onClick={year--;month=0}) {Text("‹")}
            Text(year.toString(),style=MaterialTheme.typography.titleMedium)
            TextButton(onClick={year++;month=0}) {Text("›")}
            Spacer(Modifier.weight(1f))
            TextButton(onClick={numbers=!numbers}) {Text(if(numbers)"Dates on" else "Dates off")}
            TextButton(onClick={onShareImage(year,layout)}) {Text("Share image")}
            TextButton(onClick=onExport) {Text("CSV")}
        }
        LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(15.dp),
            contentPadding=PaddingValues(bottom=24.dp)) {
            item {
                if(layout==2 && month>0) {
                    TextButton(onClick={month=0}) {Text("‹ Full year")}
                    Text(YearMonth.of(year,month).month.name.lowercase().replaceFirstChar{it.uppercase()},
                        style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                    DailySlotMonthGrid(YearMonth.of(year,month),tracker,scores,chosen,
                        {chosen=it},large=true,numbers=true)
                } else when(layout) {
                    0 -> DailySlotWeeks(year,tracker,scores) {chosen=it}
                    1 -> DailySlotBlock(year,tracker,scores) {chosen=it}
                    else -> DailySlotYearWall(year,tracker,scores,numbers,
                        onTap={chosen=it;month=it.monthValue},
                        onMonth={m->month=m;chosen=YearMonth.of(year,m).atDay(1)})
                }
            }
            item {
                DayPanel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                        Text(chosen.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy",Locale.UK)),
                            style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                        if (!tracker.dueOn(chosen)) Text("Not a scheduled day · manual entries are optional",
                            style=MaterialTheme.typography.bodySmall,color=DayStyle.subdued)
                        tracker.timesOn(chosen).forEachIndexed { slot,time ->
                            val value=scores[OccurrenceKey(chosen,slot)]
                            Text("${slot+1} · $time",fontWeight=FontWeight.SemiBold)
                            Text(value?.let {tracker.itemNameAt(it - 1).ifEmpty { null }} ?: "Not recorded",
                                color=DayStyle.subdued,style=MaterialTheme.typography.bodySmall)
                            val editable=!tracker.paused && dateEntryAllowed(chosen,LocalDate.now(),
                                tracker.allowPastEntries,tracker.allowFutureEntries)
                            if(editable) {
                                tracker.labels.indices.toList().chunked(4).forEach { indices ->
                                    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                                        indices.forEach { i ->
                                            val score=i+1
                                            Button(onClick={onRecord(chosen,slot,score)},
                                                modifier=Modifier.weight(1f),
                                                contentPadding=PaddingValues(horizontal=3.dp,vertical=6.dp),
                                                colors=ButtonDefaults.buttonColors(
                                                    containerColor=Color(Palettes.color(tracker,score)))) {
                                                Text(QuickEntryRules.display(tracker,score),fontSize=11.sp,
                                                    color=if(Color(Palettes.color(tracker,score)).luminance() < .45f) Color.White else Color.Black)
                                            }
                                        }
                                        repeat(4-indices.size) {Spacer(Modifier.weight(1f))}
                                    }
                                }
                                if(value!=null) TextButton(onClick={onRecord(chosen,slot,null)}) {
                                    Text("Clear this time")
                                }
                            }
                        }
                        val historical = tracker.timesOn(chosen).toSet()
                        val extraScores=allTimed.filter {
                            it.date==chosen && it.time !in historical
                        }
                        if(extraScores.isNotEmpty()) {
                            Text("Earlier entries outside the current schedule",fontWeight=FontWeight.SemiBold)
                            extraScores.forEach { row ->
                                Text("${row.time} · ${tracker.itemNameAt(row.score - 1).ifEmpty { row.score.toString() }}",
                                    style=MaterialTheme.typography.bodySmall,color=DayStyle.subdued)
                                val editable=!tracker.paused && dateEntryAllowed(chosen,LocalDate.now(),
                                    tracker.allowPastEntries,tracker.allowFutureEntries)
                                if(editable) {
                                    tracker.labels.indices.toList().chunked(4).forEach { scores ->
                                        Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                                            scores.forEach { index ->
                                                val score=index+1
                                                TextButton(onClick={onRecordHistorical(chosen,row.time,score)},
                                                    modifier=Modifier.weight(1f),contentPadding=PaddingValues(2.dp)) {
                                                    Text(QuickEntryRules.display(tracker,score),fontSize=10.sp)
                                                }
                                            }
                                            repeat(4-scores.size) {Spacer(Modifier.weight(1f))}
                                        }
                                    }
                                    TextButton(onClick={onRecordHistorical(chosen,row.time,null)}) {
                                        Text("Clear historical entry")
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item {
                Text("Each segment is an independent score. Grey means no entry; the unused fourth quadrant is hatched when three times are scheduled.",
                    color=DayStyle.subdued,style=MaterialTheme.typography.bodySmall)
            }
        }
    }
}
