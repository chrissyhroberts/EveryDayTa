package com.everydayta.app

import android.app.TimePickerDialog
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalTime

private val defaultLabels = presetLabels(0)


@Composable
fun TrackerEditor(
    existing: Tracker?,
    canEditLabels: Boolean,
    initialReminder: Boolean = false,
    initialSelectionMode: SelectionMode = SelectionMode.ONE,
    existingNames: List<Pair<Long, String>> = emptyList(),
    onCancel: () -> Unit,
    onSave: (Tracker) -> Unit,
    onDelete: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val identity = existing?.uuid
    var name by remember(identity) { mutableStateOf(existing?.name ?: "") }
    val labels = remember(identity) {
        mutableStateListOf<String>().apply { addAll(existing?.labels ?: defaultLabels) }
    }
    val itemNames = remember(identity) {
        mutableStateListOf<String>().apply { addAll(existing?.itemNames ?: (existing?.labels ?: defaultLabels)) }
    }
    LaunchedEffect(labels.toList()) {
        if (existing == null) {
            itemNames.clear()
            itemNames.addAll(labels)
        }
    }
    var retiredLabels by remember(identity) { mutableStateOf(existing?.retiredLabelIndices ?: emptySet()) }
    var selectionMode by remember(identity) { mutableStateOf(existing?.selectionMode ?: initialSelectionMode) }
    // Presets are conveniences: actual stored values are always explicit ordered labels.
    var preset by remember(identity) {
        mutableIntStateOf(
            when (existing?.scaleType) {
                null, ScaleSemantics.LIKERT -> 0
                ScaleSemantics.ZERO_TO_TEN -> 1
                ScaleSemantics.DONE_NOT_DONE -> 2
                else -> 3
            }
        )
    }
    var expandLabels by remember(identity) { mutableStateOf(false) }
    var palette by remember(identity) { mutableIntStateOf(existing?.palette ?: 0) }
    var reminder by remember(identity) { mutableStateOf(existing?.reminder ?: initialReminder) }
    var missedReminders by remember(identity) { mutableStateOf(existing?.missedReminders ?: initialReminder) }
    var reminderMessage by remember(identity) { mutableStateOf(existing?.reminderMessage.orEmpty()) }
    var paused by remember(identity) { mutableStateOf(existing?.paused ?: false) }
    var allowPastEntries by remember(identity) { mutableStateOf(existing?.allowPastEntries ?: true) }
    var allowFutureEntries by remember(identity) { mutableStateOf(existing?.allowFutureEntries ?: false) }
    val dailyTimes = remember(identity) { mutableStateListOf<LocalTime>().apply {
        addAll(existing?.recordingTimes() ?: listOf(LocalTime.of(20,0)))
    } }
    val hour = dailyTimes.first().hour
    val minute = dailyTimes.first().minute
    var schedule by remember(identity) { mutableStateOf(existing?.schedule ?: RecordingSchedule.DAILY) }
    var attempted by remember(identity) { mutableStateOf(false) }
    var confirmDelete by remember(identity) { mutableStateOf(false) }

    val duplicateName = !TrackerNameRules.isUnique(name, existingNames, existing?.id ?: 0L)
    val problem = trackerFormError(name, labels) ?: if (duplicateName)
        "A tracker with this name already exists." else null
    val time = "%02d:%02d".format(hour, minute)
    val timesValid = runCatching { DailySlotRules.validate(dailyTimes.toList()) }.isSuccess
    val timeError = if (timesValid) null else "Choose 1–4 different times."
    val selectionError = if (selectionMode == SelectionMode.MULTIPLE && dailyTimes.size > 1)
        "Select one item when this tracker has multiple daily times." else null

    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(if (existing == null) "Make it yours" else "Tracker settings",
                        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                        color = DayStyle.ink)
                    Text(
                        if (existing == null) "Choose what to track and how you want to record it."
                        else "Update how this tracker looks and when it reminds you.",
                        color = DayStyle.subdued, style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            item {
                if (existing != null) {
                    DayPanel(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            EditorSectionTitle("03", "Tracked items")
                            Text("Add new items or retire old ones without changing historical scores. Retired items disappear from future entry screens but remain in history.",
                                style = MaterialTheme.typography.bodySmall, color = DayStyle.subdued)
                            labels.forEachIndexed { index, label ->
                                Row(verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Column(Modifier.weight(1f)) {
                                        OutlinedTextField(
                                            value = itemNames.getOrNull(index) ?: label,
                                            onValueChange = { value -> itemNames[index] = value },
                                            enabled = index !in retiredLabels,
                                            label = { Text("Item name") },
                                            singleLine = true
                                        )
                                        if (index in retiredLabels) Text("Retired", style = MaterialTheme.typography.labelSmall, color = DayStyle.subdued)
                                    }
                                    if (index in retiredLabels) TextButton(onClick = {
                                        retiredLabels = retiredLabels - index
                                    }) { Text("Restore") } else OutlinedButton(
                                        enabled = retiredLabels.size < labels.size - 1,
                                        onClick = { retiredLabels = retiredLabels + index }) { Text("Retire") }
                                }
                            }
                            OutlinedButton(enabled = labels.size < 11, onClick = {
                                labels.add("New item ${labels.size + 1}")
                                itemNames.add("New item ${itemNames.size + 1}")
                                preset = 3
                            }, modifier = Modifier.fillMaxWidth()) { Text("+ Add tracked item") }
                            Text("How many can be recorded at once?", fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected=selectionMode==SelectionMode.ONE,
                                    onClick={selectionMode=SelectionMode.ONE},label={Text("Select one")})
                                FilterChip(selected=selectionMode==SelectionMode.MULTIPLE,
                                    enabled=dailyTimes.size == 1,
                                    onClick={selectionMode=SelectionMode.MULTIPLE},label={Text("Select multiple")})
                            }
                            Text(if(selectionMode==SelectionMode.ONE) "One tracked item is recorded for each occurrence."
                                else "Up to ${SelectionMode.MAX_ITEMS_PER_OCCURRENCE} active tracked items can be recorded for each occurrence.",
                                style=MaterialTheme.typography.bodySmall,color=DayStyle.subdued)
                            if (dailyTimes.size > 1) Text("Multiple selection is available when there is one daily time.",
                                style=MaterialTheme.typography.bodySmall,color=DayStyle.subdued)
                        }
                    }
                }
            }
            item {
                DayPanel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        EditorSectionTitle("01", "What are we tracking?")
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            isError = attempted && (name.isBlank() || name.trim().length > 200 || duplicateName),
                            label = { Text("Tracker name") },
                            placeholder = { Text("e.g. Energy, mood, pain, exercise") },
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
                        )
                        if (duplicateName) Text("A tracker with this name already exists.",
                            color = DayStyle.error, style = MaterialTheme.typography.bodySmall)
                        Text("You'll see this name on your home screen and calendar.",
                            color = DayStyle.subdued, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                DayPanel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        EditorSectionTitle("02", "How will you score it?")
                        Text("START WITH A SCALE", style = MaterialTheme.typography.labelSmall,
                            color = DayStyle.subdued, letterSpacing = 1.sp)
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("Likert", "0–10", "Done / Not done", "Custom").forEachIndexed { index, title ->
                                val chosen = preset == index
                                Surface(
                                    modifier = Modifier.widthIn(min = 87.dp).heightIn(min = 46.dp)
                                        .clickable(enabled = canEditLabels) {
                                            preset = index
                                            labels.clear()
                                            labels.addAll(presetLabels(index))
                                            expandLabels = index == 3
                                        },
                                    shape = RoundedCornerShape(13.dp),
                                    color = if (chosen) DayStyle.paleTeal else DayStyle.surface,
                                    border = BorderStroke(if (chosen) 2.dp else 1.dp,
                                        if (chosen) DayStyle.teal else DayStyle.outline)
                                ) {
                                    Box(Modifier.padding(12.dp), contentAlignment = Alignment.Center) {
                                        Text(title, fontWeight = if (chosen) FontWeight.Bold else FontWeight.Medium,
                                            color = if (chosen) DayStyle.teal else DayStyle.ink)
                                    }
                                }
                            }
                        }
                        if (preset == 3 && canEditLabels) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Number of levels", modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium)
                                OutlinedButton(onClick = { if (labels.size > 2) labels.removeAt(labels.lastIndex) },
                                    modifier = Modifier.size(44.dp), contentPadding = PaddingValues(0.dp),
                                    enabled = labels.size > 2) { Text("−", fontSize = 24.sp) }
                                Text("${labels.size}", Modifier.width(44.dp), textAlign = TextAlign.Center,
                                    fontWeight = FontWeight.Bold)
                                OutlinedButton(onClick = { if (labels.size < 11) labels.add("Level ${labels.size + 1}") },
                                    modifier = Modifier.size(44.dp), contentPadding = PaddingValues(0.dp),
                                    enabled = labels.size < 11) { Text("+", fontSize = 22.sp) }
                            }
                        }
                        Text(if (preset == 1) "Scores 0–10 · 11 choices" else "${labels.size} choices · from lowest to highest",
                            color = DayStyle.subdued, style = MaterialTheme.typography.bodySmall)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            labels.forEachIndexed { i, _ ->
                                Box(Modifier.weight(1f).height(26.dp)
                                    .background(Color(Palettes.colorFor(palette, i + 1, labels.size)),
                                        RoundedCornerShape(5.dp)))
                            }
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(labels.firstOrNull().orEmpty(), color = DayStyle.subdued,
                                style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                            Text(labels.lastOrNull().orEmpty(), color = DayStyle.subdued,
                                style = MaterialTheme.typography.labelMedium)
                        }
                        if (canEditLabels) {
                            TextButton(onClick = { expandLabels = !expandLabels },
                                contentPadding = PaddingValues(0.dp)) {
                                Text(if (expandLabels) "Hide level labels  ↑" else "Edit level labels  ↓")
                            }
                            if (expandLabels) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    labels.indices.forEach { index ->
                                        Row(verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Box(Modifier.size(16.dp).background(
                                                Color(Palettes.colorFor(palette, index + 1, labels.size)),
                                                CircleShape))
                                            OutlinedTextField(
                                                value = labels[index],
                                                onValueChange = {
                                                    labels[index] = it
                                                    if ((preset == 0 && labels != ScaleSemantics.likertLabels) ||
                                                        (preset == 1 && labels != ScaleSemantics.zeroToTenLabels) ||
                                                        (preset == 2 && labels != ScaleSemantics.doneNotDoneLabels)) {
                                                        preset = 3
                                                    }
                                                },
                                                modifier = Modifier.weight(1f),
                                                singleLine = true,
                                                shape = RoundedCornerShape(12.dp),
                                                label = { Text(if (preset == 1) "Score $index" else "Level ${index + 1}") }
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            Text("Scoring labels are locked for existing trackers to protect recorded history.",
                                color = DayStyle.subdued, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            item {
                DayPanel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                        EditorSectionTitle("03", "Choose your colours")
                        Text("Each score gets a shade, making patterns visible at a glance.",
                            color = DayStyle.subdued, style = MaterialTheme.typography.bodySmall)
                        (0..2).forEach { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                (0..1).forEach { col ->
                                    val i = row * 2 + col
                                    if (i < Palettes.names.size) {
                                        PaletteOption(i, palette == i, Modifier.weight(1f)) { palette = i }
                                    } else Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
            item {
                DayPanel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        EditorSectionTitle("04", "A gentle reminder")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Daily check-in", fontWeight = FontWeight.SemiBold)
                                Text("An optional nudge to record your day.", color = DayStyle.subdued,
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(checked = reminder, onCheckedChange = { reminder = it })
                        }
                        Text("How many entries each day?", fontWeight = FontWeight.SemiBold)
                        Text("Each time is recorded separately. One time keeps the familiar whole-day square; two split diagonally; three or four use quadrants.",
                            style = MaterialTheme.typography.bodySmall, color = DayStyle.subdued)
                        dailyTimes.toList().forEachIndexed { index, slotTime ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                Text("${index+1}", modifier = Modifier.width(22.dp))
                                OutlinedButton(onClick = {
                                    TimePickerDialog(context, { _, h, m ->
                                        dailyTimes[index] = LocalTime.of(h,m)
                                        // An ad-hoc change need not be entered in time order.
                                        val ordered=dailyTimes.sorted()
                                        dailyTimes.clear();dailyTimes.addAll(ordered)
                                    }, slotTime.hour, slotTime.minute, true).show()
                                }, modifier = Modifier.weight(1f)) {
                                    Text(slotTime.toString())
                                }
                                if (dailyTimes.size > 1) TextButton(onClick = {
                                    dailyTimes.removeAt(index)
                                }) { Text("Remove") }
                            }
                        }
                        if (dailyTimes.size < 4) OutlinedButton(
                            enabled = dailyTimes.last() != LocalTime.of(23,59),onClick = {
                            val next = dailyTimes.last().plusHours(if (dailyTimes.last().hour < 20) 4 else 1)
                            dailyTimes.add(next)
                        }) { Text("+ Add daily time") }
                        if (timeError != null) Text(timeError, color = DayStyle.error,
                            style = MaterialTheme.typography.bodySmall)
                        if (existing != null) Text("Change these times whenever your routine changes. The new schedule starts today; older dates and recorded times remain unchanged.",
                            style = MaterialTheme.typography.bodySmall,color=DayStyle.subdued)
                        if (reminder) {
                            OutlinedTextField(
                                value = reminderMessage, onValueChange = { reminderMessage = it.take(240) },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Custom notification message") },
                                placeholder = { Text("e.g. How is your energy today?") },
                                supportingText = { Text("Optional · ${reminderMessage.length}/240 characters") },
                                minLines = 2, maxLines = 3
                            )

                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Missed-entry reminders", fontWeight = FontWeight.SemiBold)
                                Text("After the 03:00 day boundary, remind me when this scheduled tracker has no entry. Turn this off for optional or ad-hoc use.",
                                    color = DayStyle.subdued, style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(
                                checked = missedReminders,
                                onCheckedChange = { missedReminders = it }
                            )
                        }
                    }
                }
            }
            item {
                DayPanel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        EditorSectionTitle("05", "When is an entry due?")
                        Text("Edit this whenever your routine changes. Changes start today; previous schedules and observations remain available.",
                            style = MaterialTheme.typography.bodySmall, color = DayStyle.subdued)
                        RecordingScheduleEditor(schedule) { schedule = it }
                    }
                }
            }
            item {
                DayPanel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        EditorSectionTitle("07", "Tracker status")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(if (paused) "Paused" else "Active", fontWeight = FontWeight.SemiBold)
                                Text(if (paused) "Saved history is kept. Check-ins and reminders are paused."
                                    else "Included in scheduled check-ins and reminders.",
                                    style = MaterialTheme.typography.bodySmall, color = DayStyle.subdued)
                            }
                            Switch(checked = !paused, onCheckedChange = { paused = !it })
                        }
                    }
                }
            }
            item {
                DayPanel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        EditorSectionTitle("06", "Which dates can be edited?")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Past dates", fontWeight = FontWeight.SemiBold)
                                Text("Allow entering or correcting earlier days.",
                                    style = MaterialTheme.typography.bodySmall, color = DayStyle.subdued)
                            }
                            Switch(checked = allowPastEntries, onCheckedChange = { allowPastEntries = it })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Future dates", fontWeight = FontWeight.SemiBold)
                                Text("Allow scores on upcoming days.",
                                    style = MaterialTheme.typography.bodySmall, color = DayStyle.subdued)
                            }
                            Switch(checked = allowFutureEntries, onCheckedChange = { allowFutureEntries = it })
                        }
                        Text("These controls never hide or delete saved observations. Today is always editable.",
                            style = MaterialTheme.typography.bodySmall, color = DayStyle.subdued)
                    }
                }
            }
        }
        Surface(color = DayStyle.surface, shadowElevation = 12.dp) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (attempted && (problem != null || timeError != null || selectionError != null)) {
                    Text(problem ?: timeError ?: selectionError.orEmpty(), color = DayStyle.error, style = MaterialTheme.typography.bodySmall)
                }
                if (existing != null && onDelete != null) {
                    OutlinedButton(
                        onClick = { confirmDelete = true },
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(15.dp)
                    ) { Text("Delete tracker", color = MaterialTheme.colorScheme.error) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f).height(52.dp),
                        shape = RoundedCornerShape(15.dp)) { Text("Cancel") }
                    Button(
                        onClick = {
                            attempted = true
                            if (problem == null && timeError == null && selectionError == null) {
                                onSave(Tracker(existing?.id ?: 0L, name.trim(), labels.toList(),
                                    palette, hour, minute, reminder,
                                    existing?.uuid ?: java.util.UUID.randomUUID().toString(),
                                    allowPastEntries, allowFutureEntries, schedule, paused, reminderMessage.trim(),
                                    when (preset) {
                                        0 -> ScaleSemantics.LIKERT
                                        1 -> ScaleSemantics.ZERO_TO_TEN
                                        2 -> ScaleSemantics.DONE_NOT_DONE
                                        else -> ScaleSemantics.CUSTOM
                                    }, dailyTimes = if (dailyTimes.size == 1) emptyList() else dailyTimes.toList(),
                                    retiredLabelIndices = retiredLabels, itemNames = itemNames.toList(),
                                    selectionMode = selectionMode, missedReminders = missedReminders))
                            }
                        },
                        modifier = Modifier.weight(1.5f).height(52.dp),
                        shape = RoundedCornerShape(15.dp)
                    ) { Text(if (existing == null) "Create tracker" else "Save changes",
                        fontWeight = FontWeight.Bold) }
                }
            }
        }
        if (confirmDelete && existing != null && onDelete != null) {
            AlertDialog(
                onDismissRequest = { confirmDelete = false },
                title = { Text("Delete ${existing.name} permanently?") },
                text = {
                    Text("This deletes the tracker, its recorded entries, course outcomes and history. It also removes the tracker from groups. Export a JSON backup first if you may need this data again.")
                },
                confirmButton = {
                    TextButton(onClick = {
                        confirmDelete = false
                        onDelete()
                    }) { Text("Delete permanently", color = DayStyle.error) }
                },
                dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
            )
        }
    }
}

@Composable
private fun EditorSectionTitle(number: String, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(shape = CircleShape, color = DayStyle.paleTeal) {
            Text(number, Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                style = MaterialTheme.typography.labelMedium, color = DayStyle.teal,
                fontWeight = FontWeight.Bold)
        }
        Text(title, style = MaterialTheme.typography.titleMedium,
            color = DayStyle.ink, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun PaletteOption(index: Int, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) DayStyle.paleTeal else Color.White,
        border = BorderStroke(if (selected) 2.dp else 1.dp,
            if (selected) DayStyle.teal else DayStyle.outline)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Palettes.shades[index].forEach { shade ->
                    Box(Modifier.weight(1f).height(24.dp)
                        .background(Color(shade.toInt()), RoundedCornerShape(4.dp)))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(Palettes.names[index], modifier = Modifier.weight(1f),
                    color = DayStyle.ink, style = MaterialTheme.typography.labelLarge)
                if (selected) Text("✓", color = DayStyle.teal, fontWeight = FontWeight.Bold)
            }
        }
    }
}
