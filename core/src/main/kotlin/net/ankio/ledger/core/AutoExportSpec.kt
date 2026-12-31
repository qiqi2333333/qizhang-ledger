package net.ankio.ledger.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Platform-independent contract of the local automatic CSV export API.
 *
 * Automatic exports are always opt-in and never leave the device: files are published
 * into the app's own Downloads subfolder using MediaStore, without storage or network
 * permissions. Keeping the policy here makes it unit-testable on a plain JVM.
 */
object AutoExportSpec {
    /** Explicit-component broadcast that requests one automatic export. */
    const val ACTION_EXPORT = "com.qizhang.ledger.action.AUTO_EXPORT"
    /** Internal alarm broadcast used by the daily scheduler. */
    const val ACTION_SCHEDULE = "com.qizhang.ledger.action.AUTO_EXPORT_SCHEDULE"
    const val EXTRA_FORMAT = "format"
    const val ACTION_CHANGE = "com.qizhang.ledger.action.AUTO_EXPORT_CHANGE"
    const val EXTRA_REQUEST = "request_id"
    fun validRequestId(value: String) = value.length == 32 && value.all { it in "0123456789abcdefABCDEF" }
    fun acceptsRequestId(trigger: Trigger, value: String): Boolean = when (trigger) {
        Trigger.EXTERNAL -> validRequestId(value)
        else -> value.isEmpty()
    }
    fun nextChangeAt(now: Long, lastAttempt: Long): Long =
        if (lastAttempt <= 0 || lastAttempt > now) now else maxOf(now, lastAttempt + ON_CHANGE_THROTTLE_MS)

    const val AUTHORITY = "com.qizhang.ledger.auto_export"
    /** MediaStore RELATIVE_PATH (without the leading volume name). */
    const val DIRECTORY = "Download/柒账/自动导出"
    const val NAME_PREFIX = "柒账-自动导出-"
    const val DEFAULT_RETENTION = 7
    const val MIN_RETENTION = 3
    const val MAX_RETENTION = 30
    const val DAILY_INTERVAL_MS = 24L * 60 * 60 * 1000
    const val ON_CHANGE_THROTTLE_MS = 5L * 60 * 1000
    private const val MAX_PARAM_LENGTH = 32

    enum class Format(val key: String, val label: String) {
        GENERAL("general", "通用"),
        QIANJI("qianji", "钱迹"),
        ALIPAY("alipay", "支付宝"),
        WECHAT("wechat", "微信");

        companion object {
            fun find(value: String?): Format? = entries.firstOrNull { it.key == value }
            fun fromKey(value: String?): Format = find(value) ?: GENERAL
        }
    }

    enum class Schedule(val key: String) {
        NONE("none"), DAILY("daily"), ON_CHANGE("on_change");

        companion object {
            fun fromKey(value: String?): Schedule = entries.firstOrNull { it.key == value } ?: NONE
        }
    }

    enum class Trigger(val key: String) {
        /** User-initiated from the in-app settings sheet. */
        INTERNAL("internal"),
        /** Explicit broadcast from an authorized ADB shell or a system diagnostic caller holding DUMP. */
        EXTERNAL("external"),
        /** Daily local alarm. */
        SCHEDULE("schedule"),
        /** Throttled automatic export after a ledger change. */
        ON_CHANGE("on_change");

        companion object {
            fun find(value: String?): Trigger? = entries.firstOrNull { it.key == value }
        }
    }

    data class Config(
        val enabled: Boolean = false,
        val externalEnabled: Boolean = false,
        val format: Format = Format.GENERAL,
        val schedule: Schedule = Schedule.NONE,
        val retention: Int = DEFAULT_RETENTION,
    ) {
        /** Every trigger is denied until the user switches automatic export on. */
        fun allows(trigger: Trigger): Boolean = when (trigger) {
            Trigger.INTERNAL -> enabled
            Trigger.EXTERNAL -> enabled && externalEnabled
            Trigger.SCHEDULE -> enabled && schedule == Schedule.DAILY
            Trigger.ON_CHANGE -> enabled && schedule == Schedule.ON_CHANGE
        }
    }

    data class Request(val format: Format, val trigger: Trigger)

    fun sanitizeRetention(value: Int): Int = value.coerceIn(MIN_RETENTION, MAX_RETENTION)

    /** No caller-supplied text enters the file name; the timestamp is sortable within each format. */
    fun fileName(format: Format, timestampMillis: Long): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.format(Date(timestampMillis))
        val millis = String.format(Locale.ROOT, "%03d", timestampMillis % 1000)
        return "$NAME_PREFIX${format.label}-$stamp-$millis.csv"
    }

    /** Returns null for malformed/unknown parameters instead of silently falling back. */
    fun parseRequest(format: String?, trigger: String?, fallback: Format = Format.GENERAL): Request? {
        if (format != null && format.length > MAX_PARAM_LENGTH) return null
        if (trigger != null && trigger.length > MAX_PARAM_LENGTH) return null
        val parsedFormat = if (format.isNullOrEmpty()) fallback else Format.find(format) ?: return null
        val parsedTrigger = if (trigger.isNullOrEmpty()) Trigger.INTERNAL else Trigger.find(trigger) ?: return null
        return Request(parsedFormat, parsedTrigger)
    }

    private val autoName = Regex("^${Regex.escape(NAME_PREFIX)}(?:通用|钱迹|支付宝|微信)-(\\d{8}-\\d{6}-\\d{3})\\.csv$")

    /** MediaStore creation order is authoritative, including legacy local-time names. */
    fun expiredInCreationOrder(newestFirst: List<String>, keep: Int): List<String> =
        newestFirst.asSequence().filter { autoName.matches(it) }.distinct()
            .drop(sanitizeRetention(keep)).toList()

    /** Fallback for lists of UTC names when no creation metadata is available. */
    fun expiredNames(names: List<String>, keep: Int = DEFAULT_RETENTION): List<String> {
        val bounded = sanitizeRetention(keep)
        return names.asSequence()
            .filter { autoName.matches(it) }.distinct()
            .sortedWith(compareByDescending<String> { autoName.matchEntire(it)?.groupValues?.get(1) ?: "" }.thenByDescending { it })
            .drop(bounded)
            .toList()
    }
}
