package com.slifecore.mascot

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * GitHub Releases に新しい版があるか確かめる。
 * 見つかったら設定画面に「新しい版があります」と出す（ダウンロードと入れ替えは自分で行う）。
 */
object UpdateChecker {
    const val REPO_URL = "https://github.com/s-lifecore/android-mascot"
    private const val API = "https://api.github.com/repos/s-lifecore/android-mascot/releases/latest"
    private const val INTERVAL = 60 * 60 * 1000L // 1 時間に 1 回まで

    data class Info(val version: String, val pageUrl: String, val downloadUrl: String?, val isNewer: Boolean)

    private var last: Info? = null
    private var checking = false

    fun check(context: Context, onResult: (Info?) -> Unit) {
        val prefs = Prefs(context)
        val now = System.currentTimeMillis()
        if (last != null && now - prefs.lastUpdateCheck < INTERVAL) {
            onResult(last)
            return
        }
        if (checking) return
        checking = true
        val main = Handler(Looper.getMainLooper())
        Thread {
            val info = try {
                fetch()
            } catch (e: Exception) {
                Log.i("UpdateChecker", "確認できませんでした: ${e.message}")
                null
            }
            main.post {
                checking = false
                if (info != null) {
                    last = info
                    prefs.lastUpdateCheck = now
                }
                onResult(info)
            }
        }.start()
    }

    private fun fetch(): Info? {
        val conn = URL(API).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            if (conn.responseCode != 200) return null // まだリリースがないときは 404
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val tag = json.optString("tag_name").removePrefix("v")
            if (tag.isBlank()) return null
            var apk: String? = null
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.optString("name").endsWith(".apk")) {
                        apk = a.optString("browser_download_url")
                        break
                    }
                }
            }
            return Info(tag, json.optString("html_url", REPO_URL), apk, isNewer(tag, BuildConfig.VERSION_NAME))
        } finally {
            conn.disconnect()
        }
    }

    /** "0.2.0" と "0.1.3-debug" のような版の番号をくらべる */
    fun isNewer(remote: String, local: String): Boolean {
        fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(remote)
        val b = parts(local)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}
