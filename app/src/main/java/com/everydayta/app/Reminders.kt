package com.everydayta.app

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.widget.RemoteViews
import android.net.Uri
import android.view.View
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import java.time.LocalDate
import java.time.ZonedDateTime

object Palettes {
    val names = listOf("Green", "Blue", "Orange", "Purple", "Accessible")
    @Volatile var useAccessibleGlobally: Boolean = false
    val shades = listOf(
        // Keep the first two levels visibly distinct on light surfaces. The
        // lower steps are intentionally more widely separated because these
        // are the values most often compared side by side.
        listOf(0xffa8d0aa, 0xff6eb77d, 0xff4a9b65, 0xff2f7d53, 0xff176a47),
        listOf(0xffa4c9e6, 0xff6fa9d4, 0xff4f90c2, 0xff3673a8, 0xff20538a),
        listOf(0xffffd09a, 0xffffac5c, 0xfff28b36, 0xffd96b27, 0xffa94a16),
        listOf(0xffcfaee6, 0xffa87acd, 0xff8b5ab5, 0xff70449c, 0xff55317e),
        // Viridis, a perceptually ordered, colour-vision-deficiency-friendly scale.
        listOf(0xff440154, 0xff3b528b, 0xff21918c, 0xff5ec962, 0xfffde725)
    )
    fun color(t: Tracker, score: Int): Int = colorFor(t.palette, score, t.labels.size)
    fun colorFor(palette: Int, score: Int, total: Int): Int {
        if (score == 0) return 0xffe6e6e6.toInt()
        val ramp = shades[(if (useAccessibleGlobally) 4 else palette).coerceIn(0, shades.lastIndex)]
        val level = (score - 1).coerceIn(0, (total - 1).coerceAtLeast(0))
        val position = if (total <= 1) 0.0 else level.toDouble() / (total - 1) * (ramp.lastIndex)
        val lower = position.toInt().coerceIn(0, ramp.lastIndex)
        val upper = (lower + 1).coerceAtMost(ramp.lastIndex)
        val fraction = position - lower
        return blend(ramp[lower].toInt(), ramp[upper].toInt(), fraction)
    }

    private fun blend(first: Int, second: Int, fraction: Double): Int {
        fun channel(color: Int, shift: Int) = (color ushr shift) and 0xff
        fun mix(shift: Int): Int = (channel(first, shift) +
            (channel(second, shift) - channel(first, shift)) * fraction).toInt().coerceIn(0, 255)
        return (mix(24) shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }
}

/** Channel creation and permission status are separated from alarm registration. */
object ReminderNotifications {
    private const val CHANNEL_ID = "daily"
    private const val TEST_ID = 0x45DA
    private const val TEST_ENTRY_TAG = "demo-quick-entry"
    private const val TEST_ENTRY_ID = 0x45DC
    private const val TEST_GROUP_TAG = "demo-group-quick-entry"
    private const val TEST_GROUP_ID = 0x45DD
    private const val MISSED_TAG = "missed:week"
    private const val MISSED_ID = 0x45DE

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Daily check-ins", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    fun isAvailable(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return false
        ensureChannel(context)
        return manager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun postTest(context: Context, scheduled: Boolean): Boolean {
        if (!isAvailable(context)) return false
        val content = if (scheduled) "The scheduled alarm reached your phone." else "Notification delivery is working."
        val open = PendingIntent.getActivity(
            context, TEST_ID, Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        context.getSystemService(NotificationManager::class.java).notify(
            TEST_ID,
            Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(if (scheduled) "EveryDayTa scheduled test" else "EveryDayTa test")
                .setContentText(content)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        )
        return true
    }

    /** Demonstrate the *real* notification scoring controls without storing a tracker or entry.
     * The synthetic tracker ID can never match a SQLite tracker (IDs are positive).
     */
    fun postQuickEntryTest(context: Context, binary: Boolean = false): Boolean {
        if (!isAvailable(context)) return false
        val dummy = if (binary) DemoCheckIn.binaryTracker else DemoCheckIn.numericTracker
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("EveryDayTa · Test check-in")
            .setContentText(if (binary) "Tap to choose Done or Not done" else "Tap to choose a score from 0–10")
            .setStyle(Notification.BigTextStyle().bigText(
                "Tap to open the focused check-in, choose one answer, and return to your home screen. " +
                    "This is a demo: nothing is saved."))
            .setContentIntent(openQuick(context, -1L, null, dummy.id))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
        context.getSystemService(NotificationManager::class.java)
            .notify(TEST_ENTRY_TAG, TEST_ENTRY_ID, notification.build())
        return true
    }

    /** A synthetic 10:00 group reminder with three successive scales. Does not
     * schedule any real alarm or write to the Store database. */
    fun postGroupQuickEntryTest(context: Context): Boolean {
        if (!isAvailable(context)) return false
        DemoCheckIn.startGroup(context)
        updateGroupQuickEntryTest(context)
        return true
    }

    /** Repost after answering the current test member. A single notification
     * evolves through the group: binary → Likert → 0–10. */
    fun updateGroupQuickEntryTest(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val state = DemoCheckIn.activeGroupStep(context)
        if (state == null) {
            manager.cancel(TEST_GROUP_TAG, TEST_GROUP_ID)
            return
        }
        val dummy = state.tracker
        val groupIntro = "${state.step + 1} of 3 · ${dummy.name}"
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Test 10:00 group check-in")
            .setContentText(groupIntro)
            .setStyle(Notification.BigTextStyle().bigText(
                "$groupIntro\nDemo only — no observations will be saved."))
            .setContentIntent(openGroupDemo(context, state))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
        manager.notify(TEST_GROUP_TAG, TEST_GROUP_ID, notification.build())
    }

    private fun openGroupDemo(context: Context, state: DemoCheckIn.GroupStep): PendingIntent {
        val launch = Intent(context, QuickEntryActivity::class.java)
            .setAction("com.everydayta.app.OPEN_QUICK_GROUP_DEMO")
            .setData(Uri.parse("everydayta://demo-group-open/${state.session}/${state.step}"))
            .putExtra(QuickCheckIn.EXTRA_GROUP, -1L)
            .putExtra(QuickCheckIn.EXTRA_TRACKER, state.tracker.id)
            .putExtra(QuickCheckIn.EXTRA_DAY, AppDay.now().toString())
            .putExtra(QuickCheckIn.EXTRA_DEMO, true)
            .putExtra(DemoCheckIn.EXTRA_GROUP_DEMO, true)
            .putExtra(DemoCheckIn.EXTRA_GROUP_SESSION, state.session)
            .putExtra(DemoCheckIn.EXTRA_GROUP_STEP, state.step)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        return PendingIntent.getActivity(context, 0, launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun dismissQuickEntryTest(context: Context) {
        context.getSystemService(NotificationManager::class.java)
            .cancel(TEST_ENTRY_TAG, TEST_ENTRY_ID)
    }

    /** Notification tap opens a dedicated one-at-a-time check-in, not MainActivity. */
    private fun openQuick(context: Context, groupId: Long, slotId: String?, trackerId: Long,
                          dailySlot: Int? = null): PendingIntent {
        val key = "${groupId}/${Uri.encode(slotId ?: "individual")}/$trackerId/${dailySlot ?: -1}"
        val launch = Intent(context, QuickEntryActivity::class.java)
            .setAction("com.everydayta.app.OPEN_QUICK")
            .setData(Uri.parse("everydayta://quick-open/$key/${AppDay.now()}"))
            .putExtra(QuickCheckIn.EXTRA_GROUP, groupId)
            .putExtra(QuickCheckIn.EXTRA_SLOT, slotId)
            .putExtra(QuickCheckIn.EXTRA_TRACKER, trackerId)
            .putExtra(QuickCheckIn.EXTRA_DAILY_SLOT, dailySlot ?: -1)
            .putExtra(QuickCheckIn.EXTRA_DAY, AppDay.now().toString())
            .putExtra(QuickCheckIn.EXTRA_DEMO, DemoCheckIn.trackerFor(trackerId) != null)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        return PendingIntent.getActivity(context, 0, launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    // All scoring takes place on QuickEntryActivity's focused screens.
    // No notification reply fields or direct action buttons are created.

    fun postGroup(context: Context, group: TrackerGroup, slot: GroupReminderSlot,
                  missing: Int, dueCount: Int): Boolean {
        if (!isAvailable(context) || missing == 0) return false
        // Resolve the current pending member: the notification itself becomes the mini check-in.
        val (ordinary,measurement)=Store(context).use {db ->
            QuickCheckIn.current(db,group.id,slot.id,-1L,AppDay.now().toString())?.items.orEmpty() to
                db.groupMeasurePending(group.id,slot.id)
        }
        val first=ordinary.firstOrNull()?.tracker?.name ?: measurement.firstOrNull()?.first?.name ?: return false
        val remaining = "$missing of $dueCount due · $first"
        val text = slot.message.ifBlank { remaining }
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (slot.id == "legacy") group.name else "${group.name} · ${slot.name}")
            .setContentText("$first · $missing left · tap to record")
            .setStyle(Notification.BigTextStyle().bigText(
                if (slot.message.isBlank()) "$first · $remaining"
                else "$first\n$text\n$remaining"))
            .setContentIntent(if(ordinary.isNotEmpty())openQuick(context,group.id,slot.id,-1L)
                else openGroupMeasurement(context,group.id,slot.id))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
        context.getSystemService(NotificationManager::class.java)
            .notify("group:${group.uuid}:${slot.id}", 0, notification.build())
        return true
    }

    private fun openGroupMeasurement(context:Context,groupId:Long,slotId:String):PendingIntent {
        val launch=Intent(context,MeasureQuickEntryActivity::class.java)
            .setAction("com.everydayta.app.OPEN_GROUP_MEASUREMENT")
            .setData(Uri.parse("everydayta://measure-group/$groupId/${Uri.encode(slotId)}/${AppDay.now()}"))
            .putExtra(MeasureQuickEntryActivity.GROUP_ID,groupId)
            .putExtra(MeasureQuickEntryActivity.SLOT_ID,slotId)
            .putExtra(MeasureQuickEntryActivity.DAY,AppDay.now().toString())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        return PendingIntent.getActivity(context,0,launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun postMeasure(context:Context,measure:MeasureTracker,occurrence:MeasureOccurrence):Boolean {
        if(!isAvailable(context) || !measure.scheduled || !measure.reminder || measure.paused)return false
        val launch=Intent(context,MeasureQuickEntryActivity::class.java)
            .setAction("com.everydayta.app.OPEN_MEASUREMENT")
            .setData(Uri.parse("everydayta://measurement/${measure.id}/${occurrence.date}/${occurrence.time}"))
            .putExtra(MeasureQuickEntryActivity.MEASURE_ID,measure.id)
            .putExtra(MeasureQuickEntryActivity.MEASURE_TIME,occurrence.time.toString())
            .putExtra(MeasureQuickEntryActivity.DAY,occurrence.date.toString())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        val open=PendingIntent.getActivity(context,0,launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val note=measure.reminderMessage.ifBlank{"Tap to record your scheduled measurement"}
        context.getSystemService(NotificationManager::class.java).notify(
            "measure:${measure.id}:${occurrence.date}:${occurrence.time}",0,
            Notification.Builder(context,CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("${measure.name} · ${occurrence.time}")
                .setContentText(note).setContentIntent(open)
                .setAutoCancel(true).setOnlyAlertOnce(true).build())
        return true
    }

    /** Keep mixed tracker/measurement group reminders alive after each check-in. */
    fun refreshMeasurementGroup(context:Context,db:Store,groupId:Long,slotId:String?) {
        val group=db.groups().firstOrNull{it.id==groupId}?:return
        val slot=group.effectiveReminderSlots().firstOrNull{it.id==slotId}?:return
        val today=AppDay.now()
        val groups=db.groups();val trackers=db.trackers();val scores=db.scoresOn(today)
        val plans=trackers.filter{it.hasCourse && it.id in slot.trackerIds}
            .mapNotNull{ t-> db.fixedCourse(t.id)?.let{t.id to it}}.toMap()
        val records=plans.keys.associateWith{db.courseRecords(it)}
        val multi=trackers.filter{it.hasMultipleDailyTimes() && it.id in slot.trackerIds}
        val multiRecords=multi.associate{it.id to db.dailySlotScores(it.id)}
        val ordinary=groupNotificationTrackerIds(group,slot,groups,trackers,today,scores).size+
            groupCourseEntries(group,slot,groups,trackers,plans,records,today).size+
            groupDailySlotEntries(group,slot,groups,trackers,multiRecords,today).size
        val original=groupNotificationTrackerIds(group,slot,groups,trackers,today,emptyMap()).size+
            groupCourseEntries(group,slot,groups,trackers,plans,emptyMap(),today).size+
            groupDailySlotEntries(group,slot,groups,trackers,emptyMap(),today).size
        val measurements=db.measureTrackers()
        val current=slot.measureIds.associateWith{db.measureCompleted(it,today)}
        val measureDue=groupMeasureEntries(group,slot,groups,measurements,current,today).size
        val measureAll=groupMeasureEntries(group,slot,groups,measurements,emptyMap(),today).size
        val manager=context.getSystemService(NotificationManager::class.java)
        if(ordinary+measureDue==0)manager.cancel("group:${group.uuid}:${slot.id}",0)
        else postGroup(context,group,slot,ordinary+measureDue,original+measureAll)
    }

    /** A course occurrence never writes daily score data. The notification opens
     * a dedicated one-dose screen; its public lock-screen variant reveals no dose.
     */
    fun postCourse(context: Context, tracker: Tracker, occurrence: ScheduledOccurrence): Boolean {
        if (!isAvailable(context) || tracker.paused || !tracker.hasCourse) return false
        val launch = Intent(context, CourseQuickEntryActivity::class.java)
            .setAction("com.everydayta.app.OPEN_COURSE_DOSE")
            .setData(Uri.parse("everydayta://course-open/${tracker.id}/${occurrence.date}/${occurrence.slot}"))
            .putExtra("course_tracker_id", tracker.id)
            .putExtra("course_day", occurrence.date.toString())
            .putExtra("course_slot", occurrence.slot)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        val pending = PendingIntent.getActivity(context, 0, launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val manager = context.getSystemService(NotificationManager::class.java)
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("${tracker.name} · ${occurrence.doseLabel}")
            .setContentText("${occurrence.time} · Tap to record")
            .setContentIntent(pending)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("EveryDayTa reminder")
                .setContentText("Tap to record a scheduled entry").build())
            .setAutoCancel(true)
            .build()
        manager.notify("course:${tracker.id}:${occurrence.date}:${occurrence.slot}", 0, notification)
        return true
    }

    fun postDailySlot(context: Context, tracker: Tracker, day: LocalDate, slot: Int): Boolean {
        if (!isAvailable(context) || tracker.paused || !tracker.hasMultipleDailyTimes() ||
            slot !in tracker.recordingTimes().indices) return false
        val state=Store(context).use { QuickCheckIn.current(it,-1L,null,tracker.id,day.toString(),slot) }
            ?: return false
        if(state.items.isEmpty()) return false
        val time=tracker.recordingTimes()[slot]
        val notice=Notification.Builder(context,CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Record ${tracker.name} · $time")
            .setContentText("Entry ${slot+1} of ${tracker.recordingTimes().size} · tap to score")
            .setContentIntent(openQuick(context,-1L,null,tracker.id,slot))
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setAutoCancel(true).setOnlyAlertOnce(true).build()
        context.getSystemService(NotificationManager::class.java)
            .notify("daily-slot:${tracker.id}:$day:$slot",0,notice)
        return true
    }

    fun postTracker(context: Context, tracker: Tracker): Boolean {
        if (!isAvailable(context) || tracker.paused) return false
        val state = Store(context).use {
            QuickCheckIn.current(it, -1L, null, tracker.id, AppDay.now().toString())
        } ?: return false
        if (state.items.isEmpty()) return false
        val message = tracker.reminderMessage.ifBlank { "Your scheduled check-in" }
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Record ${tracker.name}")
            .setContentText("Tap to record ${tracker.name}")
            .setStyle(Notification.BigTextStyle().bigText(
                if (tracker.reminderMessage.isBlank()) "Tap to record ${tracker.name}"
                else "$message\nTap to record ${tracker.name}"))
            .setContentIntent(openQuick(context, -1L, null, tracker.id))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
        context.getSystemService(NotificationManager::class.java)
            .notify(tracker.id.toInt(), notification.build())
        return true
    }

    fun postMissedSummary(context: Context, missed: List<MissedOccurrence>): Boolean {
        if (missed.isEmpty() || !isAvailable(context)) return false
        val names = Store(context).use { db ->
            val trackers = db.trackers().associateBy { it.uuid }
            missed.mapNotNull { trackers[it.trackerUuid]?.name }.distinct()
        }
        val count = missed.size
        val summary = if (names.isEmpty()) "$count missed check-ins from the last week"
        else "$count missed check-ins · ${names.take(3).joinToString(", ")}" +
            if (names.size > 3) " and more" else ""
        val open = PendingIntent.getActivity(
            context, MISSED_ID,
            Intent(context, MainActivity::class.java)
                .putExtra("open_tab", 1)
                .setData(Uri.parse("everydayta://missed/${AppDay.now()}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        context.getSystemService(NotificationManager::class.java).notify(
            MISSED_TAG, MISSED_ID,
            Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Missed entries to catch up")
                .setContentText(summary)
                .setStyle(Notification.BigTextStyle().bigText(
                    "$summary\nOpen Review to review and record the correct day."))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(Notification.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle("EveryDayTa missed entries")
                    .setContentText("Open EveryDayTa to review missed entries")
                    .build())
                .build()
        )
        return true
    }

    fun clearScheduledReminders(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val trackerIds = Store(context).use { db -> db.trackers().map { it.id.toInt() }.toSet() }
        manager.activeNotifications.forEach { status ->
            val tag = status.tag.orEmpty()
            val isIndividual = status.tag == null && status.id in trackerIds
            val isScheduled = isIndividual || tag.startsWith("group:") || tag.startsWith("daily-slot:") ||
                tag.startsWith("course:") || tag.startsWith("measure:")
            if (isScheduled) manager.cancel(status.tag, status.id)
        }
    }

}

object Scheduler {
    private const val PREFS = "scheduled_reminders"
    const val ACTION_TEST = "com.everydayta.app.ACTION_TEST_REMINDER"
    const val ACTION_GROUP = "com.everydayta.app.ACTION_GROUP_REMINDER"
    const val ACTION_SLOT = "com.everydayta.app.ACTION_GROUP_SLOT_REMINDER"
    const val ACTION_COURSE = "com.everydayta.app.ACTION_COURSE_REMINDER"
    const val ACTION_MEASURE = "com.everydayta.app.ACTION_MEASUREMENT_REMINDER"
    const val ACTION_DAILY_SLOT = "com.everydayta.app.ACTION_DAILY_SLOT_REMINDER"
    const val ACTION_APP_DAY_ROLLOVER = "com.everydayta.app.ACTION_APP_DAY_ROLLOVER"
    private const val TEST_REQUEST_CODE = 0x45DB
    private const val ROLLOVER_REQUEST_CODE = 0x45DF
    private const val LAST_ROLLOVER_DAY = "last_app_day_rollover"

    /** Prefer punctual reminders when Android grants exact-alarm access; retain a
     * working inexact fallback on devices that restrict that permission. */
    private fun setReminderAlarm(alarm: AlarmManager, triggerAtMillis: Long, pending: PendingIntent) {
        if (Build.VERSION.SDK_INT >= 31 && alarm.canScheduleExactAlarms()) {
            alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pending)
        } else {
            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pending)
        }
    }

    private fun scheduleAppDayRollover(context: Context, now: ZonedDateTime) {
        val intent = Intent(context, ReminderReceiver::class.java).setAction(ACTION_APP_DAY_ROLLOVER)
        val pending = PendingIntent.getBroadcast(
            context, ROLLOVER_REQUEST_CODE, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        setReminderAlarm(context.getSystemService(AlarmManager::class.java),
            AppDay.nextRollover(now).toInstant().toEpochMilli(), pending)
    }

    private fun processAppDayBoundary(context: Context, now: ZonedDateTime) {
        val currentDay = AppDay.forTime(now)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val last = prefs.getString(LAST_ROLLOVER_DAY, null)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
        val start = last?.plusDays(1) ?: currentDay.minusDays(1)
        var day = start
        var crossedBoundary = false
        while (day.isBefore(currentDay)) {
            Store(context).use { db -> MissedEntryManager.markForDay(db, day) }
            day = day.plusDays(1)
            crossedBoundary = true
        }
        prefs.edit().putString(LAST_ROLLOVER_DAY, currentDay.minusDays(1).toString()).apply()
        if (crossedBoundary) {
            ReminderNotifications.clearScheduledReminders(context)
        }
        val missed = Store(context).use { db ->
            val enabled = db.trackers().filter { MissedEntryManager.eligible(it) }
                .map { it.uuid }.toSet()
            MissedOccurrenceRepository(db).unresolvedBetween(currentDay.minusDays(7), currentDay.minusDays(1))
                .filter { it.trackerUuid in enabled }
        }
        if (missed.isNotEmpty()) {
            runCatching { SyncCoordinator(context).enqueueMissedEntries(currentDay.minusDays(7), currentDay.minusDays(1)) }
            ReminderNotifications.postMissedSummary(context, missed)
        } else {
            context.getSystemService(NotificationManager::class.java).cancel("missed:week", 0x45DE)
        }
    }

    /** Legacy group alarms had no slot identity; remove them during the migration. */
    fun cancelGroup(context: Context, groupId: Long) {
        val alarm = context.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(
            context, groupId.toInt(),
            Intent(context, ReminderReceiver::class.java).setAction(ACTION_GROUP),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pi != null) { alarm.cancel(pi); pi.cancel() }
    }

    private fun slotIntent(context: Context, groupId: Long, slotId: String): Intent =
        Intent(context, ReminderReceiver::class.java).setAction(ACTION_SLOT)
            .setData(Uri.parse("everydayta://group-reminder/$groupId/${Uri.encode(slotId)}"))
            .putExtra("group", groupId).putExtra("slot", slotId)

    fun cancelSlot(context: Context, groupId: Long, slotId: String) {
        val alarm = context.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(context, 0, slotIntent(context, groupId, slotId),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
        if (pi != null) { alarm.cancel(pi); pi.cancel() }
    }

    fun cancel(context: Context, id: Long) {
        val alarm = context.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(
            context, id.toInt(),
            Intent(context, ReminderReceiver::class.java).putExtra("id", id),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pi != null) {
            alarm.cancel(pi)
            pi.cancel()
        }
    }

    private fun measureAlarmIntent(context:Context,id:Long,time:java.time.LocalTime):Intent =
        Intent(context,ReminderReceiver::class.java)
            .setAction(ACTION_MEASURE)
            .setData(Uri.parse("everydayta://measure-alarm/$id/${time}"))
            .putExtra("measure_id",id).putExtra("measure_time",time.toString())

    fun cancelMeasure(context:Context,id:Long,time:java.time.LocalTime) {
        val pending=PendingIntent.getBroadcast(context,0,measureAlarmIntent(context,id,time),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
        if(pending!=null){context.getSystemService(AlarmManager::class.java).cancel(pending);pending.cancel()}
    }

    fun scheduleMeasure(context:Context,measure:MeasureTracker,time:java.time.LocalTime,
                        now:ZonedDateTime=ZonedDateTime.now(),suppressed:Boolean?=null) {
        val covered=suppressed ?: Store(context).use{ measure.id in coveredIndividualMeasureIds(it.groups()) }
        val pending=PendingIntent.getBroadcast(context,0,measureAlarmIntent(context,measure.id,time),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val alarm=context.getSystemService(AlarmManager::class.java)
        alarm.cancel(pending)
        if(!measure.scheduled || !measure.reminder || measure.paused || covered || time !in measure.dailyTimes)return
        val appDay = AppDay.forTime(now)
        val completed=Store(context).use {db->db.measureCompleted(measure.id,appDay)}
        val target=nextDueReminder(now,time.hour,time.minute){day->
            measure.schedule.dueOn(day) && (day!=appDay || time !in completed)
        }
        if(target!=null)setReminderAlarm(alarm,target.toInstant().toEpochMilli(),pending)
    }

    /** Reconcile all reminder alarms on data edits, launch, reboot and time-zone change. */
    fun schedule(context: Context) {
        val now = ZonedDateTime.now()
        processAppDayBoundary(context, now)
        val (active, groups) = Store(context).use { it.trackers() to it.groups() }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val groupIds = groups.map { it.id }.toSet()
        prefs.getStringSet("group_ids", emptySet()).orEmpty()
            .mapNotNull { it.toLongOrNull() }
            .filter { it !in groupIds }
            .forEach { cancelGroup(context, it) }
        prefs.edit().putStringSet("group_ids", groupIds.map { it.toString() }.toSet()).apply()
        // Cancel removed/edited reminder slots, even if the group itself still exists.
        val currentSlots = groups.flatMap { group ->
            group.effectiveReminderSlots().map { "${group.id}|${it.id}" }
        }.toSet()
        prefs.getStringSet("group_slots", emptySet()).orEmpty().filter { it !in currentSlots }
            .forEach { key ->
                val parts = key.split('|', limit = 2)
                if (parts.size == 2) parts[0].toLongOrNull()?.let { cancelSlot(context, it, parts[1]) }
            }
        prefs.edit().putStringSet("group_slots", currentSlots).apply()
        val slotTags = groups.flatMap { group ->
            group.effectiveReminderSlots().map { "group:${group.uuid}:${it.id}" }
        }.toSet()
        val notifications = context.getSystemService(NotificationManager::class.java)
        prefs.getStringSet("group_slot_tags", emptySet()).orEmpty()
            .filter { it !in slotTags }.forEach { notifications.cancel(it, 0) }
        prefs.edit().putStringSet("group_slot_tags", slotTags).apply()
        // Existing 0.8.x / 0.9.x single-group PendingIntents must not survive an upgrade.
        groups.forEach { group ->
            cancelGroup(context, group.id)
            context.getSystemService(NotificationManager::class.java)
                .cancel("group:${group.uuid}", 0) // old pre-slot notification tag
        }
        val ids = active.map { it.id }.toSet()
        prefs.getStringSet("ids", emptySet()).orEmpty()
            .mapNotNull { it.toLongOrNull() }
            .filter { it !in ids }
            .forEach { cancel(context, it) }
        prefs.edit().putStringSet("ids", ids.map { it.toString() }.toSet()).apply()

        val covered = coveredIndividualTrackerIds(groups)
        active.forEach { tracker -> scheduleTracker(context, tracker, now, tracker.id in covered) }
        // Multi-time trackers use one alarm per daily slot, not the legacy one-per-day alarm.
        val dailyKeys = active.filter { it.hasMultipleDailyTimes() }.flatMap { t ->
            (0..3).map { "${t.id}:$it" }
        }.toSet()
        prefs.getStringSet("daily_slot_keys",emptySet()).orEmpty()
            .filter { it !in dailyKeys }.forEach { key ->
                val pair=key.split(':')
                if(pair.size==2) {
                    val id=pair[0].toLongOrNull();val slot=pair[1].toIntOrNull()
                    if(id!=null && slot!=null) cancelDailySlot(context,id,slot)
                }
            }
        prefs.edit().putStringSet("daily_slot_keys",dailyKeys).apply()
        active.filter { it.hasMultipleDailyTimes() }.forEach { t ->
            (0..3).forEach { slot -> scheduleDailySlot(context,t,slot,now,t.id in covered) }
        }
        // Course reminders are per occurrence, not a second daily tracker reminder.
        // Stable group ownership suppresses them until reminder-slot integration exists.
        val courseKeys = active.filter { it.hasCourse }.flatMap { t ->
            (0..3).map { "${t.id}:$it" }
        }.toSet()
        prefs.getStringSet("course_keys", emptySet()).orEmpty()
            .filter { it !in courseKeys }.forEach { key ->
                val parts = key.split(':')
                if (parts.size == 2) {
                    val id = parts[0].toLongOrNull()
                    val slot = parts[1].toIntOrNull()
                    if (id != null && slot != null) cancelCourseSlot(context,id,slot)
                }
            }
        prefs.edit().putStringSet("course_keys",courseKeys).apply()
        active.filter { it.hasCourse }.forEach { t ->
            (0..3).forEach { slot -> scheduleCourseSlot(context,t,slot,now,t.id in covered) }
        }
        val measurements=Store(context).use{it.measureTrackers()}
        val currentMeasureKeys=measurements.flatMap{m->m.dailyTimes.map{"${m.id}|$it"}}.toSet()
        prefs.getStringSet("measure_alarm_keys",emptySet()).orEmpty()
            .filter{it !in currentMeasureKeys}.forEach{key->
                val parts=key.split('|');if(parts.size==2) {
                    val id=parts[0].toLongOrNull()
                    val time=runCatching{java.time.LocalTime.parse(parts[1])}.getOrNull()
                    if(id!=null && time!=null)cancelMeasure(context,id,time)
                }
            }
        prefs.edit().putStringSet("measure_alarm_keys",currentMeasureKeys).apply()
        val measureCovered=coveredIndividualMeasureIds(groups)
        measurements.forEach{m->m.dailyTimes.forEach {time->scheduleMeasure(context,m,time,now,m.id in measureCovered)}}
        groups.forEach { group -> scheduleGroup(context, group, now) }
        scheduleAppDayRollover(context, now)
    }

    /** Schedule only the delivered reminder; rescheduling all would cancel other trackers'
     * outstanding alarms, especially when several reminders share the same time. */
    fun scheduleTracker(context: Context, tracker: Tracker, now: ZonedDateTime = ZonedDateTime.now(), suppressed: Boolean? = null) {
        val alarm = context.getSystemService(AlarmManager::class.java)
        val intent = Intent(context, ReminderReceiver::class.java).putExtra("id", tracker.id)
        val pi = PendingIntent.getBroadcast(
            context, tracker.id.toInt(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarm.cancel(pi)
        val covered = suppressed ?: Store(context).use { tracker.id in coveredIndividualTrackerIds(it.groups()) }
        // When a tracker joins a group, dismiss any previously posted individual alert.
        // This also applies to paused and reminder-disabled groups: grouping owns the alert.
        if (tracker.paused || covered || tracker.selectionMode == SelectionMode.MULTIPLE || tracker.hasMultipleDailyTimes()) {
            context.getSystemService(NotificationManager::class.java).cancel(tracker.id.toInt())
        }
        if (individualReminderAllowed(tracker, covered)) {
            val at = nextDueReminder(now, tracker.hour, tracker.minute, tracker.schedule::dueOn)
            // Inexact alarm; Android may delay it under Doze or battery optimisations.
            if (at != null) setReminderAlarm(alarm, at.toInstant().toEpochMilli(), pi)
        }
    }

    fun scheduleGroup(context: Context, group: TrackerGroup,
                      now: ZonedDateTime = ZonedDateTime.now()) {
        group.effectiveReminderSlots().forEach { slot -> scheduleGroupSlot(context, group, slot, now) }
    }

    fun scheduleGroupSlot(context: Context, group: TrackerGroup, slot: GroupReminderSlot,
                          now: ZonedDateTime = ZonedDateTime.now()) {
        val alarm = context.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(context, 0,
            slotIntent(context, group.id, slot.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        alarm.cancel(pi)
        if (group.paused || !slot.enabled) {
            context.getSystemService(NotificationManager::class.java)
                .cancel("group:${group.uuid}:${slot.id}", 0)
        }
        if (!group.paused && slot.enabled && (slot.trackerIds.isNotEmpty() || slot.measureIds.isNotEmpty())) {
            val (trackers, groups, plans) = Store(context).use { db ->
                val trackers = db.trackers()
                Triple(trackers, db.groups(), trackers.filter { it.hasCourse && it.id in slot.trackerIds }
                    .mapNotNull { t -> db.fixedCourse(t.id)?.let { t.id to it } }.toMap())
            }
            val measures=Store(context).use{it.measureTrackers()}
            val at = nextDueReminder(now, slot.hour, slot.minute) { day ->
                groupNotificationTrackerIds(group, slot, groups, trackers, day, emptyMap()).isNotEmpty() ||
                    groupCourseEntries(group, slot, groups, trackers, plans, emptyMap(), day).isNotEmpty() ||
                    groupDailySlotEntries(group,slot,groups,trackers,emptyMap(),day).isNotEmpty() ||
                    groupMeasureEntries(group,slot,groups,
                        measures,emptyMap(),day).isNotEmpty()
            }
            if (at != null) setReminderAlarm(alarm, at.toInstant().toEpochMilli(), pi)
        }
    }

    private fun dailySlotIntent(context:Context, trackerId:Long, slot:Int):Intent =
        Intent(context,ReminderReceiver::class.java)
            .setAction(ACTION_DAILY_SLOT)
            .setData(Uri.parse("everydayta://daily-alarm/$trackerId/$slot"))
            .putExtra("daily_tracker_id",trackerId)
            .putExtra("daily_slot",slot)

    fun cancelDailySlot(context:Context, trackerId:Long, slot:Int) {
        val pi=PendingIntent.getBroadcast(context,0,dailySlotIntent(context,trackerId,slot),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
        if(pi!=null) {
            context.getSystemService(AlarmManager::class.java).cancel(pi)
            pi.cancel()
        }
    }

    fun scheduleDailySlot(context:Context, tracker:Tracker, slot:Int,
        now:ZonedDateTime=ZonedDateTime.now(), suppressed:Boolean?=null) {
        require(slot in 0..3)
        val alarm=context.getSystemService(AlarmManager::class.java)
        val intent=dailySlotIntent(context,tracker.id,slot)
        val pi=PendingIntent.getBroadcast(context,0,intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        alarm.cancel(pi)
        val covered=suppressed ?: Store(context).use {tracker.id in coveredIndividualTrackerIds(it.groups())}
        val target=if(tracker.paused || covered || !tracker.reminder ||
            !tracker.hasMultipleDailyTimes() || slot !in tracker.recordingTimes().indices) null
        else Store(context).use { db ->
            val records=db.dailySlotScores(tracker.id)
            nextDueReminder(now,tracker.recordingTimes()[slot].hour,tracker.recordingTimes()[slot].minute) { day ->
                tracker.schedule.dueOn(day) && records[OccurrenceKey(day,slot)]==null
            }
        }
        if(target!=null) {
            val scheduled=intent.putExtra("daily_day",AppDay.forTime(target).toString())
            val pending=PendingIntent.getBroadcast(context,0,scheduled,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            setReminderAlarm(alarm,target.toInstant().toEpochMilli(),pending)
        } else {
            context.getSystemService(NotificationManager::class.java).activeNotifications
                .filter {it.tag?.startsWith("daily-slot:${tracker.id}:")==true}
                .forEach {context.getSystemService(NotificationManager::class.java).cancel(it.tag,it.id)}
        }
    }

    private fun courseIntent(context:Context, trackerId:Long, slot:Int): Intent =
        Intent(context,ReminderReceiver::class.java)
            .setAction(ACTION_COURSE)
            .setData(Uri.parse("everydayta://course-alarm/$trackerId/$slot"))
            .putExtra("course_tracker_id",trackerId)
            .putExtra("course_slot",slot)

    fun cancelCourseSlot(context:Context,trackerId:Long,slot:Int) {
        val pi=PendingIntent.getBroadcast(context,0,courseIntent(context,trackerId,slot),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
        if(pi!=null) {
            context.getSystemService(AlarmManager::class.java).cancel(pi)
            pi.cancel()
        }
    }

    fun scheduleCourseSlot(context:Context,tracker:Tracker,slot:Int,
        now:ZonedDateTime=ZonedDateTime.now(),suppressed:Boolean?=null) {
        require(slot in 0..3)
        val alarm=context.getSystemService(AlarmManager::class.java)
        val intent=courseIntent(context,tracker.id,slot)
        val pi=PendingIntent.getBroadcast(context,0,intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        alarm.cancel(pi)
        val covered=suppressed ?: Store(context).use { tracker.id in coveredIndividualTrackerIds(it.groups()) }
        val target=if(tracker.paused || covered) null else Store(context).use { db ->
            val plan=db.fixedCourse(tracker.id)
            if(plan?.remindersEnabled != true) null else {
                val records=db.courseRecords(tracker.id)
                var day=if(AppDay.forTime(now).isBefore(plan.start)) plan.start else AppDay.forTime(now)
                var found:ZonedDateTime?=null
                while(!day.isAfter(plan.end) && found==null) {
                    val occurrence=plan.eventsOn(day).getOrNull(slot)
                    if(occurrence!=null && records[OccurrenceKey(day,slot)]==null) {
                        val at=AppDay.scheduledAt(day, occurrence.time, now.zone)
                        if(at.isAfter(now)) found=at
                    }
                    day=day.plusDays(1)
                }
                found
            }
        }
        if(target!=null) {
            val scheduled=intent.putExtra("course_day",AppDay.forTime(target).toString())
            val pending=PendingIntent.getBroadcast(context,0,scheduled,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            setReminderAlarm(alarm,target.toInstant().toEpochMilli(),pending)
        } else {
            context.getSystemService(NotificationManager::class.java).activeNotifications
                .filter { it.tag?.startsWith("course:${tracker.id}:")==true }
                .forEach { context.getSystemService(NotificationManager::class.java).cancel(it.tag,it.id) }
        }
    }

    /** Exercise AlarmManager + BroadcastReceiver + notification channel without editing data. */
    fun scheduleTest(context: Context): Boolean = runCatching {
        val alarm = context.getSystemService(AlarmManager::class.java)
        val intent = Intent(context, ReminderReceiver::class.java).setAction(ACTION_TEST)
        val pi = PendingIntent.getBroadcast(
            context, TEST_REQUEST_CODE, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        setReminderAlarm(alarm, System.currentTimeMillis() + 60_000L, pi)
        true
    }.getOrDefault(false)
}

private data class GroupDelivery(val group: TrackerGroup?, val slot: GroupReminderSlot?,
                                 val missing: Int, val total: Int)

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        Thread {
            try {
                when (intent.action) {
                    QuickCheckIn.ACTION_INLINE -> {
                        // Retired in v0.10.6. Old notification action PendingIntents must
                        // never record scores after the one-screen UX replaces inline actions.
                        // The user can dismiss any pre-upgrade notification and use the next one.
                    }
                    Scheduler.ACTION_TEST -> ReminderNotifications.postTest(context, scheduled = true)
                    Scheduler.ACTION_APP_DAY_ROLLOVER -> Scheduler.schedule(context)
                    Scheduler.ACTION_DAILY_SLOT -> {
                        val id=intent.getLongExtra("daily_tracker_id",-1L)
                        val slot=intent.getIntExtra("daily_slot",-1)
                        // The alarm has a stable slot identity; the due date is resolved when it fires.
                        val day=AppDay.now()
                        if(id>0 && slot in 0..3) {
                            val eligible=Store(context).use { db ->
                                val t=db.trackers().firstOrNull {it.id==id}
                                if(t==null || !t.hasMultipleDailyTimes() || !t.reminder || t.paused ||
                                    id in coveredIndividualTrackerIds(db.groups()) ||
                                    slot !in t.recordingTimes().indices ||
                                    !t.schedule.dueOn(day) || db.dailySlotScores(id)[OccurrenceKey(day,slot)]!=null)
                                    null else t
                            }
                            try {if(eligible!=null) ReminderNotifications.postDailySlot(context,eligible,day,slot)}
                            finally {Store(context).use {db->db.trackers().firstOrNull{it.id==id}?.let {
                                Scheduler.scheduleDailySlot(context,it,slot)
                            }}}
                        }
                    }
                    Scheduler.ACTION_MEASURE -> {
                        val id=intent.getLongExtra("measure_id",-1L)
                        val time=runCatching{java.time.LocalTime.parse(intent.getStringExtra("measure_time"))}.getOrNull()
                        if(id>0 && time!=null){
                            val pair=Store(context).use{db->
                                val m=db.measureTrackers().firstOrNull{it.id==id}
                                if(m==null || !m.scheduled || !m.reminder || m.paused ||
                                    id in coveredIndividualMeasureIds(db.groups()) ||
                                    !m.schedule.dueOn(AppDay.now()) || time !in m.dailyTimes ||
                                    time in db.measureCompleted(id,AppDay.now()))null else
                                    m to MeasureOccurrence(id,AppDay.now(),time)
                            }
                            try{if(pair!=null)ReminderNotifications.postMeasure(context,pair.first,pair.second)}
                            finally{Store(context).use{db->db.measureTrackers().firstOrNull{it.id==id}?.let{
                                Scheduler.scheduleMeasure(context,it,time)
                            }}}
                        }
                    }
                    Scheduler.ACTION_COURSE -> {
                        val trackerId = intent.getLongExtra("course_tracker_id", -1L)
                        val slot = intent.getIntExtra("course_slot", -1)
                        val day = runCatching { LocalDate.parse(intent.getStringExtra("course_day")) }.getOrNull()
                        if(trackerId>0L && slot in 0..3) {
                            val allowed = Store(context).use { db ->
                                val t = db.trackers().firstOrNull { it.id==trackerId && !it.paused }
                                val plan = db.fixedCourse(trackerId)
                                val event = if(day!=null) plan?.eventsOn(day)?.firstOrNull{it.slot==slot} else null
                                if(t==null || plan?.remindersEnabled!=true ||
                                    trackerId in coveredIndividualTrackerIds(db.groups()) ||
                                    day==null || day!=AppDay.now() || event==null ||
                                    db.courseRecords(trackerId).containsKey(OccurrenceKey(day,slot))) null
                                else t to event
                            }
                            try { if(allowed!=null) ReminderNotifications.postCourse(context,allowed.first,allowed.second) }
                            finally {
                                Store(context).use { db ->
                                    db.trackers().firstOrNull{it.id==trackerId}?.let { Scheduler.scheduleCourseSlot(context,it,slot) }
                                }
                            }
                        }
                    }
                    Scheduler.ACTION_GROUP, Scheduler.ACTION_SLOT -> {
                        val id = intent.getLongExtra("group", -1L)
                        val slotId = intent.getStringExtra("slot") ?: "legacy"
                        val today = AppDay.now()
                        val (group, slot, missing, total) = Store(context).use { db ->
                            val allGroups = db.groups()
                            val g = allGroups.firstOrNull { it.id == id }
                            val selectedSlot = g?.effectiveReminderSlots()?.firstOrNull { it.id == slotId }
                            if (g == null || selectedSlot == null) GroupDelivery(null, null, 0, 0)
                            else {
                                val trackers = db.trackers()
                                val scores = db.scoresOn(today)
                                val due = groupNotificationTrackerIds(g, selectedSlot, allGroups,
                                    trackers, today, scores)
                                val ownedDue = groupNotificationTrackerIds(g, selectedSlot, allGroups,
                                    trackers, today, emptyMap())
                                val courses = trackers.filter { it.hasCourse && it.id in selectedSlot.trackerIds }
                                val plans = courses.mapNotNull { t -> db.fixedCourse(t.id)?.let { t.id to it } }.toMap()
                                val recorded = courses.associate { it.id to db.courseRecords(it.id) }
                                val courseDue = groupCourseEntries(g, selectedSlot, allGroups,
                                    trackers, plans, recorded, today)
                                val courseScheduled = groupCourseEntries(g, selectedSlot, allGroups,
                                    trackers, plans, emptyMap(), today)
                                val multi=trackers.filter {it.hasMultipleDailyTimes() && it.id in selectedSlot.trackerIds}
                                val multiRecords=multi.associate {it.id to db.dailySlotScores(it.id)}
                                val multiDue=groupDailySlotEntries(g,selectedSlot,allGroups,trackers,multiRecords,today)
                                val multiScheduled=groupDailySlotEntries(g,selectedSlot,allGroups,trackers,emptyMap(),today)
                                val measures=db.measureTrackers()
                                val measureRecords=selectedSlot.measureIds.associateWith{db.measureCompleted(it,today)}
                                val measureDue=groupMeasureEntries(g,selectedSlot,allGroups,measures,measureRecords,today)
                                val measureAll=groupMeasureEntries(g,selectedSlot,allGroups,measures,emptyMap(),today)
                                GroupDelivery(g, selectedSlot, due.size + courseDue.size + multiDue.size + measureDue.size,
                                    ownedDue.size + courseScheduled.size + multiScheduled.size + measureAll.size)
                            }
                        }
                        if (group != null && slot != null) {
                            try {
                                if (!group.paused && slot.enabled)
                                    ReminderNotifications.postGroup(context, group, slot, missing, total)
                            } finally {
                                Scheduler.scheduleGroupSlot(context, group, slot)
                            }
                        }
                    }
                    else -> {
                        val id = intent.getLongExtra("id", -1L)
                        val today = AppDay.now()
                        val (tracker, covered, dueAndIncomplete) = Store(context).use { db ->
                            val tracker = db.trackers().firstOrNull { it.id == id }
                            val covered = id in coveredIndividualTrackerIds(db.groups())
                            Triple(tracker, covered,
                                tracker != null && dueAndMissing(tracker, today, db.scoresOn(today)))
                        }
                        if (tracker != null) {
                            try {
                                // Re-check ownership and completion at delivery time, even if a
                                // previously scheduled alarm escaped cancellation during editing.
                                if (individualReminderAllowed(tracker, covered) && dueAndIncomplete)
                                    ReminderNotifications.postTracker(context, tracker)
                            } finally {
                                Scheduler.scheduleTracker(context, tracker, suppressed = covered)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                // A malformed/stale quick reply must never crash the application process.
                android.util.Log.w("EveryDayTaReminder", "Reminder delivery/action failed", e)
            } finally {
                pendingResult.finish()
            }
        }.start()
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        Thread {
            try {
                Scheduler.schedule(context)
                GridWidget.refresh(context)
            } finally {
                pendingResult.finish()
            }
        }.start()
    }
}

class GridWidget : android.appwidget.AppWidgetProvider() {
    companion object {
        private const val PERIOD_ACTION = "com.everydayta.app.WIDGET_CHANGE_PERIOD"

        private fun periodIntent(context: Context, widgetId: Int, delta: Int): PendingIntent {
            // The URI is part of Intent equality, so previous/next and different
            // widget instances cannot overwrite one another's PendingIntent.
            val intent = Intent(context, GridWidget::class.java)
                .setAction(PERIOD_ACTION)
                .setData(Uri.parse("everydayta://widget-period/$widgetId/$delta"))
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                .putExtra("period_delta", delta)
            return PendingIntent.getBroadcast(context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, GridWidget::class.java))
            val prefs = context.getSharedPreferences("widget_config", Context.MODE_PRIVATE)
            Palettes.useAccessibleGlobally = context.getSharedPreferences(
                "accessibility", Context.MODE_PRIVATE).getBoolean("accessible_palette", false)
            Store(context).use { store ->
                val trackers = store.trackers()
                val groups = store.groups()
                val measures = store.measureTrackers()
                ids.forEach { id ->
                    val views = RemoteViews(context.packageName, R.layout.widget)
                    val options = manager.getAppWidgetOptions(id)
                    if (prefs.getString("kind_$id", "tracker") == "measure") {
                        val selectedMeasure=measures.firstOrNull { it.uuid==prefs.getString("measure_uuid_$id",null) }
                        val days=prefs.getInt("measure_window_$id",30).coerceIn(1,365)
                        val anchor=runCatching { java.time.LocalDate.parse(prefs.getString("measure_anchor_$id",null)) }
                            .getOrNull() ?: AppDay.now()
                        views.setTextViewText(R.id.widget_title,selectedMeasure?.name ?: "No measurement selected")
                        views.setTextViewText(R.id.widget_summary,"${days}d · ending $anchor")
                        if (selectedMeasure!=null) {
                            views.setImageViewBitmap(R.id.widget_image,MeasureWidgetArtwork.render(
                                context,selectedMeasure,store.measureEvents(selectedMeasure.id),options,
                                (prefs.getString("measure_chart_$id","Default") ?: "Default")
                                    .let {if(it=="Default")selectedMeasure.chartStyle else it},days,anchor))
                        }
                        views.setViewVisibility(R.id.widget_prev,View.VISIBLE)
                        views.setViewVisibility(R.id.widget_next,View.VISIBLE)
                        views.setContentDescription(R.id.widget_prev,"Previous ${days}-day period")
                        views.setContentDescription(R.id.widget_next,"Next ${days}-day period")
                        views.setOnClickPendingIntent(R.id.widget_prev,periodIntent(context,id,-1))
                        views.setOnClickPendingIntent(R.id.widget_next,periodIntent(context,id,1))
                        val open=Intent(context,MainActivity::class.java)
                            .setAction("com.everydayta.app.WIDGET_OPEN_MEASURES_$id")
                            .putExtra("open_tab",2)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        views.setOnClickPendingIntent(R.id.widget_root,
                            PendingIntent.getActivity(context,id,open,
                                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                    } else if (prefs.getString("kind_$id", "tracker") == "group") {
                        val savedUuid = prefs.getString("group_uuid_$id", null)
                        val group = groups.firstOrNull { it.uuid == savedUuid }
                        val month = if (prefs.contains("month_selection_$id"))
                            WidgetPeriodRules.monthAt(prefs.getInt("month_selection_$id", 0))
                        else GroupMonthRules.monthFor(prefs.getInt("month_offset_$id", 0))
                        if (!prefs.contains("month_selection_$id"))
                            prefs.edit().putInt("month_selection_$id", WidgetPeriodRules.monthIndex(month)).apply()
                        val members = group?.trackerIds.orEmpty().mapNotNull { memberId ->
                            trackers.firstOrNull { it.id == memberId }
                        }
                        val observations = store.entriesForMonth(members.map { it.id }, month)
                        val memberCourses = members.mapNotNull { t -> store.fixedCourse(t.id)?.let { t.id to it } }.toMap()
                        val memberCourseRecords = members.filter { it.id in memberCourses }.associate { t ->
                            t.id to store.courseRecords(t.id)
                        }
                        val memberDailyScores=members.filter {it.hasMultipleDailyTimes()}.associate {t ->
                            t.id to store.dailySlotScores(t.id)
                        }
                        views.setTextViewText(R.id.widget_title, group?.name ?: "Group unavailable")
                        views.setTextViewText(R.id.widget_summary,
                            "${month.month.getDisplayName(TextStyle.SHORT, Locale.UK)} ${month.year}")
                        views.setImageViewBitmap(R.id.widget_image,
                            GroupWidgetArtwork.render(context, members, observations, month, options, memberCourses, memberCourseRecords, memberDailyScores))
                        views.setViewVisibility(R.id.widget_prev, View.VISIBLE)
                        views.setViewVisibility(R.id.widget_next, View.VISIBLE)
                        views.setContentDescription(R.id.widget_prev, "Previous month")
                        views.setContentDescription(R.id.widget_next, "Next month")
                        views.setOnClickPendingIntent(R.id.widget_prev, periodIntent(context, id, -1))
                        views.setOnClickPendingIntent(R.id.widget_next, periodIntent(context, id, 1))
                        val open = Intent(context, MainActivity::class.java)
                            .setAction("com.everydayta.app.WIDGET_OPEN_GROUP_$id")
                            .putExtra("group", group?.id ?: -1L)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        views.setOnClickPendingIntent(R.id.widget_root,
                            PendingIntent.getActivity(context, id, open,
                                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                    } else {
                        val savedUuid = prefs.getString("tracker_uuid_$id", null)
                        val tracker = if (savedUuid != null) trackers.firstOrNull { it.uuid == savedUuid }
                            else trackers.firstOrNull { it.id == prefs.getLong("tracker_$id", -1L) }
                        if (savedUuid == null && tracker != null)
                            prefs.edit().putString("tracker_uuid_$id", tracker.uuid).apply()
                        val data = tracker?.let { store.entries(it.id) } ?: emptyMap()
                        val course = tracker?.let { store.fixedCourse(it.id) }
                        val courseRecords = tracker?.let { if (course != null) store.courseRecords(it.id) else emptyMap() } ?: emptyMap()
                        val dailyScores = tracker?.let {if(it.hasMultipleDailyTimes()) store.dailySlotScores(it.id) else emptyMap()} ?: emptyMap()
                        val year = if (prefs.contains("year_selection_$id"))
                            prefs.getInt("year_selection_$id", AppDay.now().year)
                        else WidgetPeriodRules.yearFor(prefs.getInt("year_offset_$id", 0))
                        if (!prefs.contains("year_selection_$id"))
                            prefs.edit().putInt("year_selection_$id", year).apply()
                        val isMonth = prefs.getString("kind_$id", "tracker") == "month"
                        val month = if (prefs.contains("month_selection_$id"))
                            WidgetPeriodRules.monthAt(prefs.getInt("month_selection_$id", 0))
                        else GroupMonthRules.monthFor(prefs.getInt("month_offset_$id", 0))
                        if (isMonth && !prefs.contains("month_selection_$id"))
                            prefs.edit().putInt("month_selection_$id", WidgetPeriodRules.monthIndex(month)).apply()
                        views.setTextViewText(R.id.widget_title, tracker?.name ?: "No tracker selected")
                        if (isMonth) {
                            views.setTextViewText(R.id.widget_summary,
                                "${month.month.getDisplayName(TextStyle.SHORT, Locale.UK)} ${month.year}")
                            views.setImageViewBitmap(R.id.widget_image,
                                WidgetArtwork.renderMonth(context, tracker, data, month, options,
                                    course, courseRecords, dailyScores))
                        } else {
                        views.setTextViewText(R.id.widget_summary, when {
                            tracker == null -> "Tap to configure"
                            tracker.paused -> "$year · paused"
                            course != null -> "$year · ${courseRecords.keys.map { it.date }.distinct().count { it.year == year }} days"
                            tracker.hasMultipleDailyTimes() -> "$year · ${dailyScores.keys.map{it.date}.distinct().count{it.year==year}} days"
                            else -> "$year · ${data.keys.count { it.year == year }} days"
                        })
                        views.setImageViewBitmap(R.id.widget_image, WidgetArtwork.render(
                            context, tracker, data, year, prefs.getInt("layout_$id", 0), options, course, courseRecords, dailyScores))
                        }
                        views.setViewVisibility(R.id.widget_prev, View.VISIBLE)
                        views.setViewVisibility(R.id.widget_next, View.VISIBLE)
                        views.setContentDescription(R.id.widget_prev, if (isMonth) "Previous month" else "Previous year")
                        views.setContentDescription(R.id.widget_next, if (isMonth) "Next month" else "Next year")
                        views.setOnClickPendingIntent(R.id.widget_prev, periodIntent(context, id, -1))
                        views.setOnClickPendingIntent(R.id.widget_next, periodIntent(context, id, 1))
                        val open = Intent(context, MainActivity::class.java)
                            .setAction("com.everydayta.app.WIDGET_OPEN_TRACKER_$id")
                            .putExtra("tracker", tracker?.id ?: -1L)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        views.setOnClickPendingIntent(R.id.widget_root,
                            PendingIntent.getActivity(context, id, open,
                                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                    }
                    manager.updateAppWidget(id, views)
                }
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == PERIOD_ACTION) {
            val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID)
            val manager = AppWidgetManager.getInstance(context)
            if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID ||
                widgetId !in manager.getAppWidgetIds(ComponentName(context, GridWidget::class.java))) return
            val delta = intent.getIntExtra("period_delta", 0)
            if (delta != -1 && delta != 1) return
            val prefs = context.getSharedPreferences("widget_config", Context.MODE_PRIVATE)
            if (prefs.getString("kind_$widgetId", "tracker")=="measure") {
                val days=prefs.getInt("measure_window_$widgetId",30).coerceIn(1,365)
                val anchor=runCatching {LocalDate.parse(prefs.getString("measure_anchor_$widgetId",null))}
                    .getOrNull() ?: AppDay.now()
                val next=anchor.plusDays((days*delta).toLong())
                if(next.year !in 1900..2200)return
                prefs.edit().putString("measure_anchor_$widgetId",next.toString()).apply()
            } else if (prefs.getString("kind_$widgetId", "tracker") in setOf("group", "month")) {
                val selected = if (prefs.contains("month_selection_$widgetId"))
                    WidgetPeriodRules.monthAt(prefs.getInt("month_selection_$widgetId", 0))
                else GroupMonthRules.monthFor(prefs.getInt("month_offset_$widgetId", 0))
                val next = WidgetPeriodRules.boundedMonth(selected, delta)
                prefs.edit().putInt("month_selection_$widgetId",
                    WidgetPeriodRules.monthIndex(next)).apply()
            } else {
                val selected = if (prefs.contains("year_selection_$widgetId"))
                    prefs.getInt("year_selection_$widgetId", AppDay.now().year)
                else WidgetPeriodRules.yearFor(prefs.getInt("year_offset_$widgetId", 0))
                prefs.edit().putInt("year_selection_$widgetId",
                    WidgetPeriodRules.boundedYear(selected, delta)).apply()
            }
            val pending = goAsync()
            Thread {
                try { refresh(context.applicationContext) } finally { pending.finish() }
            }.start()
            return
        }
        super.onReceive(context, intent)
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        Thread { try { refresh(context.applicationContext) } finally { pending.finish() } }.start()
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        val edit = context.getSharedPreferences("widget_config", Context.MODE_PRIVATE).edit()
        ids.forEach { id ->
            listOf("kind_", "tracker_", "tracker_uuid_", "group_uuid_", "layout_", "month_offset_", "year_offset_", "year_selection_", "month_selection_", "measure_uuid_", "measure_chart_", "measure_window_", "measure_anchor_")
                .forEach { edit.remove("$it$id") }
        }
        edit.apply()
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager,
                                           appWidgetId: Int, newOptions: android.os.Bundle?) {
        super.onAppWidgetOptionsChanged(context, manager, appWidgetId, newOptions)
        val pending = goAsync()
        Thread { try { refresh(context.applicationContext) } finally { pending.finish() } }.start()
    }
}
