package com.yoyo.reminder.core.domain.account

import com.yoyo.reminder.core.model.time.TimeConstants
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

const val GUEST_NAMESPACE = "guest"

/** What is registered with AlarmManager, per namespace (PRD R37). */
class AlarmRegistry {
    private val byNamespace = HashMap<String, MutableSet<String>>()

    fun register(namespace: String, keys: Collection<String>) {
        byNamespace.getOrPut(namespace) { mutableSetOf() } += keys
    }

    fun keysOf(namespace: String): Set<String> = byNamespace[namespace].orEmpty().toSet()

    fun cancelAll(namespace: String): Set<String> = byNamespace.remove(namespace).orEmpty()
}

sealed interface SwitchStep {
    data object PauseScheduling : SwitchStep
    data class CancelAlarms(val namespace: String, val keys: Set<String>) : SwitchStep
    data object ClearPlaintextInMemory : SwitchStep
    data object ClearCredentials : SwitchStep
    data object ClearWidgets : SwitchStep
    data class UnlockCache(val namespace: String) : SwitchStep
    data class Sync(val namespace: String) : SwitchStep
    data class RebuildReminders(val namespace: String) : SwitchStep
    data object RefreshWidgets : SwitchStep
}

/**
 * Account switching of PRD 29.5: pause scheduling and cancel every alarm of the old namespace before
 * clearing plaintext and credentials; clear widgets before the new account's data appears; then only
 * the new namespace is synced and rebuilt. The old account's encrypted cache stays on the device.
 */
class AccountSession(private val registry: AlarmRegistry, active: String = GUEST_NAMESPACE) {
    var active: String = active
        private set

    fun switchTo(newNamespace: String): List<SwitchStep> {
        require(newNamespace != active) { "already in $newNamespace" }
        val steps = listOf(
            SwitchStep.PauseScheduling,
            SwitchStep.CancelAlarms(active, registry.cancelAll(active)),
            SwitchStep.ClearPlaintextInMemory,
            SwitchStep.ClearCredentials,
            SwitchStep.ClearWidgets,
            SwitchStep.UnlockCache(newNamespace),
            SwitchStep.Sync(newNamespace),
            SwitchStep.RebuildReminders(newNamespace),
            SwitchStep.RefreshWidgets,
        )
        active = newNamespace
        return steps
    }

    /** Anything namespaced (notifications, search hits, drafts, widget rows) is filtered by the active namespace. */
    fun <T> visible(items: Collection<T>, namespaceOf: (T) -> String): List<T> = items.filter { namespaceOf(it) == active }
}

/**
 * Device identity (PRD 10.2 as revised by T6): an installation id created after privacy consent, and
 * a salted hash of ANDROID_ID only when the server's risk control needs a device dimension. No App Set ID.
 */
object DeviceIdentity {
    fun installationId(consentGiven: Boolean, random: () -> String): String? = if (consentGiven) random() else null

    fun hashedAndroidId(androidId: String, salt: String): String =
        MessageDigest.getInstance("SHA-256").digest("$salt:$androidId".toByteArray()).joinToString("") { "%02x".format(it) }
}

/** Account deletion with a seven-day cooling-off period (PRD R21, R29.4). */
data class DeletionRequest(val requestedAt: Instant) {
    val deleteAt: Instant get() = requestedAt.plus(Duration.ofDays(TimeConstants.ACCOUNT_DELETION_COOLING_DAYS))
    fun isDue(now: Instant): Boolean = !now.isBefore(deleteAt)
    fun canStillCancel(now: Instant): Boolean = now.isBefore(deleteAt)
}

/** Client side of the verification-code limits (PRD R29.1): 60 s between sends, 10 per number per day. */
class VerificationThrottle(private val zone: ZoneId, private val dailyLimit: Int = 10) {
    private val sends = HashMap<String, MutableList<Instant>>()

    fun secondsUntilAllowed(phone: String, now: Instant): Long {
        val list = sends[phone].orEmpty()
        val today = now.atZone(zone).toLocalDate()
        if (list.count { it.atZone(zone).toLocalDate() == today } >= dailyLimit) return secondsToMidnight(now, today)
        val last = list.maxOrNull() ?: return 0
        return (TimeConstants.VERIFICATION_RESEND_SECONDS - Duration.between(last, now).seconds).coerceAtLeast(0)
    }

    fun recordSend(phone: String, now: Instant) {
        check(secondsUntilAllowed(phone, now) == 0L) { "sending is not allowed yet" }
        sends.getOrPut(phone) { mutableListOf() } += now
    }

    private fun secondsToMidnight(now: Instant, today: LocalDate): Long =
        Duration.between(now, today.plusDays(1).atStartOfDay(zone).toInstant()).seconds
}

enum class AuthDecision { OK, REFRESH_THEN_RETRY, LOGOUT }

/** Double tokens (PRD R29.3, R31.5): a 401 refreshes once; a second 401 logs out. */
object AuthGate {
    fun onResponse(httpStatus: Int, alreadyRefreshed: Boolean): AuthDecision = when {
        httpStatus != 401 -> AuthDecision.OK
        alreadyRefreshed -> AuthDecision.LOGOUT
        else -> AuthDecision.REFRESH_THEN_RETRY
    }
}

data class NamespacedRecord(val namespace: String, val id: String, val version: Long, val payload: String)

data class GuestMergeResult(val moved: List<NamespacedRecord>, val conflicts: List<Pair<NamespacedRecord, NamespacedRecord>>, val leftInGuest: List<NamespacedRecord>)

/**
 * Guest-to-account merge (PRD R29.8, R38 as unified by C3): nothing moves without the user's
 * ownership confirmation; differing versions of the same record are kept side by side as a conflict,
 * never resolved by "last writer wins".
 */
object GuestMergePlanner {
    fun plan(guest: List<NamespacedRecord>, account: List<NamespacedRecord>, accountNamespace: String, ownershipConfirmed: Boolean): GuestMergeResult {
        if (!ownershipConfirmed) return GuestMergeResult(emptyList(), emptyList(), guest)
        val byId = account.associateBy { it.id }
        val moved = ArrayList<NamespacedRecord>()
        val conflicts = ArrayList<Pair<NamespacedRecord, NamespacedRecord>>()
        for (g in guest) {
            val a = byId[g.id]
            when {
                a == null -> moved += g.copy(namespace = accountNamespace)
                a.payload == g.payload -> Unit
                else -> conflicts += g.copy(namespace = accountNamespace) to a
            }
        }
        return GuestMergeResult(moved, conflicts, emptyList())
    }
}
