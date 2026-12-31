package com.sahl.tasks

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TaskImageAttachmentsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun imageNamesValidationRejectsTraversalAndKeepsSafeNames() {
        assertTrue(ImageNames.isSafe("550e8400-e29b-41d4-a716-446655440000.jpg"))
        assertTrue(ImageNames.isSafe("photo_1.jpeg"))
        assertFalse(ImageNames.isSafe(""))
        assertFalse(ImageNames.isSafe("../secret.jpg"))
        assertFalse(ImageNames.isSafe("dir/file.jpg"))
        assertFalse(ImageNames.isSafe("dir\\file.jpg"))
        assertFalse(ImageNames.isSafe(".hidden"))

        val sanitized = ImageNames.sanitize(listOf("a.jpg", "../b.jpg", "a.jpg", " c.png ", "bad/name.jpg"))
        assertEquals(listOf("a.jpg", "c.png"), sanitized)
    }

    @Test
    fun taskDbUpgradesFromV10ToV11AndRoundTripsImagePaths() {
        val dbFile = context.getDatabasePath("upgrade_images_test.db")
        dbFile.parentFile?.mkdirs()
        dbFile.delete()

        val raw = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        raw.execSQL("""CREATE TABLE lists (id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL,
            color_hex TEXT NOT NULL, sort_order INTEGER NOT NULL, updated_at INTEGER NOT NULL, deleted_at INTEGER NOT NULL)""")
        raw.execSQL("""CREATE TABLE tasks (id TEXT PRIMARY KEY NOT NULL, list_id TEXT, title TEXT NOT NULL,
            notes TEXT NOT NULL DEFAULT '', due_date_epoch_day INTEGER, due_time_min INTEGER,
            priority INTEGER NOT NULL DEFAULT 0, is_completed INTEGER NOT NULL DEFAULT 0,
            completed_at INTEGER NOT NULL DEFAULT 0, sort_order INTEGER NOT NULL DEFAULT 0,
            tags_csv TEXT NOT NULL DEFAULT '', created_at INTEGER NOT NULL DEFAULT 0,
            updated_at INTEGER NOT NULL DEFAULT 0, deleted_at INTEGER NOT NULL DEFAULT 0,
            trashed_at INTEGER NOT NULL DEFAULT 0, reminder_offset_min INTEGER NOT NULL DEFAULT -1,
            recurrence_rule TEXT NOT NULL DEFAULT '', prayer_anchor TEXT NOT NULL DEFAULT '',
            extra_reminders_json TEXT NOT NULL DEFAULT '[]', is_pinned_notification INTEGER NOT NULL DEFAULT 0,
            constant_alert_interval_min INTEGER NOT NULL DEFAULT 0, is_pinned_to_top INTEGER NOT NULL DEFAULT 0,
            focus_minutes INTEGER NOT NULL DEFAULT 0, sync_id TEXT NOT NULL DEFAULT '', deleted INTEGER NOT NULL DEFAULT 0)""")
        raw.execSQL("""CREATE TABLE checklist_items (id TEXT PRIMARY KEY NOT NULL, task_id TEXT NOT NULL,
            text TEXT NOT NULL DEFAULT '', is_done INTEGER NOT NULL DEFAULT 0,
            sort_order INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL DEFAULT 0, deleted_at INTEGER NOT NULL DEFAULT 0)""")
        raw.execSQL("""CREATE TABLE habits (id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, notes TEXT NOT NULL,
            frequency_type TEXT NOT NULL, weekdays_csv TEXT NOT NULL, weekly_target INTEGER NOT NULL,
            goal_type TEXT NOT NULL, target_count INTEGER NOT NULL, unit_label TEXT NOT NULL, color_hex TEXT NOT NULL,
            reminder_time_min INTEGER, prayer_anchor TEXT NOT NULL, is_archived INTEGER NOT NULL,
            sort_order INTEGER NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, deleted_at INTEGER NOT NULL,
            extra_reminder_times_json TEXT NOT NULL DEFAULT '[]', prompt_note_on_check_in INTEGER NOT NULL DEFAULT 0,
            sync_id TEXT NOT NULL DEFAULT '', deleted INTEGER NOT NULL DEFAULT 0)""")
        raw.execSQL("""CREATE TABLE habit_logs (id TEXT PRIMARY KEY NOT NULL, habit_id TEXT NOT NULL,
            epoch_day INTEGER NOT NULL, value INTEGER NOT NULL, note TEXT NOT NULL DEFAULT '',
            updated_at INTEGER NOT NULL, deleted_at INTEGER NOT NULL, deleted INTEGER NOT NULL DEFAULT 0)""")
        raw.execSQL("INSERT INTO tasks (id, title, sync_id) VALUES ('t-old', 'Existing task', 't-old')")
        raw.version = 10
        raw.close()

        val helper = TaskDb(context) { }
        // Point helper at the upgraded v10 DB by using onUpgrade directly on the opened file
        val upgraded = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        helper.onUpgrade(upgraded, 10, TaskDb.VERSION)
        val cols = upgraded.rawQuery("PRAGMA table_info(tasks)", null).use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(1)) }
        }
        assertTrue("image_paths_json column missing after v10->v11 upgrade", "image_paths_json" in cols)
        upgraded.close()
        helper.close()
        dbFile.delete()

        // Verify round-trip via fresh TaskDb
        val freshDb = TaskDb(context) { }
        val task = Task(id = "t-img-1", title = "With images", imagePaths = listOf("one.jpg", "two.jpg"), updatedAt = 100L)
        freshDb.upsert(task)
        val loaded = freshDb.task("t-img-1")
        assertEquals(listOf("one.jpg", "two.jpg"), loaded?.imagePaths)
        freshDb.close()
    }

    @Test
    fun folderSyncAndBackupPreserveImagePathsAndStayBackwardCompatible() {
        val t = Task(id = "t1", title = "Receipt", imagePaths = listOf("img1.jpg", "img2.jpg"), updatedAt = 500L)
        val snap = Snapshot(deviceId = "dev1", exportedAt = 500L, lists = emptyList(), tasks = listOf(t), checklistItems = emptyList())

        val json = TasksBackup.export(snap)
        val parsed = TasksBackup.parse(json)
        assertEquals(listOf("img1.jpg", "img2.jpg"), parsed.tasks.single().imagePaths)

        // Legacy snapshot without imagePaths field must load with emptyList()
        val legacyObj = JSONObject(json)
        legacyObj.getJSONArray("tasks").getJSONObject(0).remove("imagePaths")
        val legacyParsed = TasksBackup.parse(legacyObj.toString())
        assertEquals(emptyList<String>(), legacyParsed.tasks.single().imagePaths)
    }

    @Test
    fun cloudSyncMergePreservesLocalImagePathsWhenRemoteOmitsThem() {
        val local = Task(id = "t1", title = "Old title", imagePaths = listOf("keep.jpg"), updatedAt = 100L)
        val remote = CloudSyncEngine.RemoteTask(id = "t1", title = "New web title", updatedAt = 200L, imagePaths = null)
        val plan = CloudSyncEngine.merge(
            localLists = emptyList(),
            localTasks = listOf(local),
            localHabits = emptyList(),
            localHabitLogs = emptyList(),
            remoteTasks = listOf(remote),
            pushAllLocal = false,
        )
        val merged = plan.tasksToSaveLocally.single()
        assertEquals("New web title", merged.title)
        assertEquals(listOf("keep.jpg"), merged.imagePaths)
    }

    @Test
    fun deleteUnreferencedRemovesOnlyOrphanFiles() {
        val dir = TaskImages.dir(context)
        val keep = File(dir, "keep.jpg").apply { writeText("keep") }
        val orphan = File(dir, "orphan.jpg").apply { writeText("orphan") }
        try {
            TaskImages.deleteUnreferenced(context, listOf("keep.jpg", "orphan.jpg"), setOf("keep.jpg"))
            assertTrue(keep.exists())
            assertFalse(orphan.exists())
        } finally {
            keep.delete()
            orphan.delete()
        }
    }

    private fun writeSampleImage(file: File, format: Bitmap.CompressFormat, width: Int = 64, height: Int = 48) {
        file.parentFile?.mkdirs()
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.rgb(40, 120, 200))
        try {
            FileOutputStream(file).use { out ->
                assertTrue(bmp.compress(format, 90, out))
            }
        } finally {
            bmp.recycle()
        }
    }

    @Test
    fun importFromUriImportsPngAndJpegIntoInternalStorage() {
        for (format in listOf(Bitmap.CompressFormat.PNG, Bitmap.CompressFormat.JPEG)) {
            val ext = if (format == Bitmap.CompressFormat.PNG) "png" else "jpg"
            val srcFile = File(context.cacheDir, "sample_import.$ext")
            writeSampleImage(srcFile, format)
            var importedName: String? = null
            try {
                importedName = TaskImages.importFromUri(context, Uri.fromFile(srcFile))
                assertNotNull("importFromUri returned null for $ext", importedName)
                val outFile = TaskImages.fileFor(context, importedName!!)
                assertNotNull(outFile)
                assertTrue(outFile!!.isFile && outFile.length() > 0L)
                assertTrue(importedName.endsWith(".jpg"))
                val decoded = BitmapFactory.decodeFile(outFile.absolutePath)
                assertNotNull(decoded)
                decoded?.recycle()
            } finally {
                srcFile.delete()
                importedName?.let { TaskImages.fileFor(context, it)?.delete() }
            }
        }
    }

    @Test
    fun importFromFileAndImportAndDeleteTempWork() {
        val src = File(context.cacheDir, "import_direct.png")
        writeSampleImage(src, Bitmap.CompressFormat.PNG, 80, 60)
        var importedFromFile: String? = null
        var importedFromTemp: String? = null
        try {
            importedFromFile = TaskImages.importFromFile(context, src)
            assertNotNull(importedFromFile)
            assertTrue(src.exists())
            assertTrue(TaskImages.exists(context, importedFromFile!!))

            val temp = File(TaskImages.cameraTempDir(context), "capture_test.jpg")
            writeSampleImage(temp, Bitmap.CompressFormat.JPEG, 64, 64)
            importedFromTemp = TaskImages.importAndDeleteTemp(context, temp)
            assertNotNull(importedFromTemp)
            assertFalse("Temp file must be deleted after import", temp.exists())
            assertTrue(TaskImages.exists(context, importedFromTemp!!))
        } finally {
            src.delete()
            importedFromFile?.let { TaskImages.fileFor(context, it)?.delete() }
            importedFromTemp?.let { TaskImages.fileFor(context, it)?.delete() }
        }
    }

    @Test
    fun taskImageProviderSupportsQueryAndEnforcesAccessModes() {
        val authority = "${context.packageName}${TaskImages.PROVIDER_SUFFIX}"
        val info = ProviderInfo().apply {
            this.authority = authority
            exported = false
            grantUriPermissions = true
        }
        val controller = Robolectric.buildContentProvider(TaskImageProvider::class.java).create(info)
        val provider = controller.get()

        val tmpName = "provider_test.jpg"
        val tmpUri = Uri.parse("content://$authority/tmp/$tmpName")
        val tmpFile = File(TaskImages.cameraTempDir(context), tmpName)
        val imgName = "provider_img.jpg"
        val imgUri = Uri.parse("content://$authority/img/$imgName")
        val imgFile = TaskImages.fileFor(context, imgName)!!

        try {
            // Write via "w" and overwrite via "wt"
            provider.openFile(tmpUri, "w").use { pfd ->
                FileOutputStream(pfd.fileDescriptor).use { it.write("hello".toByteArray()) }
            }
            provider.openFile(tmpUri, "wt").use { pfd ->
                FileOutputStream(pfd.fileDescriptor).use { it.write("world!".toByteArray()) }
            }
            // Read back via "r"
            provider.openFile(tmpUri, "r").use { pfd ->
                val text = java.io.FileInputStream(pfd.fileDescriptor).use { it.readBytes().decodeToString() }
                assertEquals("world!", text)
            }
            // Query /tmp/ returns DISPLAY_NAME and SIZE
            provider.query(tmpUri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)!!.use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(tmpName, c.getString(0))
                assertEquals(6L, c.getLong(1))
            }

            // /img/ allows "r", rejects "w", and returns DISPLAY_NAME and SIZE
            imgFile.writeBytes("imgdata".toByteArray())
            provider.openFile(imgUri, "r").use { pfd ->
                val text = java.io.FileInputStream(pfd.fileDescriptor).use { it.readBytes().decodeToString() }
                assertEquals("imgdata", text)
            }
            provider.query(imgUri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)!!.use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(imgName, c.getString(0))
                assertEquals(7L, c.getLong(1))
            }
            try {
                provider.openFile(imgUri, "w").close()
                fail("Expected SecurityException when opening /img/ for write")
            } catch (_: SecurityException) {
                // Expected.
            }
        } finally {
            tmpFile.delete()
            imgFile.delete()
        }
    }

    @Test
    fun launchCameraTriesSahlCameraFirstWithExtraOutputAndGrantFlags() {
        val launched = mutableListOf<Pair<Intent, Int>>()
        val granted = mutableListOf<Triple<String, Uri, Int>>()
        val activity = object : Activity() {
            override fun grantUriPermission(toPackage: String?, uri: Uri?, modeFlags: Int) {
                if (toPackage != null && uri != null) granted.add(Triple(toPackage, uri, modeFlags))
            }

            @Deprecated("Deprecated in Java")
            override fun startActivityForResult(intent: Intent, requestCode: Int) {
                launched.add(intent to requestCode)
            }
        }
        val baseField = android.content.ContextWrapper::class.java.getDeclaredField("mBase")
        baseField.isAccessible = true
        baseField.set(activity, context)

        val file = TaskImages.launchCamera(activity, 42)
        try {
            assertNotNull(file)
            assertEquals(1, launched.size)
            val (intent, reqCode) = launched.single()
            assertEquals(42, reqCode)
            assertEquals(MediaStore.ACTION_IMAGE_CAPTURE, intent.action)
            assertEquals(TaskImages.SAHL_CAMERA_PACKAGE, intent.`package`)
            val expectedFlags = Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION
            assertEquals(expectedFlags, intent.flags and expectedFlags)
            @Suppress("DEPRECATION")
            val outputUri = intent.getParcelableExtra<Uri>(MediaStore.EXTRA_OUTPUT)
            assertNotNull(outputUri)
            assertEquals(outputUri, intent.clipData?.getItemAt(0)?.uri)
            assertEquals(1, granted.size)
            assertEquals(TaskImages.SAHL_CAMERA_PACKAGE, granted.single().first)
            assertEquals(outputUri, granted.single().second)
            assertEquals(expectedFlags, granted.single().third and expectedFlags)
        } finally {
            file?.delete()
        }
    }

    @Test
    fun launchCameraFallsBackToImplicitIntentWhenSahlCameraMissing() {
        val launched = mutableListOf<Intent>()
        val activity = object : Activity() {
            override fun grantUriPermission(toPackage: String?, uri: Uri?, modeFlags: Int) {}

            @Deprecated("Deprecated in Java")
            override fun startActivityForResult(intent: Intent, requestCode: Int) {
                launched.add(intent)
                if (intent.`package` == TaskImages.SAHL_CAMERA_PACKAGE) {
                    throw ActivityNotFoundException("SahlCamera not installed")
                }
            }
        }
        val baseField = android.content.ContextWrapper::class.java.getDeclaredField("mBase")
        baseField.isAccessible = true
        baseField.set(activity, context)

        val file = TaskImages.launchCamera(activity, 77)
        try {
            assertNotNull(file)
            assertEquals(2, launched.size)
            assertEquals(TaskImages.SAHL_CAMERA_PACKAGE, launched[0].`package`)
            assertEquals(null, launched[1].`package`)
            assertEquals(MediaStore.ACTION_IMAGE_CAPTURE, launched[1].action)
            val expectedFlags = Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION
            assertEquals(expectedFlags, launched[1].flags and expectedFlags)
            @Suppress("DEPRECATION")
            val firstUri = launched[0].getParcelableExtra<Uri>(MediaStore.EXTRA_OUTPUT)
            @Suppress("DEPRECATION")
            val fallbackUri = launched[1].getParcelableExtra<Uri>(MediaStore.EXTRA_OUTPUT)
            assertNotNull(firstUri)
            assertEquals(firstUri, fallbackUri)
        } finally {
            file?.delete()
        }
    }
}
