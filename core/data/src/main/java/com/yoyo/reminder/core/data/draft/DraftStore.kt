package com.yoyo.reminder.core.data.draft

import com.yoyo.reminder.core.data.db.DraftEntity
import com.yoyo.reminder.core.data.db.YoyoDatabase
import com.yoyo.reminder.core.data.security.FieldCipher
import com.yoyo.reminder.core.model.time.TimeProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Unsaved form content per namespace (R33): editors save a draft within 300 ms of each change and restore it
 * after process death. Payloads are encrypted like other reminder text (R31.6).
 */
class DraftStore(
    private val db: YoyoDatabase,
    private val cipher: FieldCipher,
    private val time: TimeProvider,
    private val io: CoroutineDispatcher,
) {
    suspend fun save(namespace: String, form: String, payload: String) = withContext(io) {
        db.drafts().upsert(DraftEntity(namespace, form, cipher.encrypt(namespace, payload), time.now().toEpochMilli()))
    }

    suspend fun load(namespace: String, form: String): String? = withContext(io) {
        db.drafts().get(namespace, form)?.let { cipher.decrypt(namespace, it.payloadEnc) }?.takeIf { it.isNotEmpty() }
    }

    suspend fun clear(namespace: String, form: String) = withContext(io) { db.drafts().delete(namespace, form) }

    companion object {
        const val DEBOUNCE_MS = 300L
        const val FORM_EVENT_EDIT = "event_edit"
        const val FORM_QUICK_CREATE = "quick_create"
        const val FORM_COURSE_EDIT = "course_edit"
        const val FORM_IMPORT_PREVIEW = "import_preview"
    }
}
