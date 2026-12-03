package com.everydayta.app

import android.app.NotificationManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** Dedicated focused observation screen shared by individual and group reminders.
 * The scheduled time is metadata; actual measurements use the time the value was observed. */
class MeasureQuickEntryActivity:ComponentActivity() {
    companion object {
        const val MEASURE_ID="measurement_id"
        const val MEASURE_TIME="measurement_time"
        const val GROUP_ID="measurement_group_id"
        const val SLOT_ID="measurement_slot_id"
        const val DAY="measurement_day"
        const val MANUAL="measurement_manual"
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val measureId=intent.getLongExtra(MEASURE_ID,-1)
        val groupId=intent.getLongExtra(GROUP_ID,-1)
        val slotId=intent.getStringExtra(SLOT_ID)
        val chosenTime=intent.getStringExtra(MEASURE_TIME)?.let{runCatching{LocalTime.parse(it)}.getOrNull()}
        val day=intent.getStringExtra(DAY)
        val manual=intent.getBooleanExtra(MANUAL,false)
        setContent {
            EveryDayTaTheme {
                var current by remember{mutableStateOf<Pair<MeasureTracker,MeasureOccurrence>?>(null)}
                var remaining by remember{mutableIntStateOf(0)}
                var error by remember{mutableStateOf("")}
                var busy by remember{mutableStateOf(false)}
                val entries=remember{mutableStateMapOf<String,String>()}
                var note by remember{mutableStateOf("")}
                fun load() {
                    lifecycleScope.launch {
                        val result=withContext(Dispatchers.IO){ Store(this@MeasureQuickEntryActivity).use { db ->
                            if(day!=LocalDate.now().toString()) emptyList() else
                                if(groupId>=0) db.groupMeasurePending(groupId,slotId)
                                else db.measureTrackers().firstOrNull{it.id==measureId}?.let {def->
                                    if((manual || def.reminder) && (manual || def.id !in coveredIndividualMeasureIds(db.groups())))
                                        db.pendingMeasureOccurrences(def,LocalDate.now())
                                            .filter { chosenTime==null || it.time==chosenTime }
                                            .map{def to it}
                                    else emptyList()
                                }.orEmpty()
                        }}
                        if(result.isEmpty()){
                            finishAndRemoveTask()
                        }else{
                            current=result.first()
                            remaining=result.size
                            entries.clear();note="";error=""
                        }
                    }
                }
                LaunchedEffect(groupId,slotId,measureId,chosenTime,day){load()}
                BackHandler{finishAndRemoveTask()}
                val pair=current
                Surface(modifier=Modifier.fillMaxSize(),color=DayStyle.canvas) {
                    Column(modifier=Modifier.fillMaxSize().systemBarsPadding()
                        .verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement=Arrangement.spacedBy(14.dp)) {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text("EveryDayTa · measurement",style=MaterialTheme.typography.titleMedium,
                                modifier=Modifier.weight(1f),color=DayStyle.teal)
                            TextButton(onClick={finishAndRemoveTask()}){Text("Close")}
                        }
                        if(pair==null){CircularProgressIndicator()}
                        else{
                            val (def,occurrence)=pair
                            Text(def.name,style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold)
                            Text("${occurrence.date} · ${occurrence.time} · $remaining remaining",
                                color=DayStyle.subdued)
                            if(def.mode==MeasureMode.COUNTER_CUMULATIVE)
                                Text("Record count changes, or mark this check-in complete without a change.",
                                    color=DayStyle.subdued)
                            def.variables.filter{it.kind!=MeasureKind.CALCULATED}.forEach {variable->
                                Row(verticalAlignment=Alignment.CenterVertically,
                                    horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                                    OutlinedTextField(value=entries[variable.id].orEmpty(),
                                        onValueChange={entries[variable.id]=it},
                                        label={Text("${variable.label}${if(variable.unit.isBlank())"" else " (${variable.unit})"}")},
                                        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),
                                        modifier=Modifier.weight(1f),singleLine=true)
                                    if(def.mode==MeasureMode.NUMERIC){
                                        TextButton(onClick={ val old=entries[variable.id]?.toDoubleOrNull()?:0.0
                                            entries[variable.id]=(-old).toString() }) {Text("±")}
                                    }
                                    if(def.mode==MeasureMode.COUNTER_CUMULATIVE){
                                        OutlinedButton(onClick={
                                            entries[variable.id]=((entries[variable.id]?.toDoubleOrNull()?:0.0)-variable.step).toInt().toString()
                                        }){Text("−")}
                                        OutlinedButton(onClick={
                                            entries[variable.id]=((entries[variable.id]?.toDoubleOrNull()?:0.0)+variable.step).toInt().toString()
                                        }){Text("+")}
                                    }
                                }
                            }
                            OutlinedTextField(value=note,onValueChange={note=it},
                                label={Text("Notes (optional)")},modifier=Modifier.fillMaxWidth())
                            if(error.isNotBlank())Text(error,color=DayStyle.error)
                            Button(enabled=!busy,onClick={
                                busy=true;error=""
                                lifecycleScope.launch {
                                    val result=withContext(Dispatchers.IO){runCatching{
                                        synchronized(MeasureQuickEntryActivity::class.java){
                                            Store(this@MeasureQuickEntryActivity).use {db->
                                                val fresh=if(groupId>=0)db.groupMeasurePending(groupId,slotId)
                                                else db.measureTrackers().firstOrNull{it.id==measureId}?.let{d->
                                                    if((manual || d.reminder) && (manual || d.id !in coveredIndividualMeasureIds(db.groups())))
                                                        db.pendingMeasureOccurrences(d,LocalDate.now()).filter{
                                                            chosenTime==null || it.time==chosenTime}.map{d to it}
                                                    else emptyList()
                                                }.orEmpty()
                                                require(fresh.firstOrNull()?.second==occurrence) { "Schedule changed; reopen the notification" }
                                                val values=entries.mapNotNull{(id,text)->
                                                    if(text.isBlank())null else id to (text.toDoubleOrNull()?:kotlin.error("Invalid number: $text"))
                                                }.toMap()
                                                if(def.mode!=MeasureMode.COUNTER_CUMULATIVE)
                                                    require(values.isNotEmpty()){ "Enter at least one measurement" }
                                                val dbh=db.writableDatabase
                                                dbh.beginTransaction()
                                                try {
                                                    val evt=if(values.isEmpty())null else {
                                                        val kind=when(def.mode){
                                                            MeasureMode.NUMERIC->"OBSERVATION"
                                                            MeasureMode.COUNTER_CUMULATIVE->"DELTA"
                                                            MeasureMode.COUNTER_SNAPSHOT->"SNAPSHOT"
                                                            MeasureMode.EVENT->"EVENT"
                                                        }
                                                        val earlier=db.measureEvents(def.id)
                                                            .flatMap{event->event.values.map{(id,v)->Triple(id,event.observedAt,v)}}
                                                            .groupBy{it.first}.mapValues{(_,rows)->rows.maxBy{it.second}.third}
                                                        val calculated=if(def.mode==MeasureMode.NUMERIC)
                                                            MeasurementRules.calculated(def,earlier+values)
                                                                .filterKeys{it in values || def.variables.any{v->v.id==it && v.kind==MeasureKind.CALCULATED}}
                                                            else values
                                                        MeasureEvent(trackerId=def.id,observedAt=Instant.now().toString(),
                                                            kind=kind,note=note,values=calculated).also { db.recordMeasurement(it) }
                                                    }
                                                    db.completeMeasurementOccurrence(occurrence,evt?.id)
                                                    dbh.setTransactionSuccessful()
                                                }finally{dbh.endTransaction()}
                                            }
                                        }
                                    }}
                                    busy=false
                                    result.onSuccess {
                                        Scheduler.schedule(this@MeasureQuickEntryActivity)
                                        Store(this@MeasureQuickEntryActivity).use {db->
                                            if(groupId>=0) ReminderNotifications.refreshMeasurementGroup(
                                                this@MeasureQuickEntryActivity,db,groupId,slotId)
                                            else {
                                                this@MeasureQuickEntryActivity.getSystemService(NotificationManager::class.java)
                                                    .cancel("measure:${occurrence.measureId}:${occurrence.date}:${occurrence.time}",0)
                                                db.groups().filter { occurrence.measureId in it.measureIds }
                                                    .forEach { group -> group.effectiveReminderSlots()
                                                        .filter { slot -> occurrence.measureId in slot.measureIds &&
                                                            slot.hour==occurrence.time.hour && slot.minute==occurrence.time.minute }
                                                        .forEach { slot ->ReminderNotifications.refreshMeasurementGroup(
                                                            this@MeasureQuickEntryActivity,db,group.id,slot.id) }
                                                    }
                                            }
                                        }
                                        load()
                                    }.onFailure {error=it.message?:"Unable to save check-in"}
                                }
                            },modifier=Modifier.fillMaxWidth().heightIn(min=52.dp)){
                                Text(if(def.mode==MeasureMode.COUNTER_CUMULATIVE)"Complete check-in" else "Save and continue")
                            }
                        }
                    }
                }
            }
        }
    }
}
