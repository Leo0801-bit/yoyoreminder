package com.yoyo.reminder.core.data

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import com.yoyo.reminder.core.data.db.Migrations
import com.yoyo.reminder.core.data.db.YoyoDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Migration gate (PRD 1.5, R27.1). Every exported schema version must open, and every step from one version to
 * the next must have a hand-written migration that Room validates against the exported schema. Version 1 is the
 * baseline; when version 2 is added this test walks 1 -> 2 automatically.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), YoyoDatabase::class.java)

    @Test
    fun everyVersionStepHasAValidatedMigration() {
        val name = "migration-test.db"
        helper.createDatabase(name, 1).apply {
            execSQL("INSERT INTO lists (namespace, id, name, color, type, sortOrder, createdAt, updatedAt, version, deleted) VALUES ('local','inbox','收件箱',0,'INBOX',0,0,0,1,0)")
            close()
        }
        for (target in 2..YoyoDatabase.VERSION) {
            val steps = Migrations.ALL.filter { it.startVersion == target - 1 && it.endVersion == target }
            assertEquals("exactly one migration ${target - 1} -> $target", 1, steps.size)
            helper.runMigrationsAndValidate(name, target, true, *steps.toTypedArray()).close()
        }
        val db = helper.runMigrationsAndValidate(name, YoyoDatabase.VERSION, true, *Migrations.ALL)
        db.query("SELECT name FROM lists WHERE id = 'inbox'").use { c ->
            assertTrue("data survives every migration", c.moveToFirst())
            assertEquals("收件箱", c.getString(0))
        }
        db.close()
    }
}
