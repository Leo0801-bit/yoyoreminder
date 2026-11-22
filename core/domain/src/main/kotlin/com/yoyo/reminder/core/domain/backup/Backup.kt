package com.yoyo.reminder.core.domain.backup

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** One stored row of a backed-up table; [json] is the entity serialised by the data layer. */
data class BackupRecord(val id: String, val json: String)

/**
 * The content of a full backup (PRD 30.4 R45). Only user data: lists, events, reminder specs and
 * overrides, tags, semesters, sections, courses, course slots and exceptions, custom holiday choices
 * and preferences. Tokens, diagnostics, delivery history and rebuildable reminder instances are
 * refused (D15).
 */
data class BackupContent(val namespace: String, val schemaVersion: Int, val tables: Map<String, List<BackupRecord>>) {
    init {
        val forbidden = tables.keys.filter { it in FORBIDDEN_TABLES }
        require(forbidden.isEmpty()) { "tables not allowed in a backup: $forbidden" }
    }

    fun counts(): Map<String, Int> = tables.mapValues { it.value.size }

    companion object {
        val FORBIDDEN_TABLES = setOf("tokens", "credentials", "diagnostics", "logs", "delivery_log", "reminder_instance")
    }
}

enum class BackupError { UNKNOWN_FORMAT, UNSUPPORTED_FORMAT_VERSION, UNSUPPORTED_SCHEMA, WRONG_PASSWORD_OR_TAMPERED, CORRUPTED }

class BackupException(val error: BackupError, message: String) : Exception(message)

data class BackupSummary(val namespace: String, val schemaVersion: Int, val createdAt: Instant, val counts: Map<String, Int>)

/**
 * .yoyobackup format, frozen for SECURITY-IMPL.md (PRD 30.4, 31.4.5):
 * magic "YOYOBAK" + format byte, a length-prefixed JSON header (format, schema, time, namespace,
 * counts, KDF and cipher parameters), then AES-256-GCM ciphertext of the JSON payload with the header
 * as additional authenticated data, so any change to header or body fails authentication. The key
 * comes from the user's passphrase via PBKDF2-HMAC-SHA256; the passphrase is never stored.
 * Only platform javax.crypto is used.
 */
object BackupCodec {
    const val FORMAT_VERSION = 1
    const val DEFAULT_ITERATIONS = 600_000
    const val MIN_PASSWORD_LENGTH = 8
    private val MAGIC = "YOYOBAK".toByteArray()
    private const val KEY_BITS = 256
    private const val TAG_BITS = 128
    private val random = SecureRandom()

    fun export(content: BackupContent, password: CharArray, createdAt: Instant, iterations: Int = DEFAULT_ITERATIONS): ByteArray {
        require(password.size >= MIN_PASSWORD_LENGTH) { "password must have at least $MIN_PASSWORD_LENGTH characters" }
        require(iterations >= 100_000) { "too few KDF iterations" }
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val header = buildJsonObject {
            put("format", FORMAT_VERSION)
            put("schema", content.schemaVersion)
            put("createdAt", createdAt.toString())
            put("namespace", content.namespace)
            put("counts", JsonObject(content.counts().mapValues { JsonPrimitive(it.value) }))
            put("kdf", buildJsonObject { put("alg", "PBKDF2WithHmacSHA256"); put("iterations", iterations); put("salt", b64(salt)) })
            put("cipher", buildJsonObject { put("alg", "AES/GCM/NoPadding"); put("iv", b64(iv)); put("tagBits", TAG_BITS) })
        }.toString().toByteArray()
        val payload = JsonObject(content.tables.mapValues { (_, rows) ->
            JsonArray(rows.map { buildJsonObject { put("id", it.id); put("json", it.json) } })
        }).toString().toByteArray()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt, iterations), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(header)
        val body = cipher.doFinal(payload)
        return ByteArrayOutputStream().apply {
            write(MAGIC); write(FORMAT_VERSION)
            write(ByteBuffer.allocate(4).putInt(header.size).array()); write(header); write(body)
        }.toByteArray()
    }

    /** Reads only the header, for the confirmation page before restoring (PRD 30.4 "恢复校验"). */
    fun summary(bytes: ByteArray): BackupSummary = parse(bytes).let { (h, _, _) ->
        BackupSummary(h.str("namespace"), h.getValue("schema").jsonPrimitive.int, Instant.parse(h.str("createdAt")),
            h.getValue("counts").jsonObject.mapValues { it.value.jsonPrimitive.int })
    }

    fun import(bytes: ByteArray, password: CharArray, currentSchemaVersion: Int): BackupContent {
        val (header, headerBytes, body) = parse(bytes)
        val schema = header.getValue("schema").jsonPrimitive.int
        if (schema > currentSchemaVersion) throw BackupException(BackupError.UNSUPPORTED_SCHEMA, "backup schema $schema is newer than $currentSchemaVersion")
        val kdf = header.getValue("kdf").jsonObject
        val cipherSpec = header.getValue("cipher").jsonObject
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            key(password, unb64(kdf.str("salt")), kdf.getValue("iterations").jsonPrimitive.int),
            GCMParameterSpec(cipherSpec.getValue("tagBits").jsonPrimitive.int, unb64(cipherSpec.str("iv"))),
        )
        cipher.updateAAD(headerBytes)
        val payload = try {
            cipher.doFinal(body)
        } catch (_: AEADBadTagException) {
            throw BackupException(BackupError.WRONG_PASSWORD_OR_TAMPERED, "wrong password or the file was changed")
        }
        val tables = try {
            Json.parseToJsonElement(payload.toString(Charsets.UTF_8)).jsonObject.mapValues { (_, rows) ->
                rows.jsonArray.map { r -> r.jsonObject.let { BackupRecord(it.str("id"), it.str("json")) } }
            }
        } catch (e: IllegalArgumentException) {
            throw BackupException(BackupError.CORRUPTED, "payload unreadable: ${e.message}")
        }
        val content = BackupContent(header.str("namespace"), schema, tables)
        val expected = header.getValue("counts").jsonObject.mapValues { it.value.jsonPrimitive.int }
        if (content.counts() != expected) throw BackupException(BackupError.CORRUPTED, "record counts do not match the header")
        return content
    }

    private fun parse(bytes: ByteArray): Triple<JsonObject, ByteArray, ByteArray> {
        if (bytes.size < MAGIC.size + 5 || !bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) {
            throw BackupException(BackupError.UNKNOWN_FORMAT, "not a .yoyobackup file")
        }
        val format = bytes[MAGIC.size].toInt()
        if (format != FORMAT_VERSION) throw BackupException(BackupError.UNSUPPORTED_FORMAT_VERSION, "format $format is not supported")
        val len = ByteBuffer.wrap(bytes, MAGIC.size + 1, 4).int
        val start = MAGIC.size + 5
        if (len <= 0 || start + len > bytes.size) throw BackupException(BackupError.CORRUPTED, "bad header length")
        val headerBytes = bytes.copyOfRange(start, start + len)
        val header = try {
            Json.parseToJsonElement(headerBytes.toString(Charsets.UTF_8)).jsonObject
        } catch (e: IllegalArgumentException) {
            throw BackupException(BackupError.CORRUPTED, "header unreadable: ${e.message}")
        }
        return Triple(header, headerBytes, bytes.copyOfRange(start + len, bytes.size))
    }

    private fun key(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, KEY_BITS)
        try {
            return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)
    private fun unb64(s: String) = Base64.getDecoder().decode(s)
    private fun JsonObject.str(k: String) = getValue(k).jsonPrimitive.content
}

/** Storage the restore runs against; the Room implementation lives in :core-data. */
interface BackupStore {
    fun read(namespace: String): Map<String, List<BackupRecord>>

    /** Replaces everything of [namespace] in one transaction; may throw, in which case nothing changed. */
    fun write(namespace: String, tables: Map<String, List<BackupRecord>>)
}

enum class RestoreMode { MERGE, REPLACE }

data class RestoreResult(val added: Int, val unchanged: Int, val conflictsKeptBoth: Int, val replaced: Boolean, val rebuildRequired: Boolean)

/**
 * Restore of PRD 30.4: merge de-duplicates by entity id and keeps both versions of a conflicting record;
 * replace needs an explicit second confirmation and takes a snapshot first. A failure rolls back to the
 * snapshot. Only the target namespace is touched; afterwards reminders, the search index, widgets and the
 * home aggregation must be rebuilt.
 */
class RestoreService(private val store: BackupStore) {
    fun restore(content: BackupContent, targetNamespace: String, mode: RestoreMode, replaceConfirmed: Boolean = false): RestoreResult {
        if (mode == RestoreMode.REPLACE) require(replaceConfirmed) { "replace needs a second confirmation" }
        val snapshot = store.read(targetNamespace)
        val (result, tables) = when (mode) {
            RestoreMode.REPLACE -> RestoreResult(content.tables.values.sumOf { it.size }, 0, 0, true, true) to content.tables
            RestoreMode.MERGE -> merge(snapshot, content.tables)
        }
        try {
            store.write(targetNamespace, tables)
        } catch (e: Exception) {
            store.write(targetNamespace, snapshot)
            throw e
        }
        return result
    }

    private fun merge(current: Map<String, List<BackupRecord>>, incoming: Map<String, List<BackupRecord>>): Pair<RestoreResult, Map<String, List<BackupRecord>>> {
        var added = 0
        var same = 0
        var conflicts = 0
        val out = current.mapValues { it.value.toMutableList() }.toMutableMap()
        for ((table, rows) in incoming) {
            val list = out.getOrPut(table) { mutableListOf() }
            val byId = list.associateBy { it.id }
            for (r in rows) {
                val existing = byId[r.id]
                when {
                    existing == null -> { list += r; added++ }
                    existing.json == r.json -> same++
                    else -> { list += r.copy(id = "${r.id}~restored"); conflicts++ }
                }
            }
        }
        return RestoreResult(added, same, conflicts, false, added + conflicts > 0) to out
    }
}
