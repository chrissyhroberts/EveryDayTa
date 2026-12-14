package com.everydayta.app

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

private data class MeasureDraft(
    val id:String=UUID.randomUUID().toString(),
    val name:String="",val unit:String="",val kind:MeasureKind=MeasureKind.DECIMAL,
    val min:String="",val max:String="",val step:String="1",val decimals:String="1",
    val rightAxis:Boolean=false,val expression:String=""
) {
    fun toModel():MeasureVariable {
        fun bound(value:String):Double? {
            if(value.isBlank())return null
            return value.toDoubleOrNull() ?: error("$name: invalid bound '$value'")
        }
        return MeasureVariable(id,name.trim(),unit.trim(),kind,bound(min),bound(max),
            step.toDoubleOrNull() ?: error("$name: invalid step"),
            decimals.toIntOrNull() ?: error("$name: invalid precision"),rightAxis,expression.trim())
    }
}

private fun String.toLocalDateOrNull(): LocalDate? = runCatching { LocalDate.parse(trim()) }.getOrNull()

private fun draftsFrom(def:MeasureTracker):List<MeasureDraft> = def.variables.map {v->
    MeasureDraft(id=v.id,name=v.label,unit=v.unit,kind=v.kind,
        min=v.lower?.toString().orEmpty(),max=v.upper?.toString().orEmpty(),
        step=v.step.toString(),decimals=v.decimals.toString(),
        rightAxis=v.rightAxis,expression=v.expression)
}

private fun template(mode:MeasureMode):List<MeasureDraft> = when(mode) {
    MeasureMode.NUMERIC -> listOf(MeasureDraft(name="Reading",step="0.1"))
    MeasureMode.EVENT -> emptyList()
    else -> listOf(MeasureDraft(name="Count",kind=MeasureKind.INTEGER,decimals="0"))
}

@Composable
fun MeasurementHome(store:Store,revision:Int,requestedMode:MeasureMode?,onConsume:()->Unit,onChanged:()->Unit,
                    requestedScheduled:Boolean=false,requestedReminder:Boolean=false,
                    requestedSelection:SelectionMode=SelectionMode.ONE,
                    requestedId:Long=-1L,onConsumeId:()->Unit={},
                    requestedEditId:Long=-1L,onConsumeEditId:()->Unit={},
                    onBackToTrackers:()->Unit={}) {
    val scope=rememberCoroutineScope()
    val context=LocalContext.current
    var list by remember { mutableStateOf(emptyList<MeasureTracker>()) }
    var refreshing by remember { mutableIntStateOf(0) }
    var selected by remember { mutableLongStateOf(-1L) }
    var editing by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(MeasureMode.NUMERIC) }
    var editExisting by remember { mutableStateOf<MeasureTracker?>(null) }
    var pairedPreset by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var busy by remember {mutableStateOf(false)}
    var confirmExitEdit by remember { mutableStateOf(false) }
    LaunchedEffect(revision,refreshing) { list=withContext(Dispatchers.IO){store.measureTrackers()} }
    LaunchedEffect(requestedMode) {
        if(requestedMode!=null){mode=requestedMode;editing=true;editExisting=null;pairedPreset=false;selected=-1L;message="";onConsume()}
    }
    LaunchedEffect(requestedId) {
        if (requestedId > 0L) {
            editing = false
            editExisting = null
            selected = requestedId
            message = ""
            onConsumeId()
        }
    }
    // From Trackers/Today, open the actual schedule editor directly. Wait for
    // the asynchronous database list before consuming the navigation request.
    LaunchedEffect(requestedEditId,list) {
        if (requestedEditId > 0L) {
            val definition=list.firstOrNull { it.id == requestedEditId }
            if (definition!=null) {
                editExisting=definition
                mode=definition.mode
                pairedPreset=false
                selected=-1L
                editing=true
                message=""
                onConsumeEditId()
            }
        }
    }
    fun io(onSuccess:()->Unit={},operation:suspend ()->Unit){
        if(busy)return
        busy=true
        scope.launch {
            try {withContext(Dispatchers.IO){operation();GridWidget.refresh(context)};
                Scheduler.schedule(context);refreshing++;onChanged();message="";onSuccess()}
            catch(e:Exception){message=e.message ?: "Operation failed"}
            finally{busy=false}
        }
    }
    val exportLauncher=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if(uri!=null) io(onSuccess={message="Measurement CSV saved"},operation={
            val csv=store.measurementCsv()
            context.contentResolver.openOutputStream(uri)?.use { output ->
                output.write(csv.toByteArray(Charsets.UTF_8))
            } ?: error("Cannot write to selected destination")
        })
    }
    BackHandler(enabled = editing || selected > 0L) {
        when {
            editing -> confirmExitEdit = true
            selected > 0L -> { selected = -1L; message = "" }
            else -> onBackToTrackers()
        }
    }
    if (confirmExitEdit) {
        AlertDialog(
            onDismissRequest = { confirmExitEdit = false },
            title = { Text("Discard changes?") },
            text = { Text("Your unsaved measurement changes will be lost.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmExitEdit = false
                    editing = false
                    editExisting = null
                    message = ""
                }) { Text("Discard") }
            },
            dismissButton = { TextButton(onClick = { confirmExitEdit = false }) { Text("Keep editing") } }
        )
    }
    // Content is independent of daily ordinal trackers and does not impose four recordings/day.
    when {
        editing -> MeasureDefinitionEditor(mode,existing=editExisting,pairedPreset=pairedPreset,
            initialScheduled=requestedScheduled,initialReminder=requestedReminder,
            initialSelection=requestedSelection,
            hasHistory=editExisting!=null,
            onCancel={editing=false;editExisting=null},onSave={definition->
            io(onSuccess={editing=false;editExisting=null}) {
                val newId=store.saveMeasureTracker(definition)
                withContext(Dispatchers.Main){selected=newId}
            }
        },busy=busy,error=message)
        selected>0L && list.any {it.id==selected} -> {
            val def=list.first {it.id==selected}
            MeasureDetail(def,store,refreshing+revision,busy,message,
                onBack={selected=-1L;message=""},onRun={operation,onSuccess->io(onSuccess,operation)},
                onEdit={editExisting=def;mode=def.mode;pairedPreset=false;editing=true},
                onDelete={io(onSuccess={selected=-1L}){store.deleteMeasurementTracker(def.id)}},
                onExport={exportLauncher.launch("everydayta-measurements.csv")})
        }
        else -> Column(Modifier.fillMaxSize().padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.fillMaxWidth()) {
                Text("Measurements",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                TextButton(onClick=onBackToTrackers){Text("Back to trackers")}
                TextButton(onClick={exportLauncher.launch("everydayta-measurements.csv")},enabled=list.isNotEmpty()){Text("Export CSV")}
            }
            Text("Signed numbers, paired readings and counters. Record as often as you like.",color=DayStyle.subdued)
            Row(horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                Button(onClick={mode=MeasureMode.NUMERIC;editExisting=null;pairedPreset=false;editing=true;message=""},modifier=Modifier.weight(1f),contentPadding=PaddingValues(8.dp)){Text("+ Measure")}
                OutlinedButton(onClick={mode=MeasureMode.COUNTER_CUMULATIVE;editExisting=null;pairedPreset=false;editing=true;message=""},modifier=Modifier.weight(1f),contentPadding=PaddingValues(8.dp)){Text("+ Counter")}
            }
            OutlinedButton(onClick={mode=MeasureMode.EVENT;editExisting=null;pairedPreset=false;editing=true;message=""},modifier=Modifier.fillMaxWidth()) { Text("+ Event logger") }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick={mode=MeasureMode.NUMERIC;editExisting=null;pairedPreset=true;editing=true;message=""},
                    modifier=Modifier.weight(1f)) {Text("+ Paired")}
                OutlinedButton(onClick={mode=MeasureMode.COUNTER_SNAPSHOT;editExisting=null;pairedPreset=false;editing=true;message=""},
                    modifier=Modifier.weight(1f)) {Text("+ Count snapshot")}
            }
            if(message.isNotBlank())Text(message,color=DayStyle.error)
            if(list.isEmpty())Text("No measurements yet. Create one to begin.",color=DayStyle.subdued)
            LazyColumn(verticalArrangement=Arrangement.spacedBy(9.dp)) {
                items(list,key={it.uuid}) {def->
                    DayPanel(Modifier.fillMaxWidth().clickable{selected=def.id}) {
                        Row(Modifier.fillMaxWidth().padding(15.dp),verticalAlignment=Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(def.name,fontWeight=FontWeight.Bold,color=DayStyle.ink)
                                Text("${def.items.size.coerceAtLeast(1)} items · ${when(def.mode){MeasureMode.NUMERIC->"Measurements";MeasureMode.COUNTER_CUMULATIVE->"Running count";MeasureMode.COUNTER_SNAPSHOT->"Count snapshots";MeasureMode.EVENT->"Event log"}}${if(def.scheduled) " · ${def.dailyTimes.size}× ${def.schedule.description()}" else " · ad hoc"}${if(def.paused)" · paused" else ""}",
                                    style=MaterialTheme.typography.bodySmall,color=DayStyle.subdued)
                            }
                            Text("Open ›",color=DayStyle.teal)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MeasureDefinitionEditor(mode:MeasureMode,existing:MeasureTracker?=null,pairedPreset:Boolean=false,
                                    initialScheduled:Boolean=false,initialReminder:Boolean=false,
                                    initialSelection:SelectionMode=SelectionMode.ONE,
                                    hasHistory:Boolean=false,
                                    onCancel:()->Unit,onSave:(MeasureTracker)->Unit,busy:Boolean,error:String) {
    var name by remember(mode,existing?.id){mutableStateOf(existing?.name.orEmpty())}
    var description by remember(mode,existing?.id){mutableStateOf(existing?.description.orEmpty())}
    var chartStyle by remember(mode,existing?.id){mutableStateOf(existing?.chartStyle ?: "Line")}
    var scheduled by remember(mode,existing?.id) { mutableStateOf(existing?.scheduled ?: initialScheduled) }
    var schedule by remember(mode,existing?.id) { mutableStateOf(existing?.schedule ?: RecordingSchedule.DAILY) }
    var dailyTimes by remember(mode,existing?.id) { mutableStateOf(existing?.dailyTimes ?: listOf(LocalTime.of(20,0))) }
    var reminder by remember(mode,existing?.id) { mutableStateOf(existing?.reminder ?: initialReminder) }
    var paused by remember(mode,existing?.id) { mutableStateOf(existing?.paused ?: false) }
    var reminderMessage by remember(mode,existing?.id) { mutableStateOf(existing?.reminderMessage.orEmpty()) }
    var allowPast by remember(mode,existing?.id) { mutableStateOf(existing?.allowPastEntries ?: true) }
    var allowFuture by remember(mode,existing?.id) { mutableStateOf(existing?.allowFutureEntries ?: false) }
    var items by remember(mode,existing?.id) { mutableStateOf(existing?.items ?: listOf(
        TrackedItem(name="Item 1", effectiveFrom=AppDay.now(), schedule=RecordingSchedule.DAILY,
            times=listOf(LocalTime.of(20,0))))) }
    var expandedItemId by remember(mode,existing?.id) {
        mutableStateOf(if (mode == MeasureMode.EVENT) null else items.firstOrNull()?.id)
    }
    var selectionMode by remember(mode,existing?.id) { mutableStateOf(existing?.selectionMode ?: initialSelection) }
    val context = LocalContext.current
    var variables by remember(mode,existing?.id,pairedPreset){mutableStateOf(existing?.let(::draftsFrom) ?:
        if(pairedPreset)listOf(MeasureDraft(name="Variable A"),MeasureDraft(name="Variable B",rightAxis=true)) else template(mode))}
    var formError by remember {mutableStateOf("")}
    val numericKeyboard=KeyboardOptions(keyboardType=KeyboardType.Decimal)
    fun saveDefinition() {

            try{
                val existingItemIds=existing?.items?.map { it.id }.orEmpty().toSet()
                val effectiveScheduled = mode != MeasureMode.EVENT && scheduled
                val effectiveReminder = effectiveScheduled && reminder
                val savedItems=items.map { item ->
                    if (item.id !in existingItemIds) item.copy(schedule=schedule, times=dailyTimes, reminder=effectiveReminder)
                    else if (!effectiveScheduled) item.copy(reminder=false)
                    else item
                }
                val def=MeasureTracker(id=existing?.id ?: 0L,
                    uuid=existing?.uuid ?: UUID.randomUUID().toString(),name=name.trim(),
                    description=description.trim(),mode=mode,variables=variables.map{it.toModel()},
                    chartStyle=chartStyle,scheduled=effectiveScheduled,schedule=schedule,
                    dailyTimes=dailyTimes,reminder=effectiveReminder,paused=paused,
                    reminderMessage=reminderMessage.trim(),allowPastEntries=allowPast,
                    allowFutureEntries=allowFuture,items=savedItems,
                    selectionMode=if(mode==MeasureMode.EVENT) SelectionMode.ONE else selectionMode)
                MeasurementRules.validate(def)
                formError=""
                onSave(def)
            }catch(e:Exception){formError=e.message ?: "Invalid definition"}
            }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=16.dp),
        verticalArrangement=Arrangement.spacedBy(9.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Text("${if(existing==null)"New" else "Edit"} ${when(mode){MeasureMode.NUMERIC->"measurement";MeasureMode.EVENT->"event logger";else->"counter"}}",
                style=MaterialTheme.typography.titleLarge,modifier=Modifier.weight(1f),fontWeight=FontWeight.Bold)
            TextButton(onClick=onCancel){Text("Cancel")}
            TextButton(onClick={saveDefinition()},enabled=!busy) { Text("Save") }
        }
        OutlinedTextField(name,{name=it},label={Text("Tracker name")},modifier=Modifier.fillMaxWidth(),singleLine=true)
        OutlinedTextField(description,{description=it},label={Text("Description (optional)")},modifier=Modifier.fillMaxWidth())
        if(formError.isNotBlank() || error.isNotBlank())
            Text(if(formError.isNotBlank())formError else error,color=DayStyle.error)
        if (mode == MeasureMode.EVENT) {
            DayPanel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("AD HOC EVENT LOGGER", fontWeight = FontWeight.Bold, color = DayStyle.teal)
                    Text("This logger has no schedule or reminders. Tap Log event whenever the event happens; the current time is recorded automatically.",
                        style = MaterialTheme.typography.bodySmall, color = DayStyle.subdued)
                }
            }
        } else DayPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text("SCHEDULE & REMINDERS",fontWeight=FontWeight.Bold,color=DayStyle.teal)
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text(if(mode==MeasureMode.EVENT) "Event logger is ad hoc" else "Scheduled measurements",modifier=Modifier.weight(1f))
                    Switch(checked=scheduled,onCheckedChange={if(mode!=MeasureMode.EVENT) scheduled=it}, enabled=mode!=MeasureMode.EVENT,
                        modifier=Modifier.semantics { contentDescription="Enable measurement schedule" })
                }
                Text(if(mode==MeasureMode.EVENT) "Events can be logged at any time. Each tap records the time it happened."
                    else "Unscheduled measurements can be recorded whenever you like. Scheduled measurements use the same recurrence as daily trackers.",
                    style=MaterialTheme.typography.bodySmall,color=DayStyle.subdued)
                if(scheduled) {
                    RecordingScheduleEditor(schedule,onChange={schedule=it})
                    Text("Times each scheduled day · 1–4",fontWeight=FontWeight.SemiBold)
                    dailyTimes.forEachIndexed { index, time ->
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text("${index+1}. ${time}",modifier=Modifier.weight(1f))
                            OutlinedButton(onClick={
                                TimePickerDialog(context, { _,h,m->
                                    val update=dailyTimes.toMutableList();update[index]=LocalTime.of(h,m)
                                    dailyTimes=update.sorted()
                                },time.hour,time.minute,true).show()
                            }){Text("Change")}
                            if(dailyTimes.size>1)TextButton(onClick={dailyTimes=dailyTimes.filterIndexed{j,_->j!=index}}){Text("Remove")}
                        }
                    }
                    if(dailyTimes.size<4)OutlinedButton(onClick={
                        val last=dailyTimes.last();val next=last.plusHours(1)
                        dailyTimes=(dailyTimes+next).distinct().sorted()
                    },modifier=Modifier.fillMaxWidth()){Text("+ Add time")}
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text("Remind me at scheduled times",modifier=Modifier.weight(1f))
                        Switch(checked=reminder,onCheckedChange={reminder=it})
                    }
                    if(reminder)OutlinedTextField(reminderMessage,{reminderMessage=it.take(240)},
                        label={Text("Reminder message (optional)")},modifier=Modifier.fillMaxWidth())
                }
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("Pause measurement",modifier=Modifier.weight(1f))
                    Switch(checked=paused,onCheckedChange={paused=it})
                }
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("Allow earlier entries",modifier=Modifier.weight(1f))
                    Switch(checked=allowPast,onCheckedChange={allowPast=it})
                }
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("Allow future entries",modifier=Modifier.weight(1f))
                    Switch(checked=allowFuture,onCheckedChange={allowFuture=it})
                }
            }
        }
        DayPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(9.dp)) {
                Text("TRACKED ITEMS",fontWeight=FontWeight.Bold,color=DayStyle.teal)
                Text("Record one thing repeatedly or several things once each. Items keep their identity when renamed or retired, so history stays intact.",
                    style=MaterialTheme.typography.bodySmall,color=DayStyle.subdued)
                items.forEachIndexed { index, item ->
                    Column(verticalArrangement=Arrangement.spacedBy(7.dp)) {
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                            OutlinedTextField(item.name,{value->items=items.mapIndexed { i, old -> if(i==index) old.copy(name=value) else old }},
                                label={Text("Item ${index+1}")},modifier=Modifier.weight(1f),singleLine=true)
                            if (item.retiredOn == null) OutlinedButton(onClick={
                                items=items.mapIndexed { i, old -> if(i==index) old.copy(retiredOn=AppDay.now()) else old }
                            }) { Text("Retire") } else TextButton(onClick={
                                items=items.mapIndexed { i, old -> if(i==index) old.copy(retiredOn=null) else old }
                            }) { Text("Restore") }
                        }
                        Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Text("Starts", color=DayStyle.subdued)
                            OutlinedTextField(item.effectiveFrom.toString(),{value->
                                value.toLocalDateOrNull()?.let { date -> items=items.mapIndexed { i, old -> if(i==index) old.copy(effectiveFrom=date) else old } }
                            },label={Text("YYYY-MM-DD")},modifier=Modifier.weight(1f),singleLine=true)
                            Text(if(item.retiredOn==null) "Active" else "Retired",color=DayStyle.subdued)
                        }
                    }
                }
                OutlinedButton(onClick={
                    val added=TrackedItem(name="Item ${items.size+1}",effectiveFrom=AppDay.now(),schedule=schedule,times=dailyTimes,reminder=reminder)
                    items=items + added
                    expandedItemId=added.id
                },modifier=Modifier.fillMaxWidth(),enabled=items.size<100) { Text("+ Add tracked item") }
                Text("All items use this tracker’s cadence. Retiring stops future observations; it does not remove history.",style=MaterialTheme.typography.bodySmall,color=DayStyle.subdued)
                if (mode == MeasureMode.EVENT) {
                    Text("One tracked item is recorded for each event.", style=MaterialTheme.typography.bodySmall, color=DayStyle.subdued)
                } else {
                    Text("How many can be recorded at once?",fontWeight=FontWeight.SemiBold)
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected=selectionMode==SelectionMode.ONE,onClick={selectionMode=SelectionMode.ONE},label={Text("Select one")})
                        FilterChip(selected=selectionMode==SelectionMode.MULTIPLE,onClick={selectionMode=SelectionMode.MULTIPLE},label={Text("Select multiple")})
                    }
                    Text(if(selectionMode==SelectionMode.ONE) "One tracked item is recorded for each measurement."
                        else "One measurement can apply to up to ${SelectionMode.MAX_ITEMS_PER_OCCURRENCE} active tracked items.",
                        style=MaterialTheme.typography.bodySmall,color=DayStyle.subdued)
                }
            }
        }
        if (mode != MeasureMode.EVENT) {
            Text("Default display format",fontWeight=FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                MeasureChartPreferences.formats.forEach { choice ->
                    FilterChip(selected=chartStyle==choice,onClick={chartStyle=choice},label={Text(choice)})
                }
            }
            Text("Charts use each variable's configured minimum and maximum as fixed axis limits. " +
                "Variables assigned to one axis share the combined range; readings beyond it are clipped, not deleted.",
                style=MaterialTheme.typography.bodySmall,color=DayStyle.subdued)
        }
        Text(when(mode){MeasureMode.NUMERIC->"Measure one or several variables together. Add calculated variables using v1, v2 …";
            MeasureMode.COUNTER_CUMULATIVE->"Each +/− tap is saved as a signed event. Use Reset to begin a new count session.";
            MeasureMode.COUNTER_SNAPSHOT->"Record new totals at each observation time; earlier totals remain separate.";
            MeasureMode.EVENT->"Tap once whenever the event happens. There is no daily expectation."},
            color=DayStyle.subdued,style=MaterialTheme.typography.bodySmall)
        variables.forEachIndexed { index, v ->
            DayPanel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(13.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text("v${index+1} · ${if(v.kind==MeasureKind.CALCULATED)"Calculated" else "Variable"}",modifier=Modifier.weight(1f),fontWeight=FontWeight.Bold)
                        if(variables.size>1 && (!hasHistory || existing?.variables?.none {it.id==v.id}==true))
                            TextButton(onClick={variables=variables.filterIndexed{j,_->j!=index}}){Text("Remove")}
                    }
                    OutlinedTextField(v.name,{change->variables=variables.mapIndexed{j,item->if(j==index)item.copy(name=change) else item}},
                        label={Text("Variable name")},modifier=Modifier.fillMaxWidth(),singleLine=true)
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(v.unit,{value->variables=variables.mapIndexed{j,item->if(j==index)item.copy(unit=value)else item}},
                            label={Text("Unit")},modifier=Modifier.weight(1f),singleLine=true,
                            readOnly=hasHistory && existing?.variables?.any{it.id==v.id}==true)
                        if(mode==MeasureMode.NUMERIC && v.kind!=MeasureKind.CALCULATED) {
                            Column(Modifier.weight(1f)) {
                                Text("Integer",style=MaterialTheme.typography.labelSmall)
                                Switch(checked=v.kind==MeasureKind.INTEGER,
                                    enabled=!(hasHistory && existing?.variables?.any{it.id==v.id}==true),onCheckedChange={yes->
                                    variables=variables.mapIndexed{j,item->if(j==index)item.copy(kind=if(yes)MeasureKind.INTEGER else MeasureKind.DECIMAL,
                                        decimals=if(yes)"0" else "1")else item}
                                })
                            }
                        }
                    }
                    if(v.kind==MeasureKind.CALCULATED) {
                        OutlinedTextField(v.expression,{value->variables=variables.mapIndexed{j,item->if(j==index)item.copy(expression=value)else item}},
                            label={Text("Formula, e.g. v1/(v2^2)")},modifier=Modifier.fillMaxWidth(),
                            readOnly=hasHistory && existing?.variables?.any{it.id==v.id}==true)
                        Text("Inputs refer to variable positions. Inputs must be available at recording time.",style=MaterialTheme.typography.bodySmall,color=DayStyle.subdued)
                    } else {
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(v.min,{value->variables=variables.mapIndexed{j,item->if(j==index)item.copy(min=value)else item}},
                                label={Text("Min (optional)")},modifier=Modifier.weight(1f),keyboardOptions=numericKeyboard,singleLine=true)
                            OutlinedTextField(v.max,{value->variables=variables.mapIndexed{j,item->if(j==index)item.copy(max=value)else item}},
                                label={Text("Max (optional)")},modifier=Modifier.weight(1f),keyboardOptions=numericKeyboard,singleLine=true)
                        }
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(v.step,{value->variables=variables.mapIndexed{j,item->if(j==index)item.copy(step=value)else item}},
                                label={Text("Step")},modifier=Modifier.weight(1f),keyboardOptions=numericKeyboard,singleLine=true)
                            OutlinedTextField(v.decimals,{value->variables=variables.mapIndexed{j,item->if(j==index)item.copy(decimals=value)else item}},
                                label={Text("Decimals")},modifier=Modifier.weight(1f),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),singleLine=true)
                        }
                    }
                    if(mode==MeasureMode.NUMERIC)Row(verticalAlignment=Alignment.CenterVertically) {
                        Checkbox(v.rightAxis,{value->variables=variables.mapIndexed{j,item->if(j==index)item.copy(rightAxis=value)else item}})
                        Text("Plot on right Y axis")
                    }
                }
            }
        }
        if(mode != MeasureMode.EVENT && variables.size<8) {
            OutlinedButton(onClick={variables=variables+MeasureDraft(name="Variable ${variables.size+1}",
                kind=if(mode==MeasureMode.NUMERIC)MeasureKind.DECIMAL else MeasureKind.INTEGER,
                decimals=if(mode==MeasureMode.NUMERIC)"1" else "0")},modifier=Modifier.fillMaxWidth()) {Text("+ Add variable / class")}
            if(mode==MeasureMode.NUMERIC)OutlinedButton(onClick={variables=variables+MeasureDraft(
                name="Calculated ${variables.size+1}",kind=MeasureKind.CALCULATED,
                expression="v1",step="0.1")},modifier=Modifier.fillMaxWidth()){Text("+ Calculated variable")}
        }
        Button(modifier=Modifier.fillMaxWidth().height(50.dp),enabled=!busy,
            onClick={saveDefinition()}) {
            Text(if(mode==MeasureMode.EVENT) { if(existing==null) "Create event logger" else "Save event logger" }
                else if(existing==null) "Create measurement" else "Save measurement")
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun EventLoggerVisual(def: MeasureTracker, events: List<MeasureEvent>) {
    val zone = remember { ZoneId.systemDefault() }
    val counts = remember(events) {
        events.filter { it.kind == "EVENT" }.groupingBy {
            Instant.parse(it.observedAt).atZone(zone).toLocalDate()
        }.eachCount()
    }
    var month by remember(def.id) { mutableStateOf(YearMonth.from(AppDay.now())) }
    val barMax = counts.values.maxOrNull()?.coerceAtLeast(1) ?: 1
    val recentDays = (0..29).map { AppDay.now().minusDays((29 - it).toLong()) }
    val monthLabel = month.month.getDisplayName(java.time.format.TextStyle.FULL, Locale.UK)
    val recent = events.filter { it.kind == "EVENT" }.asReversed().take(5)

    DayPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("EVENT FREQUENCY", fontWeight = FontWeight.Bold, color = DayStyle.teal)
            Text("Each day shows how many times the event was logged.", style = MaterialTheme.typography.bodySmall, color = DayStyle.subdued)
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { month = month.minusMonths(1) }) { Text("‹") }
                Text("${monthLabel} ${month.year}", Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { month = month.plusMonths(1) }) { Text("›") }
            }
            Row {
                listOf("M","T","W","T","F","S","S").forEach {
                    Text(it, Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        style = MaterialTheme.typography.labelSmall, color = DayStyle.subdued)
                }
            }
            repeat(calendarWeekCount(month)) { week ->
                Row(Modifier.fillMaxWidth()) {
                    (0..6).forEach { dow ->
                        val date = calendarDateAt(month, week * 7 + dow)
                        Box(Modifier.weight(1f).padding(2.dp).height(42.dp)) {
                            if (date != null) {
                                val count = counts[date] ?: 0
                                val shade = eventShade(count)
                                Surface(
                                    Modifier.fillMaxSize(),
                                    shape = RoundedCornerShape(7.dp),
                                    color = shade
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center) {
                                        Text("${date.dayOfMonth}", style = MaterialTheme.typography.labelSmall,
                                            color = if (shade.luminance() < .42f) Color.White else DayStyle.ink)
                                        if (count > 0) Text("${count}", style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (shade.luminance() < .42f) Color.White else DayStyle.teal)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Text("Last 30 days", fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth().height(82.dp), horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.Bottom) {
                recentDays.forEach { date ->
                    val count = counts[date] ?: 0
                    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
                        if (count > 0) Box(
                            Modifier.fillMaxWidth().height((8 + 62f * count / barMax).dp)
                                .background(DayStyle.teal, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                        )
                    }
                }
            }
            Text("${counts.values.sum()} events recorded", style = MaterialTheme.typography.bodySmall,
                color = DayStyle.subdued)
            if (recent.isNotEmpty()) {
                Text("Recent events", fontWeight = FontWeight.SemiBold)
                recent.forEach { event ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(event.observedAt.replace('T', ' ').take(16),
                            style = MaterialTheme.typography.labelSmall, color = DayStyle.subdued)
                        Text(event.itemName ?: event.itemId?.let { id -> def.items.firstOrNull { it.id == id }?.name } ?: "Event logged",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

private fun eventShade(count: Int): Color = when {
    count <= 0 -> DayStyle.canvas
    count == 1 -> Color(0xFFD7EAE4)
    count <= 3 -> Color(0xFF9FCFC2)
    count <= 7 -> Color(0xFF4C9B8D)
    else -> DayStyle.teal
}

@Composable
private fun MeasureDetail(def:MeasureTracker,store:Store,revision:Int,busy:Boolean,error:String,
    onBack:()->Unit,onRun:(suspend ()->Unit,()->Unit)->Unit,onEdit:()->Unit,
    onDelete:()->Unit,onExport:()->Unit) {
    val scope=rememberCoroutineScope()
    val context=LocalContext.current
    val counterMutex=remember(def.id){Mutex()}
    var events by remember {mutableStateOf(emptyList<MeasureEvent>())}
    var localRevision by remember {mutableIntStateOf(0)}
    LaunchedEffect(def.id,revision,localRevision) {
        events=withContext(Dispatchers.IO){store.measureEvents(def.id)}
    }
    var warning by remember {mutableStateOf("")}
    var selectedItemIds by remember(def.id) { mutableStateOf(def.items.firstOrNull()?.id?.let { setOf(it) } ?: emptySet()) }
    fun run(onSuccess:()->Unit={},operation:suspend ()->Unit) =
        onRun(operation) {localRevision++;onSuccess()}
    // Counter taps are queued, never silently dropped while an earlier tap writes.
    fun counterEvent(kind:String,variableId:String?=null,delta:Double=0.0) {
        scope.launch {
            try {
                counterMutex.withLock {
                    withContext(Dispatchers.IO) {
                        store.recordMeasurement(MeasureEvent(trackerId=def.id,itemId=selectedItemIds.firstOrNull(),itemIds=selectedItemIds,
                            observedAt=Instant.now().toString(),kind=kind,
                            values=if(variableId==null)emptyMap() else mapOf(variableId to delta)))
                        GridWidget.refresh(context)
                    }
                }
                localRevision++
                warning=""
            }catch(e:Exception){warning=e.message ?: "Counter entry failed"}
        }
    }
    var chart by remember(def.id,def.chartStyle){mutableStateOf(def.chartStyle)}
    var days by remember(def.id){mutableIntStateOf(30)}
    var note by remember(def.id){mutableStateOf("")}
    var observedDay by remember(def.id){mutableStateOf(AppDay.now().toString())}
    var observedTime by remember(def.id){mutableStateOf(LocalTime.now().withSecond(0).withNano(0).toString())}
    val entry=remember(def.id){mutableStateMapOf<String,String>()}
    var deleteConfirm by remember {mutableStateOf<String?>(null)}
    var resetConfirm by remember {mutableStateOf(false)}
    var deleteTrackerConfirm by remember {mutableStateOf(false)}
    var showHistory by remember {mutableStateOf(false)}
    var rename by remember(def.id){mutableStateOf(false)}
    var title by remember(def.id){mutableStateOf(def.name)}
    fun observedInstant():String = LocalDateTime.of(LocalDate.parse(observedDay),LocalTime.parse(observedTime))
        .atZone(ZoneId.systemDefault()).toInstant().toString()
    val latestValues=remember(events) {
        buildMap<String,Double> {events.forEach { e->e.values.forEach { (id,value)->put(id,value) } } }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=16.dp),
        verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            TextButton(onClick=onBack){Text("‹ Back")}
            Text(def.name,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
            TextButton(onClick=onExport){Text("CSV")}
        }
        if (def.mode != MeasureMode.EVENT) DayPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                Text("Schedule & reminders",fontWeight=FontWeight.Bold,color=DayStyle.teal)
                Text(if(def.scheduled)
                    "${def.schedule.description()} · ${def.dailyTimes.joinToString(", ")}${if(def.reminder)" · reminders on" else " · reminders off"}${if(def.paused)" · paused" else ""}"
                    else "Ad hoc · available any time · no scheduled reminders",
                    style=MaterialTheme.typography.bodySmall,color=DayStyle.subdued)
                Button(onClick=onEdit,modifier=Modifier.fillMaxWidth()) {
                    Text(if(def.scheduled)"Edit schedule & reminders" else "Set up schedule")
                }
            }
        }
        Text(when(def.mode){MeasureMode.NUMERIC->"Numeric · ${def.variables.size} variables";
            MeasureMode.COUNTER_CUMULATIVE->"Cumulative counter · each tap is an event";
            MeasureMode.COUNTER_SNAPSHOT->"Cross-sectional counts · each save is a snapshot";
            MeasureMode.EVENT->"Event logger · timestamped taps"},color=DayStyle.subdued)
        if (def.items.isNotEmpty()) {
            Text("Tracked item",fontWeight=FontWeight.SemiBold)
            if (def.selectionMode == SelectionMode.MULTIPLE)
                Text("Choose up to ${SelectionMode.MAX_ITEMS_PER_OCCURRENCE} items per measurement", style=MaterialTheme.typography.bodySmall, color=DayStyle.subdued)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                def.items.forEach { item ->
                    FilterChip(selected=item.id in selectedItemIds,onClick={
                        selectedItemIds = if (def.selectionMode == SelectionMode.ONE) setOf(item.id)
                        else if (item.id in selectedItemIds) selectedItemIds - item.id
                        else if (selectedItemIds.size < SelectionMode.MAX_ITEMS_PER_OCCURRENCE) selectedItemIds + item.id
                        else selectedItemIds
                    },
                        enabled=item.retiredOn==null || item.activeOn(AppDay.now()),label={Text(item.name)})
                }
            }
        }
        if(def.description.isNotEmpty())Text(def.description,color=DayStyle.subdued)
        if (def.mode == MeasureMode.EVENT) EventLoggerVisual(def, events)
        if (rename) {
            OutlinedTextField(title,{title=it},label={Text("Tracker name")},modifier=Modifier.fillMaxWidth())
            Button(enabled=!busy,onClick={run(onSuccess={rename=false}){
                store.saveMeasureTracker(def.copy(name=title));Unit
            }}){Text("Save name")}
        }else TextButton(onClick={rename=true}){Text("Rename")}
        DayPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text(if(def.mode==MeasureMode.EVENT)"Log event" else if(def.mode==MeasureMode.COUNTER_CUMULATIVE)"Counter controls" else "New observation",fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                    if(def.mode==MeasureMode.COUNTER_CUMULATIVE)TextButton(onClick={resetConfirm=true}){Text("Reset")}
                }
                if(def.mode==MeasureMode.EVENT){
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick={
                            val current=runCatching { LocalDate.parse(observedDay) }.getOrDefault(AppDay.now())
                            DatePickerDialog(context,{_,year,month,day->
                                observedDay=LocalDate.of(year,month+1,day).toString()
                            },current.year,current.monthValue-1,current.dayOfMonth).show()
                        },modifier=Modifier.weight(1f)){Text(observedDay)}
                        OutlinedButton(onClick={
                            val current=runCatching { LocalTime.parse(observedTime) }.getOrDefault(LocalTime.now())
                            TimePickerDialog(context,{_,hour,minute->
                                observedTime=LocalTime.of(hour,minute).toString()
                            },current.hour,current.minute,true).show()
                        },modifier=Modifier.weight(1f)){Text(observedTime)}
                    }
                    Text("Choose when it happened, or leave it at now.",style=MaterialTheme.typography.bodySmall,color=DayStyle.subdued)
                } else if(def.mode!=MeasureMode.COUNTER_CUMULATIVE){
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(observedDay,{observedDay=it},label={Text("Date YYYY-MM-DD")},modifier=Modifier.weight(1.5f),singleLine=true)
                        OutlinedTextField(observedTime,{observedTime=it},label={Text("Time HH:mm")},modifier=Modifier.weight(1f),singleLine=true)
                    }
                }
                def.variables.filter{it.kind!=MeasureKind.CALCULATED}.forEach {v->
                    if(def.mode==MeasureMode.COUNTER_CUMULATIVE){
                        val count=MeasurementRules.projectCounter(def.mode,events,v.id).lastOrNull()?.second ?: 0.0
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(v.label,modifier=Modifier.weight(1f),fontWeight=FontWeight.Medium)
                            OutlinedButton(onClick={counterEvent("DELTA",v.id,-v.step)}){Text("−")}
                            Text(String.format(Locale.UK,"%.0f",count),modifier=Modifier.padding(horizontal=12.dp),fontWeight=FontWeight.Bold)
                            Button(onClick={counterEvent("DELTA",v.id,v.step)}){Text("+")}
                        }
                    } else {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                OutlinedTextField(entry[v.id].orEmpty(),{entry[v.id]=it},
                                    label={Text("${v.label}${if(v.unit.isNotBlank())" (${v.unit})" else ""}")},
                                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),
                                    modifier=Modifier.fillMaxWidth(),singleLine=true)
                            }
                            Column {
                                TextButton(onClick={val old=entry[v.id]?.toDoubleOrNull() ?: 0.0
                                    entry[v.id]=String.format(Locale.US,"%.${v.decimals}f",old+v.step)}){Text("+")}
                                TextButton(onClick={val old=entry[v.id]?.toDoubleOrNull() ?: 0.0
                                    entry[v.id]=String.format(Locale.US,"%.${v.decimals}f",old-v.step)}){Text("−")}
                                TextButton(onClick={val old=entry[v.id]?.toDoubleOrNull() ?: 0.0
                                    entry[v.id]=(-old).toString()}){Text("±")}
                            }
                        }
                    }
                }
                if(def.mode==MeasureMode.NUMERIC){
                    val entered=entry.mapNotNull {(id,text)-> text.toDoubleOrNull()?.let{id to it}}.toMap()
                    val derived=runCatching{MeasurementRules.calculated(def,latestValues+entered)}.getOrDefault(emptyMap())
                    def.variables.filter{it.kind==MeasureKind.CALCULATED}.forEach {v->
                        Text("${v.label}: ${derived[v.id]?.toString() ?: "—"} ${v.unit} (calculated)",color=DayStyle.teal)
                    }
                }
                if(def.mode!=MeasureMode.COUNTER_CUMULATIVE) {
                    OutlinedTextField(note,{note=it},label={Text("Note (optional)")},modifier=Modifier.fillMaxWidth())
                    Button(modifier=Modifier.fillMaxWidth(),enabled=!busy,onClick={
                        try {
                            val date=LocalDate.parse(observedDay)
                            require(def.mode==MeasureMode.EVENT || def.allowPastEntries || !date.isBefore(AppDay.now())) {
                                "Past measurement entries are disabled for this tracker"
                            }
                            require(def.mode==MeasureMode.EVENT || def.allowFutureEntries || !date.isAfter(AppDay.now())) {
                                "Future measurement entries are disabled for this tracker"
                            }
                            val time=observedInstant()
                            val observedMillis=Instant.parse(time).toEpochMilli()
                            val values=entry.mapNotNull {(id,text)->
                                if(text.isBlank())null else (text.toDoubleOrNull() ?: error("Invalid numeric value: $text")).let{id to it}
                            }.toMap()
                            if(def.mode!=MeasureMode.EVENT) require(values.isNotEmpty()){"Enter at least one reading"}
                            def.variables.forEach{v->values[v.id]?.let{MeasurementRules.validateValue(v,it)}}
                            val previous=events.filter{Instant.parse(it.observedAt).toEpochMilli()<=observedMillis}
                                .flatMap {event->event.values.map {(id,value)->Triple(id,event.observedAt,value)}}
                                .groupBy {it.first}.mapValues{(_,list)->list.maxBy{it.second}.third}
                            val final=if(def.mode==MeasureMode.NUMERIC)MeasurementRules.calculated(def,previous+values)
                                .filterKeys{it in values || def.variables.any{v->v.id==it && v.kind==MeasureKind.CALCULATED}}
                                else values
                            val result=MeasureEvent(trackerId=def.id,itemId=selectedItemIds.firstOrNull(),itemIds=selectedItemIds,observedAt=time,note=note,
                                kind=when(def.mode){MeasureMode.NUMERIC->"OBSERVATION";MeasureMode.EVENT->"EVENT";else->"SNAPSHOT"},values=final)
                            run(onSuccess={
                                warning="";note="";entry.clear()
                                if(def.mode==MeasureMode.EVENT) {
                                    val now=LocalDateTime.now()
                                    observedDay=AppDay.now().toString()
                                    observedTime=now.toLocalTime().withSecond(0).withNano(0).toString()
                                }
                            }) {
                                store.recordMeasurement(result)
                            }
                        }catch(e:Exception){warning=e.message?:"Invalid observation"}
                    }){Text(when(def.mode){MeasureMode.EVENT->"Log event";MeasureMode.COUNTER_SNAPSHOT->"Save count snapshot";else->"Save reading"})}
                }
                if(warning.isNotBlank())Text(warning,color=DayStyle.error)
            }
        }
        if(def.scheduled){
            DayPanel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    Text("Scheduled measurements today",fontWeight=FontWeight.Bold)
                    if(def.paused) Text("Paused · records preserved",color=DayStyle.subdued)
                    else if(!def.schedule.dueOn(AppDay.now()))
                        Text("No measurement scheduled for today",color=DayStyle.subdued)
                    else{
                        var completedTimes by remember(def.id,revision,localRevision){mutableStateOf(emptySet<LocalTime>())}
                        LaunchedEffect(def.id,revision,localRevision){
                            completedTimes=withContext(Dispatchers.IO){store.measureCompleted(def.id,AppDay.now())}
                        }
                        def.dailyTimes.forEach {time->
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                Text(time.toString(),modifier=Modifier.weight(1f))
                                if(time in completedTimes) Text("Recorded",color=DayStyle.teal)
                                else OutlinedButton(onClick={
                                    context.startActivity(Intent(context,MeasureQuickEntryActivity::class.java)
                                        .putExtra(MeasureQuickEntryActivity.MEASURE_ID,def.id)
                                        .putExtra(MeasureQuickEntryActivity.MEASURE_TIME,time.toString())
                                        .putExtra(MeasureQuickEntryActivity.DAY,AppDay.now().toString())
                                        .putExtra(MeasureQuickEntryActivity.MANUAL,true))
                                }) { Text("Record") }
                            }
                        }
                    }
                }
            }
        }
        if(resetConfirm) AlertDialog(onDismissRequest={resetConfirm=false},
            title={Text("Reset running count?")},
            text={Text("Current counts reset to zero. Prior adjustments remain in your history and export.")},
            confirmButton={TextButton(onClick={resetConfirm=false;counterEvent("RESET")}){Text("Reset")}},
            dismissButton={TextButton(onClick={resetConfirm=false}){Text("Cancel")}})
        if (def.mode != MeasureMode.EVENT) DayPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text("Visualisation",fontWeight=FontWeight.Bold)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                    MeasureChartPreferences.formats.forEach { choice ->
                        FilterChip(selected=chart==choice,onClick={
                            if(chart!=choice) {
                                chart=choice
                                run { store.saveMeasureTracker(def.copy(chartStyle=choice));Unit }
                            }
                        },label={Text(choice)})
                    }
                }
                Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                    listOf(7,30,90,365,0).forEach{period->FilterChip(selected=days==period,onClick={days=period},
                        label={Text(if(period==0)"All" else "${period}d")})}
                }
                Canvas(Modifier.fillMaxWidth().height(265.dp)) {
                    drawIntoCanvas {canvas->MeasureCharts.draw(canvas.nativeCanvas,size.width,size.height,def,events,chart,days)}
                }
                Text("Axis limits follow configured Min/Max (with a shared range for variables on the same axis). " +
                    "Readings outside configured limits are kept but clipped in charts. " +
                    "This display format is saved as the tracker default.",
                    style=MaterialTheme.typography.bodySmall,color=DayStyle.subdued)
            }
        }
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text("History · ${events.count{it.kind!="RESET"}} events",modifier=Modifier.weight(1f),fontWeight=FontWeight.Bold)
            TextButton(onClick={showHistory=!showHistory}){Text(if(showHistory)"Hide" else "Show")}
        }
        if(showHistory)events.asReversed().take(50).forEach {event->
            Row(Modifier.fillMaxWidth().padding(vertical=3.dp),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(event.observedAt.replace('T',' ').take(16),style=MaterialTheme.typography.labelSmall)
                    Text(if(event.kind=="RESET")"Counter reset" else if(event.kind=="EVENT")"Event logged" else event.values.entries.joinToString(" · ") {(id,value)->
                        "${def.variables.firstOrNull{it.id==id}?.label ?: id}: $value"},style=MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick={deleteConfirm=event.id}){Text("Delete")}
            }
        }
        if(deleteConfirm!=null)AlertDialog(onDismissRequest={deleteConfirm=null},
            title={Text(if(def.mode==MeasureMode.EVENT) "Delete event?" else "Delete observation?")},
            text={Text(if(def.mode==MeasureMode.EVENT) "This cannot be undone." else "This cannot be undone. A counter will be recalculated without this event.")},
            confirmButton={TextButton(onClick={val id=deleteConfirm!!;deleteConfirm=null;run{store.deleteMeasurementEvent(id)}}){Text("Delete")}},
            dismissButton={TextButton(onClick={deleteConfirm=null}){Text("Cancel")}})
        HorizontalDivider()
        OutlinedButton(onClick=onEdit,modifier=Modifier.fillMaxWidth()){
            Text(if(def.mode==MeasureMode.EVENT) "Edit event logger" else "Edit schedule, variables & display")
        }
        TextButton(onClick={deleteTrackerConfirm=true}){Text("Delete this measurement",color=DayStyle.error)}
        if(deleteTrackerConfirm)AlertDialog(onDismissRequest={deleteTrackerConfirm=false},
            title={Text("Delete entire measurement?")},
            text={Text("All readings, count events and calculated values will be deleted permanently. Make a JSON backup first.")},
            confirmButton={TextButton(onClick={deleteTrackerConfirm=false;onDelete()}){Text("Delete permanently",color=DayStyle.error)}},
            dismissButton={TextButton(onClick={deleteTrackerConfirm=false}){Text("Cancel")}})
        if(error.isNotBlank())Text(error,color=DayStyle.error)
        Spacer(Modifier.height(24.dp))
    }
}
