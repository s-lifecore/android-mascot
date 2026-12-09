package com.slifecore.mascot

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * GitHub Releases に新しい版があるか確かめて、更新をすすめる。
 * - 設定画面を開いたとき：モーダル（「あとで」を押すと 1 日は出さない）
 * - キャラが出ているあいだ：数時間ごとに確かめて、新しい版ごとに 1 回だけ通知
 * ダウンロードとインストールは、ユーザーが自分で行う（APK を開くと上書き更新される）。
 */
object UpdateChecker {
    const val REPO_URL = "https://github.com/s-lifecore/android-mascot"
    private const val API = "https://api.github.com/repos/s-lifecore/android-mascot/releases/latest"
    // 同じ結果を使い回すのは 5 分まで（GitHub に名前なしで聞けるのは 1 時間に 60 回まで）
    private const val INTERVAL = 5 * 60 * 1000L
    const val SNOOZE = 24 * 60 * 60 * 1000L // 「あとで」を押したら 1 日は出さない
    private const val CHANNEL = "update"
    private const val NOTIFY_ID = 2

    data class Info(
        val version: String,
        val pageUrl: String,
        val downloadUrl: String?,
        val notes: String,
        val isNewer: Boolean,
    ) {
        val url: String get() = downloadUrl ?: pageUrl
    }

    private var last: Info? = null

    /** 最後に確かめた結果（キャラの「！」の表示に使う） */
    val known: Info? get() = last
    private var checking = false

    /** force = true なら、使い回さずに必ず GitHub に聞く（「新しい版を確かめる」ボタン） */
    fun check(context: Context, force: Boolean = false, onResult: (Info?) -> Unit) {
        val app = context.applicationContext
        val prefs = Prefs(app)
        val now = System.currentTimeMillis()
        if (!force && last != null && now - prefs.lastUpdateCheck < INTERVAL) {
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
                onResult(info ?: last)
            }
        }.start()
    }

    // ---------- モーダル ----------

    /** 設定画面でモーダルを出してよいか（「あとで」から 1 日たっていない版には出さない） */
    fun shouldShowDialog(context: Context, info: Info): Boolean {
        if (!info.isNewer) return false
        val p = Prefs(context)
        return !(p.snoozedVersion == info.version && System.currentTimeMillis() < p.snoozeUntil)
    }

    fun snooze(context: Context, info: Info) {
        val p = Prefs(context)
        p.snoozedVersion = info.version
        p.snoozeUntil = System.currentTimeMillis() + SNOOZE
    }

    // ---------- 通知 ----------

    /** 新しい版が出ていたら、その版について 1 回だけ通知する */
    fun notifyIfNeeded(context: Context, info: Info?) {
        if (info == null || !info.isNewer) return
        val p = Prefs(context)
        if (p.notifiedVersion == info.version) return
        // 夜中（0〜8 時）は鳴らさない。8 時の確認のときに知らせる（キャラの「！」はすぐ出る）
        if (java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) < 8) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "アップデートのお知らせ", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "新しい版が出たときにお知らせします"
            },
        )
        // 通知を押すと設定画面が開き、そこで更新のモーダルが出る
        val open = PendingIntent.getActivity(
            context, 10,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_SHOW_UPDATE, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // 「アップデート」：設定画面を開いて、すぐダウンロードを始める
        val download = PendingIntent.getActivity(
            context, 11,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_DOWNLOAD_NOW, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_note)
            .setContentTitle("新しい版（${info.version}）があります")
            .setContentText("アップデートすると、新しい機能や直したところが使えます")
            .setStyle(NotificationCompat.BigTextStyle().bigText(notifyText(info)))
            .setContentIntent(open)
            .addAction(0, "アップデート", download)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFY_ID, n)
            p.notifiedVersion = info.version
        } catch (e: SecurityException) {
            // 通知の権限がないときは、設定画面のモーダルでだけお知らせする
        }
    }

    private fun notifyText(info: Info): String {
        val head = "アップデートすると、新しい機能や直したところが使えます。"
        val notes = shortNotes(info.notes, 4)
        return if (notes.isBlank()) head else "$head\n$notes"
    }

    /** リリースの説明を、モーダルや通知に出せる長さにする */
    fun shortNotes(notes: String, maxLines: Int): String {
        val lines = notes.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("**Full") }
        val shown = lines.take(maxLines).joinToString("\n")
        return if (lines.size > maxLines) "$shown\n…" else shown
    }

    // ---------- GitHub ----------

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
            return Info(
                version = tag,
                pageUrl = json.optString("html_url", REPO_URL),
                downloadUrl = apk,
                notes = if (json.isNull("body")) "" else json.optString("body", ""),
                isNewer = isNewer(tag, BuildConfig.VERSION_NAME),
            )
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
