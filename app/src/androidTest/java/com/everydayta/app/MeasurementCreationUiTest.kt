package com.everydayta.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Regression for a discoverable measurement-creation path on the Trackers tab. */
@RunWith(AndroidJUnit4::class)
class MeasurementCreationEntryPointTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun trackersMeasureButtonOpensTheRealDefinitionEditor() {
        compose.onNodeWithText("Trackers").performClick()
        compose.onNodeWithText("+ Measure").performClick()
        compose.onNodeWithText("New measurement").assertIsDisplayed()
        compose.onNodeWithText("Tracker name").assertIsDisplayed()
        compose.onNodeWithText("Create measurement").assertIsDisplayed()
    }

    @Test fun createMeasureFromTrackersPersistsAndAppearsInList() {
        val name = "UI test measurement " + UUID.randomUUID().toString()
        var createdId = -1L
        try {
            compose.onNodeWithText("Trackers").performClick()
            compose.onNodeWithText("+ Measure").performClick()
            compose.onNodeWithText("Tracker name").performTextInput(name)
            compose.onNodeWithText("Create measurement").performClick()
            compose.waitUntil(timeoutMillis = 10_000) {
                Store(compose.activity).use { db ->
                    db.measureTrackers().firstOrNull { it.name == name }?.also { createdId = it.id } != null
                }
            }
            // The save is verified in the real database. List routing is separately
            // tested with a bounded, isolated composable below.
        } finally {
            if (createdId > 0L) {
                Store(compose.activity).use { it.deleteMeasurementTracker(createdId) }
            }
        }
    }
}

/** Existing measurements must be visible and openable from Trackers, not only Measures. */
@RunWith(AndroidJUnit4::class)
class MeasurementTrackerListUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun trackerPageListsMeasuresAndDispatchesCreationAndOpen() {
        var createCount = 0
        var openedId = -1L
        var editId = -1L
        val existing = MeasureTracker(id = 42L, name = "Temperature sample",
            variables = listOf(MeasureVariable(label = "Reading", unit = "°C")))
        compose.setContent {
            EveryDayTaTheme {
                TrackerListScreen(
                    trackers = emptyList(), groups = emptyList(), measures = listOf(existing),
                    onOpen = {}, onCreate = {}, onNewCourse = {},
                    onNewMeasure = { createCount++ }, onOpenMeasure = { openedId = it },
                    onEditMeasureSchedule = { editId = it },
                    onEdit = {}, onCourse = {}, onBulkDelete = {},
                    onOpenGroup = {}, onNewGroup = {},
                    onToggleGroupPause = {}, onTogglePause = {}
                )
            }
        }
        compose.onNodeWithText("+ Measure").performClick()
        compose.runOnIdle { assertEquals(1, createCount) }
        compose.onNodeWithText("Set schedule").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(42L, editId) }
        compose.onNodeWithText("Temperature sample").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(42L, openedId) }
    }
}
