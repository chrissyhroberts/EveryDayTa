package com.everydayta.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

enum class CreationRecordKind { SCORE, MEASUREMENT, COUNTER, EVENT, FIXED_COURSE }
enum class CreationCadence { AD_HOC, REPEATING, FIXED_PLAN }
enum class CounterBehaviour { RUNNING_TOTAL, SNAPSHOT }

data class CreationDraft(
    val recordKind: CreationRecordKind,
    val cadence: CreationCadence,
    val reminders: Boolean,
    val selectionMode: SelectionMode = SelectionMode.ONE,
    val counterBehaviour: CounterBehaviour = CounterBehaviour.RUNNING_TOTAL
)

private data class CreationChoice(val title: String, val description: String)

@Composable
fun NewThingWizard(onCancel: () -> Unit, onContinue: (CreationDraft) -> Unit) {
    var kind by remember { mutableStateOf<CreationRecordKind?>(null) }
    var cadence by remember { mutableStateOf<CreationCadence?>(null) }
    var reminders by remember { mutableStateOf(false) }
    var selectionMode by remember { mutableStateOf(SelectionMode.ONE) }
    var counterBehaviour by remember { mutableStateOf(CounterBehaviour.RUNNING_TOTAL) }
    var step by remember { mutableIntStateOf(0) }
    val selectedKind = kind
    val kindChoices = listOf(
        CreationRecordKind.SCORE to CreationChoice("Score or state", "A daily check-in such as mood, symptoms, or done/not done."),
        CreationRecordKind.MEASUREMENT to CreationChoice("Measured value", "A reading with one or more numbers, such as blood pressure or weight."),
        CreationRecordKind.COUNTER to CreationChoice("Count", "Record either a running total or a current total."),
        CreationRecordKind.EVENT to CreationChoice("Event", "Tap when something happens. Every tap records its exact date and time."),
        CreationRecordKind.FIXED_COURSE to CreationChoice("Fixed plan", "A staged course with its own dates, times, and reminders.")
    )
    fun next() {
        when (step) {
            0 -> if (kind != null) step = 1
            1 -> if (cadence != null) step = if (selectedKind == CreationRecordKind.EVENT || selectedKind == CreationRecordKind.FIXED_COURSE) 3 else 2
            2 -> step = 3
            else -> selectedKind?.let { onContinue(CreationDraft(it, cadence!!, reminders, selectionMode, counterBehaviour)) }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Create something", style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold), color = DayStyle.ink)
                Text("Step ${step + 1} of ${if (selectedKind == CreationRecordKind.EVENT || selectedKind == CreationRecordKind.FIXED_COURSE) 3 else 4}", color = DayStyle.subdued)
            }
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
        when (step) {
            0 -> {
                WizardHeading("WHAT ARE YOU RECORDING?", "Choose the meaning of one record. You can refine its name and fields next.")
                kindChoices.forEach { (choiceKind, choice) -> WizardChoice(choice.title, choice.description, selectedKind == choiceKind) {
                    kind = choiceKind
                    cadence = when (choiceKind) {
                        CreationRecordKind.EVENT -> CreationCadence.AD_HOC
                        CreationRecordKind.FIXED_COURSE -> CreationCadence.FIXED_PLAN
                        else -> null
                    }
                    reminders = false
                    selectionMode = SelectionMode.ONE
                    counterBehaviour = CounterBehaviour.RUNNING_TOTAL
                } }
            }
            1 -> {
                WizardHeading("WHEN CAN IT HAPPEN?", "This controls whether the app creates due times or simply waits for you to record something.")
                val choices = when (selectedKind) {
                    CreationRecordKind.EVENT -> listOf(CreationCadence.AD_HOC to CreationChoice("Whenever it happens", "No schedule and no reminders. One event is logged per tap."))
                    CreationRecordKind.FIXED_COURSE -> listOf(CreationCadence.FIXED_PLAN to CreationChoice("As part of a fixed plan", "The plan editor owns stages, dates, times, and reminders."))
                    CreationRecordKind.SCORE -> listOf(CreationCadence.REPEATING to CreationChoice("On a repeating schedule", "Create expected check-ins, with optional reminders."))
                    null -> emptyList()
                    else -> listOf(CreationCadence.AD_HOC to CreationChoice("Whenever I choose", "No due time. Record whenever a reading or count is available."), CreationCadence.REPEATING to CreationChoice("On a repeating schedule", "Create expected times, with optional reminders."))
                }
                choices.forEach { (choiceCadence, choice) -> WizardChoice(choice.title, choice.description, cadence == choiceCadence) { cadence = choiceCadence; if (choiceCadence == CreationCadence.AD_HOC) reminders = false } }
                if (cadence == CreationCadence.REPEATING) ReminderChoice(reminders) { reminders = it }
                if (cadence == CreationCadence.FIXED_PLAN) Text("Reminders are configured inside the plan editor.", color = DayStyle.subdued, style = MaterialTheme.typography.bodySmall)
            }
            2 -> {
                WizardHeading("HOW MANY ITEMS PER RECORD?", "Use one for a single choice. Use multiple when one occurrence can include several named items.")
                WizardChoice("Select one", "One item is recorded for each occurrence.", selectionMode == SelectionMode.ONE) { selectionMode = SelectionMode.ONE }
                WizardChoice("Select multiple", "Select up to four items for one occurrence.", selectionMode == SelectionMode.MULTIPLE) { selectionMode = SelectionMode.MULTIPLE }
                if (selectedKind == CreationRecordKind.COUNTER) {
                    Spacer(Modifier.height(4.dp))
                    WizardHeading("WHAT DOES THE COUNT MEAN?", "Choose how each saved record should behave.")
                    WizardChoice("Running total", "Each tap changes the ongoing total.", counterBehaviour == CounterBehaviour.RUNNING_TOTAL) { counterBehaviour = CounterBehaviour.RUNNING_TOTAL }
                    WizardChoice("Current total", "Each save records a separate snapshot of the total.", counterBehaviour == CounterBehaviour.SNAPSHOT) { counterBehaviour = CounterBehaviour.SNAPSHOT }
                }
            }
            3 -> {
                WizardHeading("READY TO EDIT", "The next screen is the real editor. Give it a name, define its items, and save when it matches what you want.")
                val summary = when (selectedKind) {
                    CreationRecordKind.EVENT -> "Ad hoc event · one item per tap"
                    CreationRecordKind.FIXED_COURSE -> "Fixed plan · stages and reminders in the plan editor"
                    CreationRecordKind.COUNTER -> "${if (cadence == CreationCadence.REPEATING) "Repeating" else "Ad hoc"} · ${if (counterBehaviour == CounterBehaviour.RUNNING_TOTAL) "running total" else "total reading"} · ${if (reminders) "reminders on" else "reminders off"} · ${if (selectionMode == SelectionMode.MULTIPLE) "up to 4 items" else "one item"}"
                    else -> "${if (cadence == CreationCadence.REPEATING) "Repeating" else "Ad hoc"} · ${if (reminders) "reminders on" else "reminders off"} · ${if (selectionMode == SelectionMode.MULTIPLE) "up to 4 items" else "one item"}"
                }
                DayPanel(Modifier.fillMaxWidth()) { Text(summary, Modifier.padding(16.dp), fontWeight = FontWeight.SemiBold, color = DayStyle.teal) }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (step > 0) OutlinedButton(onClick = { step-- }, modifier = Modifier.weight(1f)) { Text("Back") }
            Button(onClick = { next() }, enabled = when (step) { 0 -> kind != null; 1 -> cadence != null; else -> true }, modifier = Modifier.weight(1f)) { Text(if (step == 3) "Open editor" else "Continue") }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable private fun WizardHeading(title: String, description: String) {
    Text(title, style = MaterialTheme.typography.labelSmall, color = DayStyle.teal, fontWeight = FontWeight.Bold)
    Text(description, style = MaterialTheme.typography.bodySmall, color = DayStyle.subdued)
}

@Composable private fun WizardChoice(title: String, description: String, selected: Boolean, onClick: () -> Unit) {
    Surface(Modifier.fillMaxWidth().clickable(onClick = onClick), shape = RoundedCornerShape(16.dp), color = if (selected) DayStyle.paleTeal else DayStyle.surface, border = androidx.compose.foundation.BorderStroke(if (selected) 2.dp else 1.dp, if (selected) DayStyle.teal else DayStyle.outline)) {
        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
            Text(description, color = DayStyle.subdued, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable private fun ReminderChoice(enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text("Remind me", fontWeight = FontWeight.SemiBold); Text("You can fine-tune times in the editor.", color = DayStyle.subdued, style = MaterialTheme.typography.bodySmall) }
        Switch(checked = enabled, onCheckedChange = onChange)
    }
}
