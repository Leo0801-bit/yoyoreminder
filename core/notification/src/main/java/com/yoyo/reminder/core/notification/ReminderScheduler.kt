package com.yoyo.reminder.core.notification

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import com.yoyo.reminder.core.data.agenda.Agenda
import com.yoyo.reminder.core.data.alarm.AlarmState
import com.yoyo.reminder.core.data.alarm.AlarmStore
import com.yoyo.reminder.core.data.alarm.LoggedDelivery
import com.yoyo.reminder.core.data.alarm.RegisteredSlot
import com.yoyo.reminder.core.data.alarm.ScheduledReminder
import com.yoyo.reminder.core.data.diag.ActivityLog
import com.yoyo.reminder.core.data.model.AppData
import com.yoyo.reminder.core.data.model.EventOps
import com.yoyo.reminder.core.data.platform.ReminderEngine
import com.yoyo.reminder.core.data.prefs.PrefsStore
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.domain.delivery.DeliveryArchiver
import com.yoyo.reminder.core.domain.delivery.FireGuard
import com.yoyo.reminder.core.domain.delivery.MakeupQueue
import com.yoyo.reminder.core.domain.delivery.MissedDetector
import com.yoyo.reminder.core.domain.reminder.SnoozePolicy
import com.yoyo.reminder.core.domain.scheduling.AlarmBudget
import com.yoyo.reminder.core.domain.scheduling.DedupeKey
import com.yoyo.reminder.core.domain.scheduling.ExactAlarmPermissionWatcher
import com.yoyo.reminder.core.domain.scheduling.PermissionChange
import com.yoyo.reminder.core.domain.scheduling.RebuildPolicy
import com.yoyo.reminder.core.domain.scheduling.RebuildTrigger
import com.yoyo.reminder.core.domain.scheduling.TierSelector
import com.yoyo.reminder.core.domain.timetable.CourseScheduler
import com.yoyo.reminder.core.model.AckType
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.DeliveryLog
import com.yoyo.reminder.core.model.FailReason
import com.yoyo.reminder.core.model.HolidayCategory
import com.yoyo.reminder.core.model.ReminderInstance
import com.yoyo.reminder.core.model.ScheduleTier
import com.yoyo.reminder.core.model.SourceType
import com.yoyo.reminder.core.model.time.TimeConstants
import com.yoyo.reminder.core.ui.text.DateText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Turns the domain's reminder plan into AlarmManager registrations and fired reminders into notifications
 * (PRD R2–R3, R23–R26).
 *
 * Rebuild: plan the next [HORIZON_DAYS] days of the current namespace plus pending one-offs, drop what already
 * fired (FireGuard), group with AlarmBudget (≤200 slots, 60 s groups), cancel stale PendingIntents and register
 * the rest with the API of each tier. Fire: write the DeliveryLog, post the notification and play the sound (the
 * app plays it, see ReminderSound), then rebuild so the next slot is registered.
 */
class ReminderScheduler(
    private val context: Context,
    private val repo: Repository,
    private val agenda: Agenda,
    private val store: AlarmStore,
    val notifier: ReminderNotifier,
    private val prefs: PrefsStore,
    private val log: ActivityLog,
    private val mirror: DirectBootMirror,
    private val scope: CoroutineScope,
) : ReminderEngine {
    private val alarmManager = context.getSystemService(AlarmManager::class.java)
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "yoyo-scheduler") }

    /** "key|action" pairs already acted on; cleared for a key when it fires again (after a snooze). */
    private val handledKeys: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val rebuildQueued = AtomicBoolean(false)
    private val time get() = repo.time
    private val text = DateText(context.resources)
    private val ns: String get() = repo.namespace

    private val _state = MutableStateFlow(AlarmState())
    /** Observed by settings / self-check pages (registered slots, delivery log). */
    override val state: StateFlow<AlarmState> = _state.asStateFlow()

    override fun canFullScreen(): Boolean = notifier.canFullScreen()
    override fun disabledChannels(): List<String> = notifier.disabledChannels()
    override fun channelSettingsIntent(channelId: String): Intent =
        Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName).putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, channelId)

    override fun canScheduleExact(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()

    /** Starts observing data and preference changes; called once from Application.onCreate after unlock. */
    fun start() {
        executor.execute { runCatching { _state.value = store.read(runBlocking { repo.await() }.namespace) } }
        scope.launch { repo.changes.collect { requestRebuild("data changed") } }
        scope.launch {
            prefs.prefs.map { it.allDayAnchor to it.lockScreenDetails }.distinctUntilChanged().drop(1).collect { requestRebuild("preferences changed") }
        }
        requestRebuild(RebuildTrigger.COLD_START.name)
        executor.execute { runCatching { announceMissed() }.onFailure { Log.e(TAG, "make-up check failed", it) } }
    }

    // ---- entry points ---------------------------------------------------------------------------

    override fun requestRebuild(reason: String) {
        if (rebuildQueued.compareAndSet(false, true)) {
            executor.execute {
                rebuildQueued.set(false)
                runCatching { rebuild(reason) }.onFailure { Log.e(TAG, "rebuild failed ($reason)", it) }
            }
        }
    }

    fun onSystemEvent(trigger: RebuildTrigger, pending: BroadcastReceiver.PendingResult?) = async(pending) {
        Log.i(TAG, "system event $trigger -> ${RebuildPolicy.actionFor(trigger)}")
        log.log(ns, "system event $trigger")
        rebuild(trigger.name)
    }

    /** Exact-alarm revocation is never broadcast; compare on resume (T2). Unlock also runs the make-up check. */
    fun onAppResumed() = executor.execute {
        val last = store.read(ns).lastExactPermission ?: return@execute
        if (ExactAlarmPermissionWatcher(last).check(canScheduleExact()) != PermissionChange.NONE) rebuild("permission changed")
    }

    fun onUserPresent() = executor.execute { runCatching { announceMissed() }.onFailure { Log.e(TAG, "make-up check failed", it) } }

    /**
     * The broadcast is released as soon as the reminder rings and is posted. Topping up the registered alarms runs as its
     * own task afterwards: holding the broadcast through that (seconds) queued every later broadcast to the app, so taps
     * on the notification's 完成 / 稍后 and swipes waited behind it and the alarm seemed not to respond.
     */
    fun onAlarm(requestCode: Int, pending: BroadcastReceiver.PendingResult?) {
        val finished = AtomicBoolean(false)
        val release = { if (finished.compareAndSet(false, true)) pending?.finish() }
        executor.execute {
            try {
                fire(requestCode, release)
            } catch (e: Exception) {
                Log.e(TAG, "fire failed", e)
            } finally {
                release()
            }
        }
        async(null) { rebuild("after fire") }
    }

    /**
     * The user-visible effect of a tap (silence, notification gone) happens at once on the calling thread; recording the
     * acknowledgement and rescheduling queue behind whatever the scheduler thread is doing (a rebuild right after a fire
     * takes seconds), which used to leave the alarm ringing after "完成" and made the tap feel ignored.
     */
    fun onAction(key: String, action: String, minutes: Long, pending: BroadcastReceiver.PendingResult?) {
        AlarmRingService.stop(context, key)
        if (action != ReminderNotifier.ACTION_DISMISS) notifier.cancel(key)
        // Repeated taps or swipes on a reminder already handled change nothing; they must not queue seconds of work each.
        if (action != ReminderNotifier.ACTION_OPEN && !handledKeys.add("$key|$action")) {
            pending?.finish()
            return
        }
        if (handledKeys.size > MAX_HANDLED_KEYS) handledKeys.clear()
        async(pending) { handle(key, action, minutes) }
    }

    /** A real reminder through the whole pipeline, [seconds] from now (settings → 测试提醒). */
    override fun scheduleTest(mode: AlertMode, seconds: Long) = executor.execute {
        val now = time.now()
        val occ = now.plusSeconds(seconds).atZone(time.zone()).toLocalDateTime().withNano(0)
        val key = DedupeKey.of(SourceType.EVENT, TEST_SOURCE, "test-${mode.name}", occ)
        val inst = ReminderInstance(key, ns, "test", SourceType.EVENT, TEST_SOURCE, key, occ, now.plusSeconds(seconds), mode, TierSelector.select(mode, canScheduleExact(), Build.VERSION.SDK_INT))
        val label = context.getString(when (mode) { AlertMode.ALARM -> R.string.mode_alarm; AlertMode.RING -> R.string.mode_ring; AlertMode.SILENT -> R.string.mode_silent })
        save(store.update(ns) { it.copy(oneOff = it.oneOff + ScheduledReminder(inst, context.getString(R.string.n_test_title, label), context.getString(R.string.n_test_body))) })
        rebuild("test reminder")
    }

    /** Read off the main thread (Room forbids main-thread queries). */
    fun reminderFor(key: String): ScheduledReminder? = store.read(ns).let { s ->
        s.showing.firstOrNull { it.instance.dedupeKey == key } ?: s.slots.flatMap { it.reminders }.firstOrNull { it.instance.dedupeKey == key }
    }

    // ---- rebuild -----------------------------------------------------------------------------

    @Synchronized
    fun rebuild(reason: String) {
        val data = runBlocking { repo.await() }
        val namespace = data.namespace
        val now = time.now()
        val zone = time.zone()
        val sdk = Build.VERSION.SDK_INT
        val canExact = canScheduleExact()
        val p = prefs.current
        var state = store.read(namespace)
        val change = ExactAlarmPermissionWatcher(state.lastExactPermission ?: canExact).check(canExact)

        // Slots that passed without firing: within the grace window an inexact alarm may still arrive, so it stays
        // registered; older ones enter the DeliveryLog as never fired and count as missed (C19).
        val grace = now.minus(Duration.ofMinutes(TimeConstants.MISSED_GRACE_MINUTES))
        val (overdue, live) = state.slots.partition { !it.triggerAt.isAfter(now) }
        val (stillPending, lost) = overdue.partition { it.triggerAt.isAfter(grace) }
        val known = state.logs.map { it.log.dedupeKey }.toSet()
        val lostReminders = lost.flatMap { it.reminders }.filter { it.instance.dedupeKey !in known }
        val lostByKey = lostReminders.associateBy { it.instance.dedupeKey }
        val lostLogs = DeliveryArchiver.archiveDue(lostReminders.map { it.instance }, now).newLogs.map { l ->
            val r = lostByKey.getValue(l.dedupeKey)
            LoggedDelivery(
                l.copy(failReason = if (!canExact && l.scheduleTier != ScheduleTier.INEXACT) FailReason.PERMISSION_MISSING else FailReason.UNKNOWN),
                r.title, r.instance.sourceType, r.instance.sourceId, r.instance.occurrenceLocal,
            )
        }
        val allLogs = state.logs + lostLogs
        val keptKeys = DeliveryArchiver.purgeExpired(allLogs.map { it.log }, now).map { it.dedupeKey }.toSet()
        val logs = allLogs.filter { it.log.dedupeKey in keptKeys }
        val deliveryLogs = logs.map { it.log }

        val planned = agenda.planReminders(data, now, zone, canExact, sdk, HORIZON_DAYS, p.allDayAnchor)
            .filter { FireGuard.shouldFire(it.dedupeKey, deliveryLogs) }
            .map { ScheduledReminder(it, titleOf(it, data), bodyOf(it, data, zone)) }
        val oneOff = state.oneOff.filter { it.instance.scheduledAt.isAfter(now) && FireGuard.shouldFire(it.instance.dedupeKey, deliveryLogs) }
            .map { it.copy(instance = it.instance.copy(scheduleTier = TierSelector.select(it.instance.alertMode, canExact, sdk))) }
        val byKey = (planned + oneOff).associateBy { it.instance.dedupeKey }
        val budget = AlarmBudget().plan(byKey.values.map { it.instance }, now)

        // Stable request codes keyed by the slot's first instance (R26.8); unused codes are released.
        val codes = HashMap<String, Int>()
        var next = state.nextCode
        val slots = budget.registered.map { slot ->
            val first = slot.instances.first().dedupeKey
            val code = state.codes[first] ?: codes[first] ?: next++
            codes[first] = code
            val tier = slot.instances.minOf { it.scheduleTier.ordinal }.let { ScheduleTier.entries[it] }
            RegisteredSlot(code, slot.triggerAt, tier, slot.instances.mapNotNull { byKey[it.dedupeKey] })
        } + stillPending
        stillPending.forEach { s -> s.reminders.firstOrNull()?.let { codes[it.instance.dedupeKey] = s.requestCode } }

        val newCodes = slots.map { it.requestCode }.toSet()
        (live + lost).filter { it.requestCode !in newCodes }.forEach { cancel(it.requestCode) }
        slots.filter { it.triggerAt.isAfter(now) }.forEach { register(it) }

        state = state.copy(slots = slots, codes = codes, nextCode = next, oneOff = oneOff, logs = logs, lastExactPermission = canExact)
        store.write(namespace, state)
        save(state)
        mirror.write(slots.map { s ->
            DirectBootMirror.Slot(s.requestCode, s.triggerAt.toEpochMilli(), s.tier.name, s.reminders.any { DirectBootMirror.isAlarm(it.instance.alertMode) }, notifier.channelFor(s.reminders.first()), p.alarmIgnoresSilent)
        })
        if (change != PermissionChange.NONE) log.log(namespace, "exact alarm permission $change")
        Log.i(TAG, "rebuild($reason): ${slots.size} slots, ${budget.deferred.size} deferred, exact=$canExact permission=$change, lost=${lostLogs.size}")
    }

    private fun register(slot: RegisteredSlot) {
        val pi = alarmIntent(slot.requestCode, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        val at = slot.triggerAt.toEpochMilli()
        try {
            when (slot.tier) {
                ScheduleTier.ALARM_CLOCK -> {
                    val show = PendingIntent.getActivity(
                        context, slot.requestCode, context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent(),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                    alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), pi)
                }
                ScheduleTier.EXACT -> alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                ScheduleTier.INEXACT -> alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
        } catch (e: SecurityException) {
            // Permission revoked between the check and the call: degrade instead of losing the reminder (T2, R23.6).
            Log.w(TAG, "exact alarm refused, falling back to inexact", e)
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    private fun cancel(code: Int) {
        alarmIntent(code, PendingIntent.FLAG_NO_CREATE)?.let { alarmManager.cancel(it); it.cancel() }
    }

    private fun alarmIntent(code: Int, flag: Int): PendingIntent? = alarmPendingIntent(context, code, flag)

    // ---- firing ------------------------------------------------------------------------------

    @Synchronized
    private fun fire(code: Int, released: () -> Unit = {}) {
        val now = time.now()
        val namespace = ns
        val state = store.read(namespace)
        val slot = state.slots.firstOrNull { it.requestCode == code }
        if (slot == null) {
            Log.w(TAG, "alarm $code is not registered any more")
            rebuild("stale alarm")
            return
        }
        val p = prefs.current
        val posted = NotificationManagerCompat.from(context).areNotificationsEnabled()
        val fullScreen = notifier.canFullScreen()
        val inUse = context.getSystemService(android.os.PowerManager::class.java).isInteractive && !context.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
        val fired = ArrayList<ScheduledReminder>()
        val newLogs = ArrayList<LoggedDelivery>()
        var ringOnce = false
        var alarmFallback = false
        // A reminder ringing again (after a snooze) takes taps again: forget earlier actions on it before it is shown.
        val slotKeys = slot.reminders.map { it.instance.dedupeKey }.toSet()
        handledKeys.removeAll { h -> h.substringBefore('|') in slotKeys }
        for (r in slot.reminders) {
            val i = r.instance
            if (!FireGuard.shouldFire(i.dedupeKey, state.deliveryLogs)) continue // clock moved back: never ring twice (R25.5)
            val ui = SnoozePolicy.uiFor(i, fullScreen, 0, i.alertMode == AlertMode.ALARM)
            val id = ReminderNotifier.notificationId(i.dedupeKey)
            val n = notifier.build(r, ui, p.lockScreenDetails, p.defaultSnoozeMinutes, inUse)
            if (i.alertMode == AlertMode.ALARM || ui.escalated) {
                if (!AlarmRingService.start(context, i.dedupeKey, id, n, p.alarmIgnoresSilent)) {
                    notifier.post(id, n)
                    alarmFallback = true
                }
            } else {
                notifier.post(id, n)
                if (i.alertMode == AlertMode.RING) ringOnce = true
            }
            fired += r
            newLogs += LoggedDelivery(
                DeliveryLog(
                    i.dedupeKey, i.namespace, i.alertMode, slot.tier, i.scheduledAt, firedAt = now, postedAt = if (posted) now else null,
                    snoozeCount = i.snoozeCount, failReason = if (posted) null else FailReason.PERMISSION_MISSING,
                ),
                r.title, i.sourceType, i.sourceId, i.occurrenceLocal,
            )
        }
        notifier.showGroupSummary(state.showing.size + fired.size)
        // Shown and ringing: let go of the broadcast now so a tap on the notification is not queued behind the saving below.
        // The blocking fallback sound still needs it to keep the process alive.
        if (!alarmFallback) released()
        val firedKeys = fired.map { it.instance.dedupeKey }.toSet()
        save(store.update(namespace) { s ->
            s.copy(
                slots = s.slots.filterNot { it.requestCode == code },
                oneOff = s.oneOff.filterNot { it.instance.dedupeKey in firedKeys },
                showing = (s.showing.filterNot { it.instance.dedupeKey in firedKeys } + fired).takeLast(MAX_SHOWING),
                logs = s.logs.filterNot { it.log.dedupeKey in firedKeys } + newLogs,
            )
        })
        log.log(namespace, "fired slot $code: ${fired.size} reminder(s), posted=$posted, late=${Duration.between(slot.triggerAt, now).seconds}s")
        // One sound per slot, however many reminders it groups (C23); played after the state is saved.
        if (alarmFallback) ReminderSound.playAlarmBlocking(context, ALARM_FALLBACK_MS, p.alarmIgnoresSilent)
        else if (ringOnce) ReminderSound.playRingOnce(context)
    }

    @Synchronized
    private fun handle(key: String, action: String, minutes: Long) {
        val now = time.now()
        val namespace = ns
        val r = reminderFor(key)
        when (action) {
            ReminderNotifier.ACTION_COMPLETE -> {
                ack(namespace, key, AckType.COMPLETED, now)
                if (r != null && r.instance.sourceType == SourceType.EVENT && repo.data.value?.events?.any { it.id == r.instance.sourceId } == true) {
                    repo.update { d -> EventOps.complete(d, r.instance.sourceId, r.instance.occurrenceLocal, now) }
                }
            }
            ReminderNotifier.ACTION_SNOOZE -> {
                if (r != null && r.instance.snoozeCount < SnoozePolicy.MAX_SNOOZES) {
                    val next = SnoozePolicy.snooze(r.instance, minutes.takeIf { it in SnoozePolicy.allowedMinutes } ?: DEFAULT_SNOOZE, now)
                    ack(namespace, key, AckType.SNOOZED, now)
                    save(store.update(namespace) { it.copy(oneOff = it.oneOff + r.copy(instance = next)) })
                }
            }
            ReminderNotifier.ACTION_OPEN -> ack(namespace, key, AckType.OPENED, now)
            ReminderNotifier.ACTION_DISMISS -> ack(namespace, key, AckType.DISMISSED, now)
        }
        // Any handling stops this reminder's ringing; the notification goes too unless it was swiped away already.
        AlarmRingService.stop(context, key)
        if (action != ReminderNotifier.ACTION_DISMISS) notifier.cancel(key)
        save(store.update(namespace) { s -> s.copy(showing = s.showing.filterNot { it.instance.dedupeKey == key }) })
        if (action == ReminderNotifier.ACTION_SNOOZE) rebuild("snooze")
    }

    /** The first acknowledgement wins; a later one (e.g. the dismiss after "完成") does not overwrite it. */
    private fun ack(namespace: String, key: String, type: AckType, now: Instant) = save(store.update(namespace) { s ->
        s.copy(logs = s.logs.map { if (it.log.dedupeKey == key && it.log.ackAt == null) it.copy(log = it.log.copy(ackAt = now, ackType = type)) else it })
    })

    /**
     * Make-up queue (R3.3, 29.2): on cold start and unlock, missed reminders of the last 24 hours that were not
     * announced yet become one digest notification; announced keys persist so a restart does not repeat them.
     */
    private fun announceMissed() {
        val namespace = runBlocking { repo.await() }.namespace
        val now = time.now()
        val state = store.read(namespace)
        val announced = store.meta(namespace, META_ANNOUNCED)?.let { j -> JSONArray(j).let { a -> (0 until a.length()).map { a.getString(it) } } }.orEmpty().toSet()
        val decision = MakeupQueue().onUnlockOrColdStart(state.deliveryLogs.filter { it.dedupeKey !in announced }, now)
        if (decision.digest.isEmpty()) return
        val titles = decision.digest.map { d -> state.logs.firstOrNull { it.log.dedupeKey == d.dedupeKey }?.title.orEmpty().ifEmpty { context.getString(R.string.title_fallback) } }
        notifier.showMakeupDigest(titles)
        val keep = state.logs.map { it.log.dedupeKey }.toSet()
        store.setMeta(namespace, META_ANNOUNCED, JSONArray((announced.filter { it in keep } + decision.digest.map { it.dedupeKey }).distinct()).toString())
        log.log(namespace, "make-up digest: ${decision.digest.size} missed")
    }

    /** Missed reminders for the make-up list and the self-check panel. */
    override fun missed(): List<LoggedDelivery> = time.now().let { now -> _state.value.logs.filter { MissedDetector.isMissed(it.log, now) } }

    private fun save(s: AlarmState) {
        _state.value = s
    }

    private fun async(pending: BroadcastReceiver.PendingResult?, block: () -> Unit) = executor.execute {
        try {
            block()
        } catch (e: Exception) {
            Log.e(TAG, "scheduler task failed", e)
        } finally {
            pending?.finish()
        }
    }

    // ---- notification text -------------------------------------------------------------------

    private fun titleOf(i: ReminderInstance, d: AppData): String = when (i.sourceType) {
        SourceType.EVENT -> d.events.firstOrNull { it.id == i.sourceId }?.title
        SourceType.COURSE -> d.courses.firstOrNull { it.id == i.sourceId }?.name
        SourceType.HOLIDAY -> i.sourceId.split(':').getOrNull(1)
    } ?: context.getString(R.string.title_fallback)

    private fun bodyOf(i: ReminderInstance, d: AppData, zone: ZoneId): String {
        val fireDate = i.scheduledAt.atZone(zone).toLocalDate()
        val lead = Duration.between(i.scheduledAt, i.occurrenceLocal.atZone(zone).toInstant()).toMinutes()
        return when (i.sourceType) {
            SourceType.EVENT -> {
                val e = d.events.firstOrNull { it.id == i.sourceId }
                val dateOnly = e != null && (e.allDay || e.startLocal == null)
                val day = dayWord(i.occurrenceLocal.toLocalDate(), fireDate)
                val head = if (dateOnly) context.getString(R.string.body_all_day, day)
                else context.getString(R.string.body_starts, day, text.time(i.occurrenceLocal)) + if (lead > 0) context.getString(R.string.body_in_minutes, lead.toInt()) else ""
                listOf(head, e?.note.orEmpty()).filter { it.isNotBlank() }.joinToString("\n")
            }
            SourceType.COURSE -> {
                val course = d.courses.firstOrNull { it.id == i.sourceId }
                val occ = agenda.courseSchedule(d, i.occurrenceLocal.toLocalDate(), 1).occurrences.firstOrNull { it.courseId == i.sourceId && it.startLocal == i.occurrenceLocal }
                if (course != null && occ != null) context.getString(R.string.body_course, CourseScheduler.reminderText(course, occ), lead.toInt())
                else context.getString(R.string.body_course_fallback, text.time(i.occurrenceLocal))
            }
            SourceType.HOLIDAY -> {
                val parts = i.sourceId.split(':')
                val date = parts.getOrNull(2)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: i.occurrenceLocal.toLocalDate()
                val cat = parts.getOrNull(0)?.let { runCatching { HolidayCategory.valueOf(it) }.getOrNull() }
                val tail = context.getString(
                    when (cat) {
                        HolidayCategory.WORKDAY_SHIFT -> R.string.body_shift_workday
                        HolidayCategory.LEGAL -> R.string.cat_legal
                        HolidayCategory.TRADITIONAL -> R.string.cat_traditional
                        HolidayCategory.SOLAR_TERM -> R.string.cat_term
                        else -> R.string.cat_solar
                    },
                )
                context.getString(R.string.body_holiday, dayWord(date, fireDate), text.md(date), tail)
            }
        }
    }

    private fun dayWord(date: LocalDate, from: LocalDate): String =
        if (ChronoUnit.DAYS.between(from, date) in 0..2) text.relativeDay(date, from) else text.mdw(date)

    companion object {
        private const val TAG = "YoyoScheduler"
        const val HORIZON_DAYS = 14L
        const val TEST_SOURCE = "test"
        private const val MAX_SHOWING = 50
        private const val MAX_HANDLED_KEYS = 500
        private const val ALARM_FALLBACK_MS = 30_000L
        private const val DEFAULT_SNOOZE = 10L
        private const val META_ANNOUNCED = "makeup.announced"

        fun alarmPendingIntent(context: Context, code: Int, flag: Int): PendingIntent? = PendingIntent.getBroadcast(
            context, code,
            Intent(context, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_FIRE).putExtra(AlarmReceiver.EXTRA_CODE, code),
            flag or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
