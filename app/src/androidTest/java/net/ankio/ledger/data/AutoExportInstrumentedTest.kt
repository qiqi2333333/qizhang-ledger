package net.ankio.ledger.data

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

/** End-to-end verification of the opt-in local automatic CSV export API. */
@RunWith(AndroidJUnit4::class)
class AutoExportInstrumentedTest {
    private lateinit var app: LedgerApp
    private lateinit var manager: AutoExportManager
    private var sample = emptyList<LedgerRecord>()

    @Before fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        val at = System.currentTimeMillis()
        sample = listOf(LedgerRecord(
            capture = Capture(Source.MANUAL, "auto-export-test", "", at),
            bill = ParsedBill(54321, Direction.EXPENSE, "自动导出验证", "餐饮", at, null, true, "", true),
            state = RecordState.POSTED,
        ))
        // Inject synthetic rows and a unique MediaStore directory. No production DB or alarms.
        manager = isolatedManager()
    }

    private fun isolatedManager(): AutoExportManager {
        val id = java.util.UUID.randomUUID().toString()
        return AutoExportManager(
            app, "qizhang.auto_export.test.$id", "柒账/自动导出测试/$id",
            rows = { sample }, alarmService = { null }, reportFailure = {},
        )
    }

    @After fun tearDown() {
        if (!::manager.isInitialized) return
        check(manager.subdir.startsWith("柒账/自动导出测试/"))
        cleanAutoExports()
        app.deleteSharedPreferences(manager.prefName)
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
        assertFalse(manager.configure("externalEnabled", "1").getBoolean("ok"))
        assertFalse(manager.config().enabled)
        val id = "89".repeat(16)
        val denied = manager.export("general", AutoExportSpec.Trigger.EXTERNAL, id)
        assertFalse(denied.ok)

        assertTrue(manager.configure("enabled", "1").getBoolean("ok"))
        assertFalse(manager.export("general", AutoExportSpec.Trigger.EXTERNAL, id).ok)

        assertTrue(manager.configure("externalEnabled", "1").getBoolean("ok"))
        assertFalse(manager.export("unknown", AutoExportSpec.Trigger.EXTERNAL, id).ok)
        val result = manager.export("qianji", AutoExportSpec.Trigger.EXTERNAL, id)
        assertTrue(result.ok)
        assertTrue(result.rows > 0)
        assertTrue(result.file.orEmpty().startsWith(AutoExportSpec.NAME_PREFIX))
        assertTrue(readDownload(result.file.orEmpty()).contains("二级分类"))
    }

    @Test fun missingAndInvalidIdsLeaveTheReceiptAndFilesUntouched() {
        manager.configure("enabled", "1")
        manager.configure("externalEnabled", "1")
        assertTrue(manager.export("general", AutoExportSpec.Trigger.EXTERNAL, "AB".repeat(16)).ok)
        val before = AutoExportStatusProvider.statusValues(manager.externalStatus())
        val files = automaticFiles()
        for (invalid in listOf("", " ", "1".repeat(31), "0".repeat(33), "z".repeat(32))) {
            assertFalse(manager.export("general", AutoExportSpec.Trigger.EXTERNAL, invalid).ok)
            assertEquals(before, AutoExportStatusProvider.statusValues(manager.externalStatus()))
            assertEquals(files, automaticFiles())
        }
    }

    @Test fun legacyFlagIsClearedWithoutChangingCurrentAuthorization() {
        val prefs = app.getSharedPreferences(manager.prefName, 0)
        for (allowed in listOf(false, true)) {
            prefs.edit().putBoolean("enabled", true).putBoolean("external_enabled", allowed)
                .putBoolean("externalEnabled", !allowed).apply()
            val reopened = AutoExportManager(app, manager.prefName, manager.subdir, { sample }, { null }, {})
            assertFalse(prefs.contains("externalEnabled"))
            assertEquals(allowed, reopened.config().externalEnabled)
        }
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
        assertEquals("general", status.getString("format"))
        assertEquals("wechat", status.getString("lastFormat"))
        assertTrue(status.getLong("lastSuccessAt") > 0)
        assertTrue(status.getInt("lastRows") > 0)
    }

    @Test fun authorizedRequestAndReadOnlyMetadataAreScoped() {
        manager.configure("enabled", "1")
        manager.configure("externalEnabled", "1")
        val id = "a1".repeat(16)
        assertTrue(manager.export("general", AutoExportSpec.Trigger.EXTERNAL, id).ok)
        val status = AutoExportStatusProvider.statusValues(manager.externalStatus())
        assertEquals(id, status["request_id"])
        assertEquals(1, status["external_enabled"])
        assertEquals(64, status["last_sha256"].toString().length)
        assertTrue(AutoExportStatusProvider.isStatus(android.net.Uri.parse("content://${AutoExportSpec.AUTHORITY}/status")))
        assertFalse(AutoExportStatusProvider.isStatus(android.net.Uri.parse("content://${AutoExportSpec.AUTHORITY}/status/other")))
        for (switch in listOf("externalEnabled", "enabled")) {
            manager.configure(switch, "0")
            val hidden = AutoExportStatusProvider.statusValues(manager.externalStatus())
            for (key in listOf("last_file", "last_error", "last_sha256", "request_id")) assertEquals("", hidden[key])
            assertEquals(0, hidden["last_rows"])
            assertFalse(manager.export("general", AutoExportSpec.Trigger.EXTERNAL, id).ok)
        }
        manager.configure("enabled", "1")
        assertFalse(manager.config().externalEnabled)
    }

    @Test fun localExportsDoNotReplaceTheDesktopReceiptAndRevocationErasesIt() {
        manager.configure("enabled", "1")
        manager.configure("externalEnabled", "1")
        manager.configure("schedule", "daily")
        val id = "7a".repeat(16)
        val sent = manager.export("general", AutoExportSpec.Trigger.EXTERNAL, id)
        assertTrue(sent.ok)
        val receipt = AutoExportStatusProvider.statusValues(manager.externalStatus())
        assertTrue(manager.export("wechat").ok)
        assertTrue(manager.export("qianji", AutoExportSpec.Trigger.SCHEDULE).ok)
        assertEquals("qianji", manager.status().getString("lastFormat"))
        assertEquals(receipt, AutoExportStatusProvider.statusValues(manager.externalStatus()))
        assertEquals(sent.file, receipt["last_file"])
        assertEquals(id, receipt["request_id"])
        manager.configure("externalEnabled", "0")
        manager.configure("externalEnabled", "1")
        val cleared = AutoExportStatusProvider.statusValues(manager.externalStatus())
        assertEquals("", cleared["request_id"])
        assertEquals("", cleared["last_file"])
        assertEquals("", cleared["last_sha256"])
        assertEquals(0, cleared["last_rows"])
    }

    @Test fun failedExternalRequestNeverReusesAPreviousFile() {
        manager.configure("enabled", "1")
        manager.configure("externalEnabled", "1")
        assertTrue(manager.export("general", AutoExportSpec.Trigger.EXTERNAL, "ab".repeat(16)).ok)
        val first = sample.first()
        sample = listOf(first.copy(bill = first.bill.copy(amountCents = null)))
        val next = "cd".repeat(16)
        assertFalse(manager.export("general", AutoExportSpec.Trigger.EXTERNAL, next).ok)
        val reply = AutoExportStatusProvider.statusValues(manager.externalStatus())
        assertEquals(next, reply["request_id"])
        assertEquals("failed", reply["last_error"])
        assertEquals("", reply["last_file"])
        assertEquals("", reply["last_sha256"])
        assertEquals(0, reply["last_rows"])
    }

    @Test fun configuredFormatAppliesToManualDailyAndTrailingChange() {
        manager.configure("enabled", "1")
        manager.configure("format", "wechat")
        manager.configure("schedule", "daily")
        assertTrue(manager.export().file!!.contains("微信"))
        assertTrue(manager.export(trigger = AutoExportSpec.Trigger.SCHEDULE).file!!.contains("微信"))
        manager.configure("schedule", "on_change")
        manager.enqueueChange()
        sample = sample + sample.first().copy(uid = "second")
        manager.enqueueChange()
        val prefs = app.getSharedPreferences(manager.prefName, 0)
        assertTrue(prefs.getLong("change_due", 0L) > 0L)
        prefs.edit().putLong("change_due", 1L).apply()
        manager.runPendingChange()
        assertEquals(2, manager.status().getInt("lastRows"))
        assertEquals("wechat", manager.status().getString("lastFormat"))
        assertFalse(prefs.contains("change_due"))
    }

    @Test fun retentionKeepsOnlyNewestAutomaticFiles() {
        assertTrue(manager.configure("enabled", "1").getBoolean("ok"))
        assertTrue(manager.configure("retention", "3").getBoolean("ok"))
        repeat(4) { assertTrue(manager.export(trigger = AutoExportSpec.Trigger.INTERNAL).ok) }
        assertEquals(3, automaticFiles().size)
        assertTrue(automaticFiles().all { it.startsWith(AutoExportSpec.NAME_PREFIX) && it.endsWith(".csv") })
    }

    private fun automaticFiles(): List<String> {
        val names = ArrayList<String>()
        app.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
            arrayOf("Download/${manager.subdir}/", "${AutoExportSpec.NAME_PREFIX}%"),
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
            arrayOf("Download/${manager.subdir}/", "${AutoExportSpec.NAME_PREFIX}%"),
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
            arrayOf("Download/${manager.subdir}/", name),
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
