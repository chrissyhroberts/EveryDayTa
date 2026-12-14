package com.everydayta.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A dedicated creation destination, independent of main-screen navigation state.
 * Returns the newly persisted tracker ID only after a successful database write.
 * Cancelling or invalid input never creates a partial tracker.
 */
class CourseSetupActivity : FragmentActivity() {
    companion object {
        const val RESULT_TRACKER_ID = "created_course_tracker_id"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setAppLockedContent {
            EveryDayTaTheme {
                var busy by remember { mutableStateOf(false) }
                var error by remember { mutableStateOf<String?>(null) }
                val names by produceState(initialValue = emptyList<Pair<Long, String>>()) {
                    value = withContext(Dispatchers.IO) {
                        Store(this@CourseSetupActivity).use { db ->
                            db.trackers().map { it.id to it.name }
                        }
                    }
                }
                Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                    CourseEditor(
                        tracker = null,
                        existing = null,
                        existingNames = names,
                        onBack = { if (!busy) finish() },
                        saving = busy,
                        saveError = error,
                        onCreate = { name, plan ->
                            if (!busy) {
                                busy = true
                                error = null
                                lifecycleScope.launch {
                                    try {
                                        val id = withContext(Dispatchers.IO) {
                                            Store(this@CourseSetupActivity).use { db ->
                                                db.createFixedCourse(name, plan)
                                            }
                                        }
                                        // Creation succeeded. Scheduling is best-effort and must
                                        // never cause an already-created course to be duplicated.
                                        withContext(Dispatchers.IO) {
                                            runCatching { Scheduler.schedule(this@CourseSetupActivity) }
                                            runCatching { GridWidget.refresh(this@CourseSetupActivity) }
                                        }
                                        setResult(Activity.RESULT_OK, Intent().putExtra(RESULT_TRACKER_ID, id))
                                        finish()
                                    } catch (exception: Exception) {
                                        error = "Could not create course: ${exception.message ?: exception.javaClass.simpleName}"
                                        busy = false
                                    }
                                }
                            }
                        }
                    )
                    if (busy) {
                        CircularProgressIndicator(Modifier.align(Alignment.Center))
                    }
                }
            }
        }
    }
}
