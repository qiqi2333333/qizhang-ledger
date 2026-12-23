package net.ankio.ledger.update

import net.ankio.ledger.core.UpdateVersion
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/**
 * The ONLY component in 柒账 that opens a network connection.
 *
 * Isolation boundary:
 * - Called exclusively from the settings "检查更新" button through LedgerWebBridge.checkUpdate().
 * - Performs one anonymous HTTPS GET to GitHub's public release API and sends no local data.
 * - Bookkeeping, OCR, statistics, widgets and backups never reference this package.
 */
object UpdateChecker {
    const val REPO_URL = "https://github.com/qiqi2333333/qizhang-ledger"
    const val RELEASES_URL = "$REPO_URL/releases"
    const val QQ_GROUP = "1036082014"
    const val QQ_GROUP_SCHEME =
        "mqqapi://card/show_pslcard?src_type=internal&version=1&uin=1036082014&card_type=group&source=qrcode"
    private const val API_LATEST = "https://api.github.com/repos/qiqi2333333/qizhang-ledger/releases/latest"
    private const val MAX_NOTES = 4000

    /** Single, bounded, read-only request. Never called automatically. */
    fun check(currentVersion: String): JSONObject {
        val base = baseJson(currentVersion)
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(API_LATEST).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6_000
                readTimeout = 9_000
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "qizhang-ledger/$currentVersion (Android offline ledger)")
                setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            }
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                return base.put("ok", false).put("error", when (code) {
                    404 -> "仓库尚未发布正式版本"
                    403, 429 -> "GitHub 接口访问过于频繁，请稍后再试"
                    else -> "GitHub 返回异常（HTTP $code）"
                })
            }
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            parseRelease(currentVersion, body, System.currentTimeMillis())
        } catch (_: SocketTimeoutException) {
            base.put("ok", false).put("error", "连接 GitHub 超时，请检查网络后重试")
        } catch (_: IOException) {
            base.put("ok", false).put("error", "无法联网获取版本信息，请检查网络连接")
        } catch (_: Exception) {
            base.put("ok", false).put("error", "检查更新失败，请稍后重试")
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    internal fun parseRelease(currentVersion: String, body: String, now: Long): JSONObject {
        val base = baseJson(currentVersion)
        return try {
            val release = JSONObject(body)
            val tag = release.optString("tag_name").trim()
            if (tag.isEmpty()) return base.put("ok", false).put("error", "GitHub 返回的版本信息不完整")
            val latestVersion = tag.removePrefix("v").removePrefix("V")
            val assets = JSONArray()
            release.optJSONArray("assets")?.let { list ->
                for (index in 0 until list.length()) {
                    val item = list.optJSONObject(index) ?: continue
                    assets.put(
                        JSONObject()
                            .put("name", item.optString("name"))
                            .put("size", item.optLong("size"))
                            .put("downloadUrl", item.optString("browser_download_url"))
                    )
                }
            }
            val compared = UpdateVersion.compare(latestVersion, currentVersion)
            base.put("ok", true)
                .put("latestTag", tag)
                .put("latestVersion", latestVersion)
                .put("latestName", release.optString("name"))
                .put("publishedAt", release.optString("published_at"))
                .put("htmlUrl", release.optString("html_url").ifBlank { RELEASES_URL })
                .put("notes", release.optString("body").take(MAX_NOTES))
                .put("assets", assets)
                .put("compared", compared)
                .put("hasUpdate", compared > 0)
        } catch (_: Exception) {
            base.put("ok", false).put("error", "GitHub 返回的数据无法解析")
        }
    }

    private fun baseJson(currentVersion: String): JSONObject = JSONObject()
        .put("currentVersion", currentVersion)
        .put("repoUrl", REPO_URL)
        .put("releasesUrl", RELEASES_URL)
        .put("qqGroup", QQ_GROUP)
        .put("checkedAt", System.currentTimeMillis())
}
