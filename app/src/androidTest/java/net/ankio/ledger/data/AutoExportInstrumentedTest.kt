package net.ankio.ledger.data

import android.content.Intent
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.ankio.ledger.LedgerApp
import net.ankio.ledger.core.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** End-to-end verification of the opt-in local automatic CSV export API. */
@RunWith(AndroidJUnit4::class)
class AutoExportInstrumentedTest {
    private lateinit var app: LedgerApp
    private lateinit var manager: AutoExportManager
    private lateinit var initial: String
    private var recordId: Long = 0L

    @Before fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        manager = app.autoExport
        initial = manager.status().toString()
        manager.configure("enabled", "0")
        manager.configure("externalEnabled", "0")
        manager.configure("schedule", "none")
        val at = System.currentTimeMillis()
        val record = app.store.saveEdited(LedgerRecord(
            capture = Capture(Source.MANUAL, "auto-export-test", "", at),
            bill = ParsedBill(54321, Direction.EXPENSE, "自动导出验证", "餐饮", at, null, true, "", true),
            state = RecordState.POSTED,
        ))
        recordId = record.id
    }

    @After fun tearDown() {
        if (recordId != 0L) {
            runCatching { app.store.delete(recordId) }
            app.changed()
        }
        cleanAutoExports()
        val saved = org.json.JSONObject(initial)
        manager.configure("enabled", if (saved.optBoolean("enabled")) "1" else "0")
        manager.configure("externalEnabled", if (saved.optBoolean("externalEnabled")) "1" else "0")
        manager.configure("format", saved.optString("format", "general"))
        manager.configure("schedule", saved.optString("schedule", "none"))
        manager.configure("retention", saved.optInt("retention", AutoExportSpec.DEFAULT_RETENTION).toString())
    }

    @Test fun disabledByDefaultDeniesEveryTrigger() {
        assertEquals(false, manager.status().getBoolean("enabled"))
        assertEquals(false, manager.status().getBoolean("externalEnabled"))
        for (trigger in AutoExportSpec.Trigger.entries) {
            val result = manager.export(trigger = trigger)
            assertFalse(trigger.key, result.ok)
        }
        assertTrue(automaticFiles().isEmpty())
    }

    @Test fun externalTriggerRequiresBothSwitchesAndValidFormat() {
        val denied = manager.export("general", AutoExportSpec.Trigger.EXTERNAL)
        assertFalse(denied.ok)

        assertTrue(manager.configure("enabled", "1").getBoolean("ok"))
        assertFalse(manager.export("general", AutoExportSpec.Trigger.EXTERNAL).ok)

        assertTrue(manager.configure("externalEnabled", "1").getBoolean("ok"))
        assertFalse(manager.export("unknown", AutoExportSpec.Trigger.EXTERNAL).ok)
        val result = manager.export("qianji", AutoExportSpec.Trigger.EXTERNAL)
        assertTrue(result.ok)
        assertTrue(result.rows > 0)
        assertTrue(result.file.orEmpty().startsWith(AutoExportSpec.NAME_PREFIX))
        assertTrue(readDownload(result.file.orEmpty()).contains("二级分类"))
    }

    @Test fun allFourFormatsExportAndStatusTracksSuccess() {
        assertTrue(manager.configure("enabled", "1").getBoolean("ok"))
        val expectedHeaders = mapOf(
            "general" to "\"时间\",\"分类\"",
            "qianji" to "\"时间\",\"分类\",\"二级分类\"",
            "alipay" to "\"交易时间\",\"交易分类\"",
            "wechat" to "\"交易时间\",\"交易类型\"",
        )
        for ((format, header) in expectedHeaders) {
            val result = manager.export(format, AutoExportSpec.Trigger.INTERNAL)
            assertTrue(format, result.ok)
            val csv = readDownload(result.file.orEmpty())
            assertTrue(format, csv.startsWith("\uFEFF$header"))
            assertTrue(format, csv.contains("自动导出验证"))
        }
        val status = manager.status()
        assertEquals("wechat", status.getString("format"))
        assertTrue(status.getLong("lastSuccessAt") > 0)
        assertTrue(status.getInt("lastRows") > 0)
    }

    @Test fun explicitBroadcastAndReadOnlyStatusProviderWork() {
        assertTrue(manager.configure("enabled", "1").getBoolean("ok"))
        assertTrue(manager.configure("externalEnabled", "1").getBoolean("ok"))
        val before = manager.status().getLong("lastSuccessAt")
        app.sendBroadcast(Intent(AutoExportSpec.ACTION_EXPORT).setPackage(app.packageName)
            .setClass(app, AutoExportReceiver::class.java).putExtra(AutoExportSpec.EXTRA_FORMAT, "general"))
        val deadline = System.currentTimeMillis() + 10_000
        while (manager.status().getLong("lastSuccessAt") <= before && System.currentTimeMillis() < deadline) {
            Thread.sleep(100)
        }
        assertTrue(manager.status().getLong("lastSuccessAt") > before)

        val uri = android.net.Uri.parse("content://${AutoExportSpec.AUTHORITY}/status")
        app.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.getInt(cursor.getColumnIndexOrThrow("enabled")))
            assertEquals(1, cursor.getInt(cursor.getColumnIndexOrThrow("external_enabled")))
        } ?: fail("状态查询应返回单行")

        manager.configure("enabled", "0")
        app.contentResolver.query(uri, arrayOf("last_file", "last_error"), null, null, null)?.use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("", cursor.getString(0))
            assertEquals("", cursor.getString(1))
        } ?: fail("关闭后状态查询仍应可用")
    }

    @Test fun retentionKeepsOnlyNewestAutomaticFiles() {
        assertTrue(manager.configure("enabled", "1").getBoolean("ok"))
        assertTrue(manager.configure("retention", "2").getBoolean("ok"))
        repeat(4) { assertTrue(manager.export(trigger = AutoExportSpec.Trigger.INTERNAL).ok) }
        assertEquals(2, automaticFiles().size)
        assertTrue(automaticFiles().all { it.startsWith(AutoExportSpec.NAME_PREFIX) && it.endsWith(".csv") })
    }

    private fun automaticFiles(): List<String> {
        val names = ArrayList<String>()
        app.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
            arrayOf("${AutoExportSpec.DIRECTORY}/", "${AutoExportSpec.NAME_PREFIX}%"),
            null,
        )?.use { cursor ->
            val column = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            while (cursor.moveToNext()) names += cursor.getString(column)
        }
        return names
    }

    private fun cleanAutoExports() {
        app.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
            arrayOf("${AutoExportSpec.DIRECTORY}/", "${AutoExportSpec.NAME_PREFIX}%"),
            null,
        )?.use { cursor ->
            val column = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val ids = ArrayList<Long>()
            while (cursor.moveToNext()) ids += cursor.getLong(column)
            ids.forEach { id ->
                runCatching {
                    app.contentResolver.delete(MediaStore.Downloads.EXTERNAL_CONTENT_URI.buildUpon().appendPath(id.toString()).build(), null, null)
                }
            }
        }
    }

    private fun readDownload(name: String): String {
        app.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf("${AutoExportSpec.DIRECTORY}/", name),
            null,
        )?.use { cursor ->
            assertTrue("未找到导出文件 $name", cursor.moveToFirst())
            val uri = MediaStore.Downloads.EXTERNAL_CONTENT_URI.buildUpon()
                .appendPath(cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)).toString()).build()
            return app.contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
        }
        fail("未找到导出文件 $name")
        return ""
    }
}
