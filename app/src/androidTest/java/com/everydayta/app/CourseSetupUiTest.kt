package com.everydayta.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Verifies the actual dedicated fixed-course form, not just course-model logic. */
@RunWith(AndroidJUnit4::class)
class CourseSetupUiTest {
    @get:Rule val compose = createAndroidComposeRule<CourseSetupActivity>()

    @Test fun newCourseOpensWithVisibleStagesAndNameRequirement() {
        compose.onNodeWithText("New fixed course").assertIsDisplayed()
        compose.onNodeWithText("Stage 1").assertIsDisplayed()
        compose.onNodeWithText("Create course").assertIsNotEnabled()
        compose.onNodeWithText("Course name").performTextInput("Test course creation flow")
        compose.onNodeWithText("Create course").assertIsEnabled()
    }
}

/** Tests the user-visible route rather than an internal state flag. */
@RunWith(AndroidJUnit4::class)
class CourseCreationEntryPointTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun trackerPageLaunchesDedicatedCourseEditor() {
        compose.onNodeWithText("Trackers").performClick()
        compose.onNodeWithText("+ Fixed course").performClick()
        compose.onNodeWithText("New fixed course").assertIsDisplayed()
    }

    @Test fun homeNewMenuLaunchesDedicatedCourseEditor() {
        compose.onNodeWithText("+ New").performClick()
        compose.onNodeWithText("Fixed course · multiple stages").performClick()
        compose.onNodeWithText("New fixed course").assertIsDisplayed()
    }
}
