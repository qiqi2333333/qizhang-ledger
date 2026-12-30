package net.ankio.ledger.data

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import net.ankio.ledger.core.AutoExportSpec
import net.ankio.ledger.ledger

/**
 * Read-only status endpoint for local automation, e.g.
 * `adb shell content query --uri content://com.qizhang.ledger.auto_export/status`.
 *
 * Never returns bill contents; when automatic export is disabled, last-export metadata
 * is withheld as well.
 */
class AutoExportStatusProvider : ContentProvider() {
    private val columns = arrayOf(
        "enabled", "external_enabled", "format", "schedule", "retention", "directory",
        "last_success_at", "last_file", "last_rows", "last_error",
    )

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?,
    ): Cursor? {
        if (context == null || uri.path != "status") return null
        val values = statusValues()
        return MatrixCursor(projection?.takeIf { it.isNotEmpty() } ?: columns).apply {
            addRow((projection?.takeIf { it.isNotEmpty() } ?: columns).map { values[it] }.toTypedArray())
        }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (context == null || method != "status") return null
        val values = statusValues()
        return Bundle().apply { values.forEach { (key, value) -> putString(key, value?.toString()) } }
    }

    private fun statusValues(): Map<String, Any?> {
        val status = context!!.applicationContext.ledger.autoExport.status()
        val enabled = status.optBoolean("enabled")
        return mapOf(
            "enabled" to enabled,
            "external_enabled" to status.optBoolean("externalEnabled"),
            "format" to status.optString("format"),
            "schedule" to status.optString("schedule"),
            "retention" to status.optInt("retention"),
            "directory" to status.optString("directory"),
            "last_success_at" to if (enabled) status.optLong("lastSuccessAt") else 0L,
            "last_file" to if (enabled) status.optString("lastFile") else "",
            "last_rows" to if (enabled) status.optInt("lastRows") else 0,
            "last_error" to if (enabled) status.optString("lastError") else "",
        )
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int = 0
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = 0
    override fun getType(uri: Uri): String? = if (uri.path == "status") "vnd.android.cursor.item/vnd.com.qizhang.ledger.auto_export" else null
}
