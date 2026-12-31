package net.ankio.ledger.data

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import kotlinx.coroutines.launch
import net.ankio.ledger.core.AutoExportSpec
import net.ankio.ledger.ledger
import net.ankio.ledger.ui.LocalExportFile
import org.json.JSONObject
import java.io.File
import java.util.Calendar

/**
 * Opt-in, offline automatic CSV export.
 *
 * Exports reuse [LedgerCsvExport] and are published atomically through MediaStore into
 * `Download/柒账/自动导出`, so no storage permission, background network access or file
 * picker is involved. All triggers are denied until the user enables the feature.
 */
class AutoExportManager internal constructor(
    private val context: Context,
    internal val prefName: String,
    internal val subdir: String,
    private val rows: () -> List<LedgerRecord>,
    private val alarmService: () -> AlarmManager?,
    private val reportFailure: (Exception) -> Unit,
) {
    internal constructor(context: Context) : this(
        context.applicationContext, "qizhang.auto_export", "柒账/自动导出",
        rows = { context.applicationContext.ledger.store.let { store -> synchronized(store) { store.all() } } },
        alarmService = { context.getSystemService(AlarmManager::class.java) },
        reportFailure = { ErrorLog.record(context.applicationContext, "auto_export", it) },
    )

    private val app get() = context.applicationContext.ledger
    private val prefs = context.applicationContext.getSharedPreferences(prefName, Context.MODE_PRIVATE)

    init {
        // The first preview used the UI's camelCase name. Never grant access from that old flag.
        if (prefs.contains("externalEnabled")) prefs.edit().remove("externalEnabled").apply()
    }

    data class Outcome(
        val ok: Boolean,
        val rows: Int = 0,
        val file: String? = null,
        val error: String? = null,
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("ok", ok)
            if (ok) {
                put("rows", rows)
                put("file", file)
            } else {
                put("error", error)
            }
        }
    }

    @Synchronized
    fun config(): AutoExportSpec.Config = AutoExportSpec.Config(
        enabled = prefs.getBoolean("enabled", false),
        externalEnabled = prefs.getBoolean("external_enabled", false),
        format = AutoExportSpec.Format.fromKey(prefs.getString("format", null)),
        schedule = AutoExportSpec.Schedule.fromKey(prefs.getString("schedule", null)),
        retention = AutoExportSpec.sanitizeRetention(prefs.getInt("retention", AutoExportSpec.DEFAULT_RETENTION)),
    )

    @Synchronized
    fun status(): JSONObject = config().let { cfg ->
        JSONObject()
            .put("ok", true)
            .put("enabled", cfg.enabled)
            .put("externalEnabled", cfg.externalEnabled)
            .put("format", cfg.format.key)
            .put("schedule", cfg.schedule.key)
            .put("retention", cfg.retention)
            .put("directory", "Download/$subdir")
            .put("requestId", prefs.getString("request_id", ""))
            .put("lastSha256", prefs.getString("last_sha256", ""))
            .put("lastFormat", prefs.getString("last_format", ""))
            .put("lastSuccessAt", prefs.getLong("last_success_at", 0L))
            .put("lastFile", prefs.getString("last_file", null))
            .put("lastRows", prefs.getInt("last_rows", 0))
            .put("lastTrigger", prefs.getString("last_trigger", null))
            .put("lastError", prefs.getString("last_error", null))
    }

    /**
     * The desktop waits for its own export. Local exports must never overwrite that receipt.
     * Reading one preferences snapshot keeps polling independent of long CSV writes.
     */
    internal fun externalStatus(): JSONObject {
        val state = prefs.all
        val enabled = state["enabled"] == true
        val allowed = enabled && state["external_enabled"] == true
        val result = JSONObject().put("enabled", enabled).put("externalEnabled", allowed)
        if (!allowed) return result
        return result
            .put("directory", "Download/$subdir")
            .put("format", AutoExportSpec.Format.fromKey(state["format"] as? String).key)
            .put("schedule", AutoExportSpec.Schedule.fromKey(state["schedule"] as? String).key)
            .put("retention", AutoExportSpec.sanitizeRetention(state["retention"] as? Int ?: AutoExportSpec.DEFAULT_RETENTION))
            .put("requestId", state["receipt_id"] ?: "")
            .put("lastSuccessAt", state["receipt_time"] ?: 0L)
            .put("lastFile", state["receipt_file"] ?: "")
            .put("lastRows", state["receipt_rows"] ?: 0)
            .put("lastFormat", state["receipt_format"] ?: "")
            .put("lastSha256", state["receipt_sha256"] ?: "")
            .put("lastError", state["receipt_error"] ?: "")
    }

    /** Applies one setting from the settings sheet and re-schedules the daily alarm if needed. */
    @Synchronized
    fun configure(action: String, value: String): JSONObject = try {
        when (action) {
            "enabled", "externalEnabled" -> {
                val enabled = value == "1" || value.equals("true", ignoreCase = true)
                val disabled = value == "0" || value.equals("false", ignoreCase = true)
                check(enabled || disabled) { "开关值无效" }
                val edit = prefs.edit()
                if (action == "externalEnabled") {
                    check(!enabled || prefs.getBoolean("enabled", false)) { "请先启用自动导出" }
                    edit.putBoolean("external_enabled", enabled)
                } else {
                    edit.putBoolean("enabled", enabled)
                    if (!enabled) edit.putBoolean("external_enabled", false)
                }
                if (!enabled) {
                    edit.remove("receipt_id").remove("receipt_time").remove("receipt_file")
                        .remove("receipt_rows").remove("receipt_format").remove("receipt_sha256").remove("receipt_error")
                }
                // A short-lived automation process can exit immediately after configure().
                check(edit.remove("request_id").commit()) { "无法保存授权开关" }
            }
            "format" -> {
                val format = AutoExportSpec.Format.find(value) ?: error("不支持的自动导出格式")
                check(prefs.edit().putString("format", format.key).commit()) { "无法保存导出格式" }
            }
            "schedule" -> {
                val schedule = AutoExportSpec.Schedule.entries.firstOrNull { it.key == value } ?: error("不支持的自动导出频率")
                check(prefs.edit().putString("schedule", schedule.key).commit()) { "无法保存导出频率" }
            }
            "retention" -> {
                val retention = value.toIntOrNull() ?: error("保留份数无效")
                check(prefs.edit().putInt("retention", AutoExportSpec.sanitizeRetention(retention)).commit()) { "无法保存保留份数" }
            }
            else -> error("不支持的自动导出设置")
        }
        syncScheduler()
        status()
    } catch (error: Exception) {
        JSONObject().put("ok", false).put("error", error.message ?: "自动导出设置失败")
    }

    /** All calls are serialized. A remote completion is associated with one caller-supplied nonce. */
    @Synchronized
    fun export(
        format: String? = null,
        trigger: AutoExportSpec.Trigger = AutoExportSpec.Trigger.INTERNAL,
        requestId: String = "",
    ): Outcome {
        val cfg = config()
        if (!cfg.allows(trigger)) return Outcome(false, error = "自动导出未开启或未授权该触发方式")
        if (!AutoExportSpec.acceptsRequestId(trigger, requestId))
            return Outcome(false, error = "请求编号无效")
        val request = AutoExportSpec.parseRequest(format, trigger.key, cfg.format)
            ?: return Outcome(false, error = "自动导出参数无效")
        val now = System.currentTimeMillis()
        val selected = request.format
        var temporary: File? = null
        return try {
            val file = File.createTempFile("qizhang-auto-export-", ".tmp", context.cacheDir)
            temporary = file
            val rowsToWrite = rows()
            val hash = java.security.MessageDigest.getInstance("SHA-256")
            val rows = java.security.DigestOutputStream(file.outputStream(), hash).use { output ->
                LedgerCsvExport.write(rowsToWrite, selected.toCsvFormat(), output)
            }
            val checksum = hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            // Multiple mutations can restore the same final state. Avoid rotating identical snapshots.
            if (trigger == AutoExportSpec.Trigger.ON_CHANGE &&
                checksum == prefs.getString("last_sha256", null) && prefs.getString("last_error", null) == null) {
                finishChange(now)
                return Outcome(true, rows, prefs.getString("last_file", null))
            }
            val stamp = maxOf(now, prefs.getLong("last_filename_stamp", 0L) + 1)
            val name = AutoExportSpec.fileName(selected, stamp)
            LocalExportFile.publish(context, file, name, "text/csv", subdir = subdir, requireExactName = true)
            val completed = System.currentTimeMillis()
            val edit = prefs.edit()
                .putLong("last_filename_stamp", stamp)
                .putLong("last_success_at", completed)
                .putString("last_file", name)
                .putString("last_format", selected.key)
                .putString("last_sha256", checksum)
                .putString("request_id", requestId)
                .putInt("last_rows", rows)
                .putString("last_trigger", trigger.key)
                .remove("last_error")
            if (trigger == AutoExportSpec.Trigger.EXTERNAL) {
                edit.putString("receipt_id", requestId).putLong("receipt_time", completed)
                    .putString("receipt_file", name).putInt("receipt_rows", rows)
                    .putString("receipt_format", selected.key).putString("receipt_sha256", checksum)
                    .remove("receipt_error")
            }
            // Complete the durable receipt before BroadcastReceiver.finish().
            check(edit.commit()) { "无法保存导出结果" }
            if (trigger == AutoExportSpec.Trigger.ON_CHANGE) finishChange(now)
            runCatching { cleanup(cfg.retention) }
            Outcome(true, rows, name)
        } catch (error: Exception) {
            runCatching { reportFailure(error) }
            val edit = prefs.edit().putString("last_error", "导出失败，请检查本机空间和账单数据")
                .putString("request_id", requestId)
            if (trigger == AutoExportSpec.Trigger.EXTERNAL) {
                edit.putString("receipt_id", requestId).putString("receipt_error", "failed")
                    .remove("receipt_time").remove("receipt_file").remove("receipt_rows")
                    .remove("receipt_format").remove("receipt_sha256")
            }
            edit.commit()
            if (trigger == AutoExportSpec.Trigger.ON_CHANGE) {
                prefs.edit().putLong("change_due", now + AutoExportSpec.ON_CHANGE_THROTTLE_MS).commit()
                runCatching { scheduleChange() }
            }
            Outcome(false, error = "导出失败，请检查本机空间和账单数据")
        } finally {
            temporary?.delete()
        }
    }

    private fun finishChange(now: Long) {
        prefs.edit().putLong("last_change_at", now).remove("change_due").commit()
    }

    /** The first change schedules one alarm. Later changes share that deadline and the latest snapshot. */
    fun onLedgerChanged() {
        if (!prefs.getBoolean("enabled", false) || prefs.getString("schedule", "") != "on_change") return
        app.scope.launch { enqueueChange() }
    }

    @Synchronized
    internal fun enqueueChange() {
        if (!config().allows(AutoExportSpec.Trigger.ON_CHANGE)) return
        if (prefs.getLong("change_due", 0L) != 0L) return
        val now = System.currentTimeMillis()
        val due = AutoExportSpec.nextChangeAt(now, prefs.getLong("last_change_at", 0L))
        prefs.edit().putLong("change_due", due).commit()
        if (due <= now) runPendingChange() else scheduleChange()
    }

    @Synchronized
    internal fun runPendingChange() {
        val due = prefs.getLong("change_due", 0L)
        if (due == 0L || !config().allows(AutoExportSpec.Trigger.ON_CHANGE)) return
        if (due > System.currentTimeMillis()) { scheduleChange(); return }
        export(trigger = AutoExportSpec.Trigger.ON_CHANGE)
    }

    private fun scheduleChange() {
        val manager = alarmService() ?: return
        val pending = scheduleIntent(AutoExportSpec.ACTION_CHANGE, 1002)
        val now = System.currentTimeMillis()
        val due = prefs.getLong("change_due", 0L)
        if (due == 0L || !config().allows(AutoExportSpec.Trigger.ON_CHANGE)) {
            manager.cancel(pending)
        } else {
            val at = due.coerceIn(now, now + AutoExportSpec.ON_CHANGE_THROTTLE_MS)
            if (at != due) prefs.edit().putLong("change_due", at).commit()
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        }
    }

    /** Re-arm only on opt-in, settings changes, reboot, package replacement or clock changes. */
    @Synchronized
    fun syncScheduler() {
        val cfg = config()
        if (!cfg.allows(AutoExportSpec.Trigger.ON_CHANGE)) prefs.edit().remove("change_due").commit()
        val manager = alarmService() ?: return
        scheduleChange()
        val pending = scheduleIntent(AutoExportSpec.ACTION_SCHEDULE, 1001)
        if (!cfg.allows(AutoExportSpec.Trigger.SCHEDULE)) {
            manager.cancel(pending)
            return
        }
        val next = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 3)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
        }.timeInMillis
        manager.setInexactRepeating(AlarmManager.RTC_WAKEUP, next, AutoExportSpec.DAILY_INTERVAL_MS, pending)
    }

    private fun scheduleIntent(action: String, code: Int): PendingIntent {
        val intent = Intent(context, AutoExportScheduleReceiver::class.java).setAction(action)
        return PendingIntent.getBroadcast(context, code, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun cleanup(keep: Int) {
        val resolver = context.contentResolver
        val names = ArrayList<String>()
        val ids = ArrayList<Long>()
        resolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
            arrayOf("Download/$subdir/", "${AutoExportSpec.NAME_PREFIX}%"),
            "${MediaStore.MediaColumns.DATE_ADDED} DESC, ${MediaStore.MediaColumns._ID} DESC",
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            while (cursor.moveToNext()) {
                ids += cursor.getLong(idColumn)
                names += cursor.getString(nameColumn).orEmpty()
            }
        }
        val expired = AutoExportSpec.expiredInCreationOrder(names, keep).toHashSet()
        if (expired.isEmpty()) return
        for (index in names.indices) {
            if (names[index] in expired) {
                runCatching {
                    resolver.delete(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI.buildUpon().appendPath(ids[index].toString()).build(),
                        null,
                        null,
                    )
                }
            }
        }
    }

    private fun AutoExportSpec.Format.toCsvFormat(): LedgerCsvExport.Format = when (this) {
        AutoExportSpec.Format.GENERAL -> LedgerCsvExport.Format.GENERAL
        AutoExportSpec.Format.QIANJI -> LedgerCsvExport.Format.QIANJI
        AutoExportSpec.Format.ALIPAY -> LedgerCsvExport.Format.ALIPAY
        AutoExportSpec.Format.WECHAT -> LedgerCsvExport.Format.WECHAT
    }
}
