package com.everydayta.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MeasurementTodayUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun adHocMeasurementIsVisibleAndCanOpenScheduleEditor() {
        var opened = -1L
        var edit = -1L
        val measure = MeasureTracker(id = 912L, name = "Outside temperature",
            variables = listOf(MeasureVariable(label = "Temperature", unit = "°C")))
        val store = Store(ApplicationProvider.getApplicationContext())
        try {
            compose.setContent {
                EveryDayTaTheme {
                    TodayScreen(trackers = emptyList(), store = store, revision = 0,
                        notificationsAvailable = true, onEnableNotifications = {},
                        onScore = { _, _, _ -> }, onOpen = {}, onCreate = {},
                        measures = listOf(measure), onOpenMeasure = { opened = it },
                        onEditMeasureSchedule = { edit = it })
                }
            }
            compose.onNodeWithText("Outside temperature").assertIsDisplayed()
            compose.onNodeWithText("Schedule").performClick()
            compose.runOnIdle { assertEquals(912L, edit) }
        } finally { store.close() }
    }

    @Test fun scheduledMeasurementHasDirectCheckinAction() {
        var checkinId = -1L
        val measure = MeasureTracker(id = 913L, name = "Scheduled pressure",
            variables = listOf(MeasureVariable(label = "Reading")), scheduled = true)
        val store = Store(ApplicationProvider.getApplicationContext())
        try {
            compose.setContent {
                EveryDayTaTheme {
                    TodayScreen(trackers = emptyList(), store = store, revision = 0,
                        notificationsAvailable = true, onEnableNotifications = {},
                        onScore = { _, _, _ -> }, onOpen = {}, onCreate = {},
                        measures = listOf(measure), onOpenMeasure = {},
                        onRecordMeasure = { checkinId = it })
                }
            }
            compose.onNodeWithText("Scheduled pressure").assertIsDisplayed()
            compose.onNodeWithText("Record").performClick()
            compose.runOnIdle { assertEquals(913L, checkinId) }
        } finally { store.close() }
    }
}
