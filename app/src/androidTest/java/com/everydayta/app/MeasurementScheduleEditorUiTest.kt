package com.everydayta.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** UI-to-DB acceptance test: the Trackers/Today edit command reaches the
 * schedule editor and saves the actual measurement schedule, not a placeholder. */
@RunWith(AndroidJUnit4::class)
class MeasurementScheduleEditorUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun directEditRequestSchedulesExistingMeasurement() {
        val store = Store(ApplicationProvider.getApplicationContext())
        val name = "Schedule editor test ${UUID.randomUUID()}"
        val id = store.saveMeasureTracker(MeasureTracker(name=name,
            variables=listOf(MeasureVariable(label="Reading",unit="°C"))))
        try {
            compose.setContent {
                EveryDayTaTheme {
                    MeasurementHome(store=store,revision=0,requestedMode=null,
                        onConsume={},onChanged={},requestedEditId=id,onConsumeEditId={})
                }
            }
            compose.waitUntil(10_000) {
                compose.onAllNodes(androidx.compose.ui.test.hasText("Edit measurement"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Scheduled measurements").assertIsDisplayed()
            compose.onNodeWithContentDescription("Enable measurement schedule").performClick()
            compose.onNodeWithText("Times each scheduled day · 1–4").assertIsDisplayed()
            compose.onNodeWithText("Save").performClick()
            compose.waitUntil(10_000) {
                store.measureTrackers().firstOrNull { it.id==id }?.scheduled==true
            }
            assertTrue(store.measureTrackers().first {it.id==id}.scheduled)
            assertEquals(1,store.measureTrackers().first {it.id==id}.dailyTimes.size)
        } finally {
            store.deleteMeasurementTracker(id)
            store.close()
        }
    }
}
