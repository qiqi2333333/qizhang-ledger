package net.ankio.ledger.data

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import net.ankio.ledger.core.AutoExportSpec
import net.ankio.ledger.ledger
import org.json.JSONObject

/** No raw errors or bill contents. The same caller check also protects ContentProvider.call. */
class AutoExportStatusProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    private fun checkedContext(): Context = checkNotNull(context).also {
        it.enforceCallingOrSelfPermission(android.Manifest.permission.DUMP, "Requires an authorized diagnostic caller")
    }

    override fun query(
        uri: Uri, projection: Array<String>?, selection: String?,
        selectionArgs: Array<String>?, sortOrder: String?,
    ): Cursor? {
        if (!isStatus(uri)) return null
        val values = statusValues(checkedContext().applicationContext.ledger.autoExport.externalStatus())
        val names = projection?.takeIf { it.isNotEmpty() } ?: values.keys.toTypedArray()
        require(names.size <= values.size && names.all { it in values }) { "Invalid status projection" }
        return MatrixCursor(names).apply { addRow(names.map { values[it] }.toTypedArray()) }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != "status") return null
        val values = statusValues(checkedContext().applicationContext.ledger.autoExport.externalStatus())
        return Bundle().apply { values.forEach { (key, value) -> putString(key, value.toString()) } }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int = 0
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = 0
    override fun getType(uri: Uri): String? =
        if (isStatus(uri)) "vnd.android.cursor.item/vnd.com.qizhang.ledger.auto_export" else null

    companion object {
        internal fun isStatus(uri: Uri) = uri.scheme == "content" && uri.authority == AutoExportSpec.AUTHORITY &&
            uri.encodedPath == "/status"

        internal fun statusValues(status: JSONObject): Map<String, Any> {
            val enabled = status.optBoolean("enabled")
            val allowed = enabled && status.optBoolean("externalEnabled")
            return linkedMapOf(
                "enabled" to if (enabled) 1 else 0,
                "external_enabled" to if (allowed) 1 else 0,
                "format" to if (allowed) status.optString("format") else "",
                "schedule" to if (allowed) status.optString("schedule") else "",
                "retention" to if (allowed) status.optInt("retention") else 0,
                "directory" to if (allowed) status.optString("directory") else "",
                "last_success_at" to if (allowed) status.optLong("lastSuccessAt") else 0L,
                "last_file" to if (allowed) status.optString("lastFile") else "",
                "last_rows" to if (allowed) status.optInt("lastRows") else 0,
                "last_format" to if (allowed) status.optString("lastFormat") else "",
                "last_sha256" to if (allowed) status.optString("lastSha256") else "",
                "request_id" to if (allowed) status.optString("requestId") else "",
                "last_error" to if (allowed && status.optString("lastError").isNotEmpty()) "failed" else "",
            )
        }
    }
}
