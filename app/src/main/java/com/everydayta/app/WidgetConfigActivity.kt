package com.everydayta.app

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class WidgetConfigActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID)
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        setResult(Activity.RESULT_CANCELED)
        val prefs = getSharedPreferences("widget_config", MODE_PRIVATE)
        setAppLockedContent { EveryDayTaTheme {
            val options by produceState<Triple<List<Tracker>, List<TrackerGroup>, List<MeasureTracker>>?>(initialValue = null) {
                value = withContext(Dispatchers.IO) {
                    Store(this@WidgetConfigActivity).use { Triple(it.trackers(), it.groups(), it.measureTrackers()) }
                }
            }
            if (options == null) {
                CircularProgressIndicator()
            } else {
            val (trackers, groups, measures) = options!!
            var kind by remember { mutableStateOf(prefs.getString("kind_$widgetId", "tracker") ?: "tracker") }
            var trackerId by remember { mutableLongStateOf(
                trackers.firstOrNull { it.uuid == prefs.getString("tracker_uuid_$widgetId", null) }?.id
                    ?: trackers.firstOrNull()?.id ?: -1L) }
            var groupId by remember { mutableLongStateOf(
                groups.firstOrNull { it.uuid == prefs.getString("group_uuid_$widgetId", null) }?.id
                    ?: groups.firstOrNull()?.id ?: -1L) }
            var layout by remember { mutableIntStateOf(prefs.getInt("layout_$widgetId", 0)) }
            var measureUuid by remember { mutableStateOf(prefs.getString("measure_uuid_$widgetId", measures.firstOrNull()?.uuid) ?: "") }
            var measureChart by remember { mutableStateOf(prefs.getString("measure_chart_$widgetId", "Default") ?: "Default") }
            var measureWindow by remember { mutableIntStateOf(prefs.getInt("measure_window_$widgetId",30)) }
            Column(Modifier.fillMaxSize().padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                EveryDayTaHeading()
                Text("Configure widget", style = MaterialTheme.typography.headlineSmall)
                Text("What should this widget display?")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = kind == "tracker", onClick = { kind = "tracker" })
                    TextButton(onClick = { kind = "tracker" }) { Text("One tracker · whole year") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = kind == "month", onClick = { kind = "month" })
                    TextButton(onClick = { kind = "month" }) { Text("One tracker · single month") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = kind == "group", onClick = { kind = "group" })
                    TextButton(onClick = { kind = "group" }) { Text("Group · month diary") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected=kind=="measure",onClick={kind="measure"})
                    TextButton(onClick={kind="measure"}){Text("Measurement chart / counter")}
                }
                if (kind == "measure") {
                    Text("Choose measurement",style=MaterialTheme.typography.titleSmall)
                    if(measures.isEmpty())Text("Create a measurement in the Measures tab first.")
                    LazyColumn(Modifier.weight(1f)) {
                        items(measures,key={it.uuid}){m->
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                RadioButton(selected=measureUuid==m.uuid,onClick={measureUuid=m.uuid})
                                TextButton(onClick={measureUuid=m.uuid}){Text(m.name)}
                            }
                        }
                    }
                    Text("Chart type")
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        (listOf("Default")+MeasureChartPreferences.formats).forEach{ option->
                            FilterChip(selected=measureChart==option,onClick={measureChart=option},label={Text(option)})
                        }
                    }
                    Text("Default follows the selected tracker’s saved chart format.",
                        style=MaterialTheme.typography.bodySmall)
                    Text("Period")
                    Row {
                        listOf(7,30,90,365).forEach{ option->
                            FilterChip(selected=measureWindow==option,onClick={measureWindow=option},label={Text("${option}d")})
                        }
                    }
                    Text("Use ‹ and › on the widget to browse previous and next periods.",style=MaterialTheme.typography.bodySmall)
                } else if (kind == "group") {
                    Text("Choose a group (one row per tracker)",
                        style = MaterialTheme.typography.titleSmall)
                    if (groups.isEmpty()) Text("Create a group in Trackers first.")
                    LazyColumn(Modifier.weight(1f)) {
                        items(groups, key = { it.uuid }) { group ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = groupId == group.id,
                                    onClick = { groupId = group.id })
                                TextButton(onClick = { groupId = group.id }) {
                                    Text("${group.name} · ${group.trackerIds.size} trackers")
                                }
                            }
                        }
                    }
                    Text("Use the ‹ and › arrows on the widget to browse months.",
                        style = MaterialTheme.typography.bodySmall)
                } else {
                    Text("Choose a tracker", style = MaterialTheme.typography.titleSmall)
                    LazyColumn(Modifier.weight(1f)) {
                        items(trackers, key = { it.uuid }) { tracker ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = trackerId == tracker.id,
                                    onClick = { trackerId = tracker.id })
                                TextButton(onClick = { trackerId = tracker.id }) { Text(tracker.name) }
                            }
                        }
                    }
                    if (kind == "month") {
                        Text("Use ‹ and › on the widget to browse months.",
                            style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("Use ‹ and › on the widget to browse years.",
                            style = MaterialTheme.typography.bodySmall)
                        Text("Year view")
                        listOf("Week-aligned", "Continuous block", "12-month calendar")
                            .forEachIndexed { index, name ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(selected = layout == index, onClick = { layout = index })
                                    TextButton(onClick = { layout = index }) { Text(name) }
                                }
                            }
                    }
                }
                Button(
                    enabled = when(kind){"group"->groupId>=0;"measure"->measures.any{it.uuid==measureUuid};else->trackerId>=0},
                    onClick = {
                        val tracker = trackers.firstOrNull { it.id == trackerId }
                        val group = groups.firstOrNull { it.id == groupId }
                        prefs.edit()
                            .putString("kind_$widgetId", kind)
                            .putString("tracker_uuid_$widgetId", tracker?.uuid)
                            .putLong("tracker_$widgetId", trackerId)
                            .putString("group_uuid_$widgetId", group?.uuid)
                            .putInt("layout_$widgetId", layout)
                            .putString("measure_uuid_$widgetId",measureUuid)
                            .putString("measure_chart_$widgetId",measureChart)
                            .putInt("measure_window_$widgetId",measureWindow)
                            .putString("measure_anchor_$widgetId",AppDay.now().toString())
                            .putInt("month_offset_$widgetId", 0)
                            .putInt("year_offset_$widgetId", 0)
                            .putInt("year_selection_$widgetId", AppDay.now().year)
                            .putInt("month_selection_$widgetId",
                                WidgetPeriodRules.monthIndex(java.time.YearMonth.from(AppDay.now())))
                            .apply()
                        Thread { GridWidget.refresh(applicationContext) }.start()
                        setResult(Activity.RESULT_OK,
                            Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
                        finish()
                    }, modifier = Modifier.fillMaxWidth().height(48.dp)
                ) { Text("Add widget") }
            }
            }
        } }
    }
}
