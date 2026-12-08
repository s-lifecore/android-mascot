package com.slifecore.mascot

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * アプリの中で新しい版をダウンロードして、インストールの画面を出す。
 * APK はこのアプリ専用の場所（filesDir/updates）に 1 つだけ置き、新しい版で起動したら消す。
 * ブラウザでダウンロードしたときのように、「ダウンロード」フォルダに APK がたまっていかない。
 */
object ApkUpdater {
    private const val TAG = "ApkUpdater"
    private const val FILE_NAME = "AndroidMascot-update.apk"

    private fun dir(context: Context) = File(context.filesDir, "updates")

    /** インストールの許可を取りに行っているあいだ、待っている APK */
    private var pendingInstall: File? = null
    @Volatile private var downloading = false

    /**
     * 使い終わった APK を消す（アプリを開いたときに呼ぶ）。
     * 消したときは、消した大きさ（バイト）を返す。なにも消さなかったときは 0。
     */
    fun cleanup(context: Context): Long {
        val p = Prefs(context)
        val v = p.downloadedVersion
        // ダウンロードした版がもう入っている（か、それより新しい版が入っている）なら、いらない
        if (v != null && UpdateChecker.isNewer(v, BuildConfig.VERSION_NAME)) return 0L
        val freed = storedBytes(context)
        dir(context).deleteRecursively()
        p.downloadedVersion = null
        if (freed > 0) Log.i(TAG, "使い終わった APK（${mb(freed)}）を消しました")
        return freed
    }

    /** いま置いてあるアップデート用のファイルの大きさ */
    fun storedBytes(context: Context): Long =
        dir(context).listFiles()?.sumOf { it.length() } ?: 0L

    /** いま置いてあるアップデート用のファイルを、すぐ消す（「いま消す」ボタン） */
    fun deleteNow(context: Context): Long {
        val freed = storedBytes(context)
        dir(context).deleteRecursively()
        Prefs(context).downloadedVersion = null
        pendingInstall = null
        return freed
    }

    /** 設定画面に出す、アップデート用のファイルの様子 */
    fun storageText(context: Context): String {
        val bytes = storedBytes(context)
        val v = Prefs(context).downloadedVersion
        return if (bytes <= 0) {
            "アップデート用のファイル：ありません（使い終わったら自動で消します）"
        } else {
            "アップデート用のファイル：${v ?: ""} の分（${mb(bytes)}）。新しい版を入れたあとに開くと、自動で消します"
        }
    }

    /** ダウンロードして、インストールの画面を出す（すでに同じ版をダウンロード済みなら、すぐインストールへ） */
    fun start(activity: Activity, info: UpdateChecker.Info) {
        val url = info.downloadUrl
        if (url == null) {
            // APK が見つからないときは、リリースのページを開く
            openPage(activity, info.pageUrl)
            return
        }
        val prefs = Prefs(activity)
        val file = File(dir(activity), FILE_NAME)
        if (prefs.downloadedVersion == info.version && file.exists() && isValid(activity, file, info.version)) {
            install(activity, file)
            return
        }
        if (downloading) {
            Toast.makeText(activity, "ダウンロードしています…", Toast.LENGTH_SHORT).show()
            return
        }
        download(activity, url, info.version, file)
    }

    private fun download(activity: Activity, url: String, version: String, file: File) {
        val ui = Ui(activity)
        val label = TextView(activity).apply {
            text = "前にダウンロードしたファイルを消して、ダウンロードしています…"
            textSize = 14f
            setTextColor(ui.text)
        }
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            isIndeterminate = true
            progressTintList = ColorStateList.valueOf(ui.accent)
            indeterminateTintList = ColorStateList.valueOf(ui.accent)
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.px(24), ui.px(12), ui.px(24), 0)
            addView(label)
            addView(ui.full(bar, 12))
            addView(ui.note("ファイルはこのアプリの中に1つだけ置き、新しい版を入れたあとに開くと自動で消します。「ダウンロード」フォルダにはたまりません。").apply {
                setPadding(0, ui.px(10), 0, 0)
            })
        }
        var canceled = false
        val dialog = AlertDialog.Builder(activity)
            .setTitle("新しい版（$version）")
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("やめる") { _, _ -> canceled = true }
            .show()

        val app = activity.applicationContext
        val main = Handler(Looper.getMainLooper())
        downloading = true
        Thread {
            var ok = false
            try {
                val d = dir(app)
                // 前にダウンロードしたものは消して、1 つだけにする
                d.deleteRecursively()
                d.mkdirs()
                val tmp = File(d, "$FILE_NAME.part")
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = true
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                try {
                    if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
                    val total = conn.contentLengthLong
                    var done = 0L
                    var lastPost = 0L
                    conn.inputStream.use { input ->
                        tmp.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                if (canceled) throw InterruptedException()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                val now = System.currentTimeMillis()
                                if (now - lastPost > 150) {
                                    lastPost = now
                                    val d0 = done
                                    main.post {
                                        if (total > 0) {
                                            bar.isIndeterminate = false
                                            bar.progress = (d0 * 1000 / total).toInt()
                                        }
                                        label.text = "ダウンロードしています… ${mb(d0)}" + if (total > 0) " / ${mb(total)}" else ""
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    conn.disconnect()
                }
                if (!tmp.renameTo(file)) throw IllegalStateException("rename")
                if (!isValid(app, file, version)) {
                    file.delete()
                    throw IllegalStateException("APK の中身がちがいます")
                }
                Prefs(app).downloadedVersion = version
                ok = true
            } catch (e: InterruptedException) {
                // やめたときは、途中までのファイルも消す
                dir(app).deleteRecursively()
            } catch (e: Exception) {
                Log.w(TAG, "download", e)
                dir(app).deleteRecursively()
            }
            main.post {
                downloading = false
                try {
                    dialog.dismiss()
                } catch (e: Exception) {
                    // 画面がもう閉じている
                }
                when {
                    canceled -> Toast.makeText(app, "やめました（途中までのファイルは消しました）", Toast.LENGTH_SHORT).show()
                    ok -> install(if (activity.isFinishing || activity.isDestroyed) null else activity, file, app)
                    else -> Toast.makeText(app, "ダウンロードできませんでした。インターネットにつながっているか確かめてください", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    /** ダウンロードしたものが、このアプリの、思っている版の APK か確かめる */
    private fun isValid(context: Context, file: File, version: String): Boolean {
        val pi = context.packageManager.getPackageArchiveInfo(file.path, 0) ?: return false
        return pi.packageName == context.packageName && pi.versionName == version
    }

    private fun install(activity: Activity, file: File) = install(activity, file, activity.applicationContext)

    private fun install(activity: Activity?, file: File, app: Context) {
        // はじめの 1 回だけ、「このアプリからのインストール」を許可してもらう
        if (!app.packageManager.canRequestPackageInstalls()) {
            if (activity == null) {
                Toast.makeText(app, "アプリを開いて、もう一度「アップデート」を押してください", Toast.LENGTH_LONG).show()
                return
            }
            pendingInstall = file
            AlertDialog.Builder(activity)
                .setTitle("インストールの許可")
                .setMessage("アップデートを入れるために、「このアプリからのインストールを許可」をオンにしてください。オンにしてこの画面に戻ると、インストールが始まります。")
                .setPositiveButton("設定を開く") { _, _ ->
                    try {
                        activity.startActivity(
                            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}")),
                        )
                    } catch (e: Exception) {
                        Toast.makeText(app, "設定を開けませんでした", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("あとで") { _, _ -> pendingInstall = null }
                .show()
            return
        }
        pendingInstall = null
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            (activity ?: app).startActivity(i)
        } catch (e: Exception) {
            Log.w(TAG, "install", e)
            Toast.makeText(app, "インストールの画面を開けませんでした", Toast.LENGTH_LONG).show()
        }
    }

    /** 設定画面に戻ってきたとき：インストールの許可が取れていたら、続きを始める */
    fun onResume(activity: Activity) {
        val f = pendingInstall ?: return
        if (activity.packageManager.canRequestPackageInstalls() && f.exists()) install(activity, f)
    }

    private fun openPage(context: Context, url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Toast.makeText(context, "画面を開けませんでした", Toast.LENGTH_SHORT).show()
        }
    }

    fun mb(bytes: Long) = String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
}
