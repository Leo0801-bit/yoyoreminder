package com.yoyo.reminder.core.data.ai

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.yoyo.reminder.core.data.BuildConfig
import com.yoyo.reminder.core.data.security.FieldCipher
import com.yoyo.reminder.core.domain.importing.edu.AiConfig
import com.yoyo.reminder.core.domain.importing.edu.EduSystem
import com.yoyo.reminder.core.domain.importing.edu.School
import com.yoyo.reminder.core.domain.importing.edu.SchoolCatalog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * AI 识别设置: the built-in service (default) or the user's own OpenAI-compatible service ([custom]).
 * [own] is what the user typed, kept while the built-in service is selected.
 */
data class AiSettings(val custom: Boolean, val own: AiConfig)

/** Last 教务 address and system the user opened, so the next semester's import is one tap. */
data class EduEntry(val url: String, val system: EduSystem, val schoolName: String = "")

private val Context.importStore: DataStore<Preferences> by preferencesDataStore(name = "yoyo_import")

/**
 * Device settings of the timetable import pages. Not user data (not in backups). The API key is encrypted with
 * the Keystore field cipher (PRD 1.2: secrets never stored in plain text).
 */
class ImportConfigStore(context: Context, private val cipher: FieldCipher) {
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

    /** The built-in DeepSeek service; [AiConfig.complete] is false when the build carried no key. */
    val builtinAi = AiConfig(BuildConfig.AI_BASE_URL, BuildConfig.AI_MODEL, BuildConfig.AI_API_KEY, effort = BUILTIN_EFFORT)

    suspend fun aiSettings(): AiSettings {
        val p = ds.data.first()
        val own = AiConfig(p[K.aiBase].orEmpty(), p[K.aiModel].orEmpty(), p[K.aiKey]?.let { cipher.decrypt(KEY_SCOPE, it) }.orEmpty())
        return AiSettings(p[K.aiCustom] ?: false, own)
    }

    /** The service recognition uses now: the user's own when selected, otherwise the built-in one. */
    suspend fun ai(): AiConfig = aiSettings().let { if (it.custom) it.own else builtinAi }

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
    }
}
