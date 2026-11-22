package com.yoyo.reminder.core.data.alarm

import androidx.room.withTransaction
import com.yoyo.reminder.core.data.db.DeliveryLogEntity
import com.yoyo.reminder.core.data.db.InstanceEntity
import com.yoyo.reminder.core.data.db.RequestCodeEntity
import com.yoyo.reminder.core.data.db.YoyoDatabase
import com.yoyo.reminder.core.data.security.FieldCipher
import com.yoyo.reminder.core.model.AckType
import com.yoyo.reminder.core.model.AlertMode
import com.yoyo.reminder.core.model.DeliveryLog
import com.yoyo.reminder.core.model.FailReason
import com.yoyo.reminder.core.model.ReminderInstance
import com.yoyo.reminder.core.model.ScheduleTier
import com.yoyo.reminder.core.model.SourceType
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.time.LocalDateTime

/** A planned instance plus the text its notification shows; the text is fixed when the alarm is registered. */
data class ScheduledReminder(val instance: ReminderInstance, val title: String, val body: String)

/** One AlarmManager registration and the reminders it fires (one, or several within 60 s; C23). */
data class RegisteredSlot(val requestCode: Int, val triggerAt: Instant, val tier: ScheduleTier, val reminders: List<ScheduledReminder>)

/** A delivery log row plus the title it had when it fired, for the self-check and make-up lists. */
data class LoggedDelivery(
    val log: DeliveryLog,
    val title: String,
    val sourceType: SourceType? = null,
    val sourceId: String? = null,
    val occurrenceLocal: LocalDateTime? = null,
)

/**
 * Scheduler state of one namespace: what is registered with AlarmManager, request codes, one-off instances
 * (snoozes, tests), notifications on screen and the 90-day delivery history.
 */
data class AlarmState(
    val slots: List<RegisteredSlot> = emptyList(),
    val codes: Map<String, Int> = emptyMap(),
    val nextCode: Int = 1,
    val oneOff: List<ScheduledReminder> = emptyList(),
    val showing: List<ScheduledReminder> = emptyList(),
    val logs: List<LoggedDelivery> = emptyList(),
    val lastExactPermission: Boolean? = null,
) {
    val deliveryLogs: List<DeliveryLog> get() = logs.map { it.log }
}

/**
 * Room-backed store of [AlarmState] (R27.8: instances live apart from events and are a rebuildable cache).
 * Called from the scheduler's own thread, never the main thread.
 */
class AlarmStore(private val db: YoyoDatabase, private val cipher: FieldCipher, private val metaKey: (String) -> String = { "alarm.lastExact" }) {
    private val dao get() = db.alarms()

    @Synchronized
    fun read(ns: String): AlarmState {
        val rows = dao.instances(ns)
        val slots = rows.filter { it.state == REGISTERED }.groupBy { it.requestCode ?: -1 }.map { (code, members) ->
            val first = members.first()
            RegisteredSlot(code, Instant.ofEpochMilli(first.slotTriggerAt ?: first.scheduledAt), ScheduleTier.valueOf(first.slotTier ?: first.scheduleTier), members.sortedBy { it.scheduledAt }.map(::reminder))
        }.sortedBy { it.triggerAt }
        val codes = dao.codes(ns).associate { it.dedupeKey to it.code }
        val lastExact = db.meta().all(ns).firstOrNull { it.key == metaKey(ns) }?.value?.toBooleanStrictOrNull()
        return AlarmState(
            slots = slots,
            codes = codes,
            nextCode = dao.maxCode() + 1,
            oneOff = rows.filter { it.state == ONE_OFF }.map(::reminder),
            showing = rows.filter { it.state == SHOWING }.map(::reminder),
            logs = dao.logs(ns).map {
                LoggedDelivery(
                    log(it), it.titleEnc?.let { t -> cipher.decrypt(ns, t) }.orEmpty(),
                    it.sourceType?.let(SourceType::valueOf), it.sourceId, it.occurrenceLocal?.let(LocalDateTime::parse),
                )
            },
            lastExactPermission = lastExact,
        )
    }

    @Synchronized
    fun write(ns: String, s: AlarmState) = runBlocking {
        db.withTransaction {
            dao.clearInstances(ns)
            val rows = s.slots.flatMap { slot -> slot.reminders.map { entity(ns, it, REGISTERED, slot) } } +
                s.oneOff.map { entity(ns, it, ONE_OFF, null) } + s.showing.map { entity(ns, it, SHOWING, null) }
            if (rows.isNotEmpty()) dao.insertInstances(rows.distinctBy { it.dedupeKey to it.state })
            dao.clearCodes(ns)
            if (s.codes.isNotEmpty()) dao.insertCodes(s.codes.map { (k, v) -> RequestCodeEntity(ns, k, v) })
            if (s.logs.isNotEmpty()) dao.upsertLogs(s.logs.map { logEntity(ns, it) })
            s.logs.minOfOrNull { it.log.scheduledAt }?.let { dao.purgeLogs(ns, it.toEpochMilli()) }
            s.lastExactPermission?.let { db.meta().upsert(listOf(com.yoyo.reminder.core.data.db.MetaEntity(ns, metaKey(ns), it.toString()))) }
        }
    }

    @Synchronized
    fun update(ns: String, change: (AlarmState) -> AlarmState): AlarmState = change(read(ns)).also { write(ns, it) }

    /** Small scheduler bookkeeping (e.g. make-up digest keys already announced), per namespace. */
    fun meta(ns: String, key: String): String? = db.meta().all(ns).firstOrNull { it.key == key }?.value

    fun setMeta(ns: String, key: String, value: String) = db.meta().upsert(listOf(com.yoyo.reminder.core.data.db.MetaEntity(ns, key, value)))

    private fun entity(ns: String, r: ScheduledReminder, state: String, slot: RegisteredSlot?): InstanceEntity {
        val i = r.instance
        return InstanceEntity(
            ns, i.dedupeKey, state, slot?.requestCode, slot?.triggerAt?.toEpochMilli(), slot?.tier?.name,
            i.specId, i.sourceType.name, i.sourceId, i.occurrenceLocal.toString(), i.scheduledAt.toEpochMilli(), i.alertMode.name, i.scheduleTier.name, i.snoozeCount,
            cipher.encrypt(ns, r.title), cipher.encrypt(ns, r.body),
        )
    }

    private fun reminder(e: InstanceEntity) = ScheduledReminder(
        ReminderInstance(
            e.dedupeKey, e.namespace, e.specId, SourceType.valueOf(e.sourceType), e.sourceId, e.dedupeKey, LocalDateTime.parse(e.occurrenceLocal),
            Instant.ofEpochMilli(e.scheduledAt), AlertMode.valueOf(e.alertMode), ScheduleTier.valueOf(e.scheduleTier), e.snoozeCount,
        ),
        cipher.decrypt(e.namespace, e.titleEnc), cipher.decrypt(e.namespace, e.bodyEnc),
    )

    private fun logEntity(ns: String, d: LoggedDelivery): DeliveryLogEntity {
        val l = d.log
        return DeliveryLogEntity(
            ns, l.dedupeKey, l.alertMode.name, l.scheduleTier.name, l.scheduledAt.toEpochMilli(), l.firedAt?.toEpochMilli(), l.postedAt?.toEpochMilli(),
            l.ackAt?.toEpochMilli(), l.ackType?.name, l.snoozeCount, l.failReason?.name, l.cancelledByUserAt?.toEpochMilli(),
            d.title.takeIf { it.isNotEmpty() }?.let { cipher.encrypt(ns, it) },
            d.sourceType?.name, d.sourceId, d.occurrenceLocal?.toString(),
        )
    }

    private fun log(e: DeliveryLogEntity) = DeliveryLog(
        e.dedupeKey, e.namespace, AlertMode.valueOf(e.alertMode), ScheduleTier.valueOf(e.scheduleTier), Instant.ofEpochMilli(e.scheduledAt),
        e.firedAt?.let(Instant::ofEpochMilli), e.postedAt?.let(Instant::ofEpochMilli), e.ackAt?.let(Instant::ofEpochMilli), e.ackType?.let(AckType::valueOf),
        e.snoozeCount, e.failReason?.let(FailReason::valueOf), e.cancelledByUserAt?.let(Instant::ofEpochMilli),
    )

    companion object {
        const val REGISTERED = "REGISTERED"
        const val ONE_OFF = "ONE_OFF"
        const val SHOWING = "SHOWING"
    }
}
