package net.ankio.ledger.data

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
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
class AutoExportManager(private val context: Context) {
    private val app get() = context.applicationContext.ledger
    private val prefs = context.applicationContext.getSharedPreferences("qizhang.auto_export", Context.MODE_PRIVATE)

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
            .put("directory", AutoExportSpec.DIRECTORY)
            .put("lastSuccessAt", prefs.getLong("last_success_at", 0L))
            .put("lastFile", prefs.getString("last_file", null))
            .put("lastRows", prefs.getInt("last_rows", 0))
            .put("lastTrigger", prefs.getString("last_trigger", null))
            .put("lastError", prefs.getString("last_error", null))
    }

    /** Applies one setting from the settings sheet and re-schedules the daily alarm if needed. */
    @Synchronized
    fun configure(action: String, value: String): JSONObject = try {
        when (action) {
            "enabled", "externalEnabled" -> {
                val enabled = value == "1" || value.equals("true", ignoreCase = true)
                val disabled = value == "0" || value.equals("false", ignoreCase = true)
                check(enabled || disabled) { "开关值无效" }
                prefs.edit().putBoolean(action, enabled).apply()
                if (action == "externalEnabled" && enabled) prefs.edit().putBoolean("enabled", true).apply()
                if (action == "enabled" && !enabled) prefs.edit().putBoolean("external_enabled", false).apply()
            }
            "format" -> {
                val format = AutoExportSpec.Format.find(value) ?: error("不支持的自动导出格式")
                prefs.edit().putString("format", format.key).apply()
            }
            "schedule" -> {
                val schedule = AutoExportSpec.Schedule.entries.firstOrNull { it.key == value } ?: error("不支持的自动导出频率")
                prefs.edit().putString("schedule", schedule.key).apply()
            }
            "retention" -> {
                val retention = value.toIntOrNull() ?: error("保留份数无效")
                prefs.edit().putInt("retention", AutoExportSpec.sanitizeRetention(retention)).apply()
            }
            else -> error("不支持的自动导出设置")
        }
        syncScheduler()
        status()
    } catch (error: Exception) {
        JSONObject().put("ok", false).put("error", error.message ?: "自动导出设置失败")
    }

    /** One export request. Never throws; the result is always returned as a JSON object. */
    @Synchronized
    fun export(format: String? = null, trigger: AutoExportSpec.Trigger = AutoExportSpec.Trigger.INTERNAL): Outcome {
        val request = AutoExportSpec.parseRequest(format, trigger.key)
            ?: return denied("自动导出参数无效")
        val cfg = config()
        if (!cfg.allows(request.trigger)) return denied("自动导出未开启或未授权该触发方式")
        val now = System.currentTimeMillis()
        prefs.edit().putLong("last_attempt_at", now).apply()

        val selected = request.format
        val temporary = File.createTempFile("qizhang-auto-export-", ".tmp", context.cacheDir)
        return try {
            val rows = temporary.outputStream().use { output ->
                synchronized(app.store) { LedgerCsvExport.write(app.store.all(), selected.toCsvFormat(), output) }
            }
            var lastStamp = prefs.getLong("last_filename_stamp", 0L)
            val stamp = maxOf(now, lastStamp + 1)
            val name = AutoExportSpec.fileName(selected, stamp)
            LocalExportFile.publish(context, temporary, name, "text/csv", subdir = "柒账/自动导出")
            runCatching { cleanup(cfg.retention) }
            prefs.edit()
                .putLong("last_filename_stamp", stamp)
                .putLong("last_success_at", now)
                .putString("last_file", name)
                .putInt("last_rows", rows)
                .putString("last_trigger", trigger.key)
                .remove("last_error")
                .apply()
            Outcome(true, rows, name)
        } catch (error: Exception) {
            ErrorLog.record(context, "auto_export", error)
            prefs.edit().putString("last_error", "${error.javaClass.name}: ${error.message.orEmpty()}".take(400)).apply()
            Outcome(false, error = error.message ?: "自动导出失败")
        } finally {
            temporary.delete()
        }
    }

    /** Called after ledger mutations; only fires for the on-change schedule and is throttled. */
    fun onLedgerChanged() {
        val cfg = config()
        if (!cfg.allows(AutoExportSpec.Trigger.ON_CHANGE)) return
        val now = System.currentTimeMillis()
        if (now - prefs.getLong("last_attempt_at", 0L) < AutoExportSpec.ON_CHANGE_THROTTLE_MS) return
        app.scope.launch { export(trigger = AutoExportSpec.Trigger.ON_CHANGE) }
    }

    /** Aligns the local daily alarm with the current configuration. */
    @Synchronized
    fun syncScheduler() {
        val pending = scheduleIntent()
        val manager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val cfg = config()
        if (!cfg.allows(AutoExportSpec.Trigger.SCHEDULE)) {
            manager.cancel(pending)
            return
        }
        val next = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 3)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis() + 60_000) add(Calendar.DAY_OF_YEAR, 1)
        }.timeInMillis
        manager.setInexactRepeating(AlarmManager.RTC_WAKEUP, next, AutoExportSpec.DAILY_INTERVAL_MS, pending)
    }

    private fun scheduleIntent(): PendingIntent {
        val intent = Intent(AutoExportSpec.ACTION_SCHEDULE).setPackage(context.packageName)
            .setClass(context, AutoExportScheduleReceiver::class.java)
        var flags = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags = flags or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, 1001, intent, flags)
    }

    private fun denied(message: String): Outcome {
        prefs.edit().putString("last_error", message).apply()
        return Outcome(false, error = message)
    }

    private fun cleanup(keep: Int) {
        val resolver = context.contentResolver
        val names = ArrayList<String>()
        val ids = ArrayList<Long>()
        resolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
            arrayOf("${AutoExportSpec.DIRECTORY}/", "${AutoExportSpec.NAME_PREFIX}%"),
            "${MediaStore.MediaColumns.DATE_ADDED} DESC",
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            while (cursor.moveToNext()) {
                ids += cursor.getLong(idColumn)
                names += cursor.getString(nameColumn).orEmpty()
            }
        }
        val expired = AutoExportSpec.expiredNames(names, keep).toHashSet()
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
