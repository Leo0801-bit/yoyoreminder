package com.yoyo.reminder.core.data.ai

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.yoyo.reminder.core.data.BuildConfig
import com.yoyo.reminder.core.data.auth.CredentialStore
import com.yoyo.reminder.core.data.security.FieldCipher
import com.yoyo.reminder.core.domain.importing.edu.AiConfig
import com.yoyo.reminder.core.domain.importing.edu.EduSystem
import com.yoyo.reminder.core.domain.importing.edu.School
import com.yoyo.reminder.core.domain.importing.edu.SchoolCatalog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * AI 识别设置: the built-in service (default) or the user's own OpenAI-compatible service ([custom]).
 * [own] is what the user typed, kept while the built-in service is selected.
 */
data class AiSettings(val custom: Boolean, val own: AiConfig)

/** Last 教务 address and system the user opened, so the next semester's import is one tap. */
data class EduEntry(val url: String, val system: EduSystem, val schoolName: String = "")

/** Remote .ics / WebCal calendar subscription (e.g. Canvas, Blackboard, Moodle, Google Calendar). */
@Serializable
data class IcsSubscription(
    val id: String,
    val name: String,
    val url: String,
    val listId: String,
    val lastSyncedAt: Long = 0L,
    val lastAdded: Int = 0,
)

private val Context.importStore: DataStore<Preferences> by preferencesDataStore(name = "yoyo_import")

/**
 * Device settings of the timetable import pages. Not user data (not in backups). The API key is encrypted with
 * the Keystore field cipher (PRD 1.2: secrets never stored in plain text).
 */
class ImportConfigStore(
    context: Context,
    private val cipher: FieldCipher,
    private val credentials: CredentialStore,
) {
    private val appContext = context.applicationContext
    private val ds = appContext.importStore

    private object K {
        val aiBase = stringPreferencesKey("ai_base_url")
        val aiModel = stringPreferencesKey("ai_model")
        val aiKey = stringPreferencesKey("ai_key")
        val aiCustom = booleanPreferencesKey("ai_custom")
        val eduUrl = stringPreferencesKey("edu_url")
        val eduSystem = stringPreferencesKey("edu_system")
        val eduSchool = stringPreferencesKey("edu_school")
        val mySchools = stringPreferencesKey("my_schools")
        val timesSchool = stringPreferencesKey("times_school")
        val timesCampus = stringPreferencesKey("times_campus")
        val icsSubs = stringPreferencesKey("ics_subscriptions")
    }

    /** Encrypted remote .ics / webcal subscriptions (private feed tokens never sit in plain text). */
    val subscriptions: Flow<List<IcsSubscription>> =
        ds.data.map { p -> decodeSubs(p[K.icsSubs]) }

    suspend fun readSubscriptions(): List<IcsSubscription> = decodeSubs(ds.data.first()[K.icsSubs])

    suspend fun upsertSubscription(sub: IcsSubscription) {
        ds.edit { p ->
            val current = decodeSubs(p[K.icsSubs]).filterNot { it.id == sub.id || it.url.equals(sub.url, ignoreCase = true) }
            p[K.icsSubs] = cipher.encrypt(KEY_SCOPE, subJson.encodeToString(current + sub))
        }
    }

    suspend fun updateSubscriptionSync(id: String, syncedAtMillis: Long, added: Int) {
        ds.edit { p ->
            val updated = decodeSubs(p[K.icsSubs]).map { if (it.id == id) it.copy(lastSyncedAt = syncedAtMillis, lastAdded = added) else it }
            p[K.icsSubs] = cipher.encrypt(KEY_SCOPE, subJson.encodeToString(updated))
        }
    }

    suspend fun removeSubscription(id: String) {
        ds.edit { p ->
            val next = decodeSubs(p[K.icsSubs]).filterNot { it.id == id }
            p[K.icsSubs] = cipher.encrypt(KEY_SCOPE, subJson.encodeToString(next))
        }
    }

    private fun decodeSubs(encrypted: String?): List<IcsSubscription> {
        if (encrypted.isNullOrBlank()) return emptyList()
        val raw = runCatching { cipher.decrypt(KEY_SCOPE, encrypted) }.getOrNull() ?: return emptyList()
        return runCatching { subJson.decodeFromString<List<IcsSubscription>>(raw) }.getOrDefault(emptyList())
    }

    val edu: Flow<EduEntry> =
        ds.data.map { p ->
            EduEntry(p[K.eduUrl].orEmpty(), p[K.eduSystem]?.let(EduSystem::of) ?: EduSystem.AUTO, p[K.eduSchool].orEmpty())
        }

    /** The school (and campus) last used for 按学校匹配上课时间; falls back to the 教务导课 school. */
    val timesSchool: Flow<Pair<String, String>> =
        ds.data.map { p -> (p[K.timesSchool] ?: p[K.eduSchool]).orEmpty() to p[K.timesCampus].orEmpty() }

    suspend fun saveTimesSchool(
        school: String,
        campus: String,
    ) {
        ds.edit {
            it[K.timesSchool] = school.trim()
            it[K.timesCampus] = campus.trim()
        }
    }

    /** The bundled school list (assets/edu_schools.json) merged with the schools the user added. */
    val schools: Flow<List<School>> =
        ds.data.map { p -> SchoolCatalog.merge(bundled, SchoolCatalog.parse(p[K.mySchools].orEmpty(), custom = true)) }

    private val bundled: List<School> by lazy {
        runCatching { appContext.assets.open(SCHOOLS_ASSET).use { it.readBytes().toString(Charsets.UTF_8) } }
            .map(SchoolCatalog::parse)
            .getOrDefault(emptyList())
    }

    suspend fun saveSchool(school: School) {
        ds.edit { p ->
            val mine = SchoolCatalog.parse(p[K.mySchools].orEmpty(), custom = true)
            p[K.mySchools] = SchoolCatalog.toJson(SchoolCatalog.upsert(mine, school))
        }
    }

    suspend fun removeSchool(name: String) {
        ds.edit { p ->
            val mine = SchoolCatalog.parse(p[K.mySchools].orEmpty(), custom = true)
            p[K.mySchools] = SchoolCatalog.toJson(mine.filter { it.name != name })
        }
    }

    /**
     * The built-in service: our PocketBase AI proxy (pb_hooks/ai_proxy.pb.js). The provider key stays on the server,
     * so there is no key here — [AiConfig.serverKey] marks it as usable without one.
     */
    val builtinAi = AiConfig(BuildConfig.AI_BASE_URL, BuildConfig.AI_MODEL, "", effort = BUILTIN_EFFORT, serverKey = true)

    suspend fun aiSettings(): AiSettings {
        val p = ds.data.first()
        val own = AiConfig(p[K.aiBase].orEmpty(), p[K.aiModel].orEmpty(), p[K.aiKey]?.let { cipher.decrypt(KEY_SCOPE, it) }.orEmpty())
        return AiSettings(p[K.aiCustom] ?: false, own)
    }

    /**
     * The service recognition uses now: the user's own when selected, otherwise the built-in one.
     * The built-in service is proxied by our PocketBase, which requires a signed-in account — so the current
     * auth token rides along as the API key (it is a PocketBase token, not a provider key).
     */
    suspend fun ai(): AiConfig {
        val settings = aiSettings()
        if (settings.custom) return settings.own
        return builtinAi.copy(apiKey = credentials.read()?.token.orEmpty())
    }

    suspend fun saveAi(settings: AiSettings) {
        ds.edit {
            it[K.aiCustom] = settings.custom
            it[K.aiBase] = settings.own.baseUrl.trim()
            it[K.aiModel] = settings.own.model.trim()
            it[K.aiKey] = cipher.encrypt(KEY_SCOPE, settings.own.apiKey.trim())
        }
    }

    suspend fun saveEdu(entry: EduEntry) {
        ds.edit {
            it[K.eduUrl] = entry.url
            it[K.eduSystem] = entry.system.id
            it[K.eduSchool] = entry.schoolName
        }
    }

    private companion object {
        /** Keystore alias scope of the key; device-wide, not tied to an account namespace. */
        const val KEY_SCOPE = "device.ai"
        const val SCHOOLS_ASSET = "edu_schools.json"

        /** deepseek-flash reasons before answering; "low" keeps recognition to seconds instead of minutes. */
        const val BUILTIN_EFFORT = "low"
        val subJson = Json { ignoreUnknownKeys = true }
    }
}
