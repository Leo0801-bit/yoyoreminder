package com.yoyo.reminder.core.domain.sync

import com.yoyo.reminder.core.model.OutboxEntry
import com.yoyo.reminder.core.model.SaveState
import com.yoyo.reminder.core.model.SyncState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant

enum class PushKind { CREATE, UPDATE, DELETE }

data class PushOperation(val kind: PushKind, val entityType: String, val entityId: String, val baseVersion: Long?, val payload: String?, val idempotencyKey: String)

/**
 * Outbox coalescing of PRD 29.6 (R38): offline edits of one entity collapse into one final operation.
 * Create + later updates = one create with the latest state; create + delete before sending = nothing;
 * update(s) + delete = one tombstone; several updates = one update against the version the server
 * last confirmed. The idempotency key is derived from the final operation, so retries reuse it.
 */
object OutboxCoalescer {
    fun coalesce(entries: List<OutboxEntry>): List<PushOperation> =
        entries.groupBy { it.entityType to it.entityId }.mapNotNull { (key, list) ->
            val ordered = list.sortedBy { it.enqueuedAt }
            val first = ordered.first()
            val last = ordered.last()
            val createdLocally = first.baseVersion == null
            val kind = when {
                last.payload == null && createdLocally -> return@mapNotNull null
                last.payload == null -> PushKind.DELETE
                createdLocally -> PushKind.CREATE
                else -> PushKind.UPDATE
            }
            val idem = sha("${key.first}|${key.second}|$kind|${first.baseVersion}|${last.payload}")
            PushOperation(kind, key.first, key.second, first.baseVersion, last.payload, idem)
        }.sortedWith(compareBy({ it.entityType }, { it.entityId }))

    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
}

sealed interface PushResponse {
    data class Accepted(val newVersion: Long) : PushResponse
    data class Conflict(val serverVersion: Long, val serverPayload: String?) : PushResponse
    data object NetworkError : PushResponse
}

data class ConflictCopy(val entityType: String, val entityId: String, val localPayload: String?, val serverPayload: String?, val serverVersion: Long)

enum class ConflictChoice { KEEP_LOCAL, KEEP_SERVER }

data class Resolution(val newOutboxEntry: OutboxEntry?, val applyServerPayload: String?, val rebuildFrom: ConflictChoice)

/** A version mismatch is never overwritten silently: both sides are kept until the user picks one (R38). */
object ConflictResolver {
    fun conflictOf(op: PushOperation, r: PushResponse.Conflict) = ConflictCopy(op.entityType, op.entityId, op.payload, r.serverPayload, r.serverVersion)

    fun resolve(c: ConflictCopy, choice: ConflictChoice, now: Instant): Resolution = when (choice) {
        ConflictChoice.KEEP_LOCAL -> Resolution(
            OutboxEntry(c.entityType, c.entityId, c.serverVersion, c.localPayload, "resolve-${c.entityId}-${c.serverVersion}", now),
            null, ConflictChoice.KEEP_LOCAL,
        )
        ConflictChoice.KEEP_SERVER -> Resolution(null, c.serverPayload, ConflictChoice.KEEP_SERVER)
    }
}

/** The four visible sync states of PRD R32.2. */
class SyncStatusTracker {
    var state: SyncState = SyncState.SYNCED
        private set
    var attempts: Int = 0
        private set

    fun onLocalChange() { if (state != SyncState.CONFLICT) state = SyncState.PENDING }
    fun onPushed(response: PushResponse) {
        state = when (response) {
            is PushResponse.Accepted -> SyncState.SYNCED.also { attempts = 0 }
            is PushResponse.Conflict -> SyncState.CONFLICT
            PushResponse.NetworkError -> SyncState.FAILED_RETRYING.also { attempts++ }
        }
    }
    fun onConflictResolved() { state = SyncState.PENDING }
}

/** Network rules of PRD R32.1: 5 s connect, 15 s read, exponential backoff for idempotent calls only. */
object NetworkPolicy {
    val CONNECT_TIMEOUT: Duration = Duration.ofSeconds(5)
    val READ_TIMEOUT: Duration = Duration.ofSeconds(15)
    private val MAX_BACKOFF: Duration = Duration.ofMinutes(5)

    fun retryDelay(attempt: Int, idempotent: Boolean): Duration? {
        if (!idempotent) return null
        val seconds = 1L shl minOf(attempt, 16)
        return minOf(Duration.ofSeconds(seconds), MAX_BACKOFF)
    }
}

/** "已保存" appears only after the local transaction succeeded, independently of sync (PRD 30.1). */
object SaveStatus {
    fun afterLocalTransaction(committed: Boolean): SaveState = if (committed) SaveState.SAVED else SaveState.SAVE_FAILED
}

/** Save buttons are single-flight: a double tap must not create two events (PRD 29.6). */
class SingleFlight {
    private val running = HashSet<String>()
    fun tryBegin(formId: String): Boolean = running.add(formId)
    fun end(formId: String) { running.remove(formId) }
}

data class RemoteConfig(val minVersion: String, val features: Map<String, Boolean>, val serverTime: Instant?, val fromDefaults: Boolean)

/** Remote configuration with built-in defaults whenever it cannot be read (PRD 19.1, 24.2). */
object RemoteConfigParser {
    val DEFAULT = RemoteConfig("1.0.0", mapOf("decorativeBlur" to false, "solarTerms" to false), null, true)

    fun parse(json: String?): RemoteConfig {
        if (json.isNullOrBlank()) return DEFAULT
        return try {
            val o: JsonObject = Json.parseToJsonElement(json).jsonObject
            val features = o["features"]?.jsonObject?.mapNotNull { (k, v) -> v.jsonPrimitive.booleanOrNull?.let { k to it } }?.toMap()
            RemoteConfig(
                o["minVersion"]?.jsonPrimitive?.content ?: DEFAULT.minVersion,
                DEFAULT.features + (features ?: emptyMap()),
                o["serverTimeMillis"]?.jsonPrimitive?.longOrNull?.let { Instant.ofEpochMilli(it) },
                false,
            )
        } catch (_: IllegalArgumentException) {
            DEFAULT
        }
    }
}

/** Version gate (PRD 19.1): numeric, dot-separated comparison; "1.10.0" is newer than "1.9.9". */
object VersionGate {
    fun mustUpdate(current: String, minimum: String): Boolean = compare(current, minimum) < 0

    fun compare(a: String, b: String): Int {
        val x = a.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }
}

/** Device clock check against server time (PRD R25.3): more than two minutes off raises a banner. */
object ClockSkew {
    val THRESHOLD: Duration = Duration.ofMinutes(2)
    fun isSkewed(deviceNow: Instant, serverNow: Instant): Boolean = Duration.between(serverNow, deviceNow).abs() > THRESHOLD
}
