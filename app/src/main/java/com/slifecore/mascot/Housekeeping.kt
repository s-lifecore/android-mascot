package com.slifecore.mascot

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import java.io.File

/**
 * このアプリが使う容量が、使っているうちに増えていかないようにする「おそうじ」。
 *
 * このアプリがファイルを置くのは、アップデート用の APK（filesDir/updates、1 つだけ）だけ。
 * 念のため、次のものも片づける：
 * - キャッシュ（cacheDir・codeCacheDir の外のもの）：このアプリは使わないので、あれば全部消す
 * - filesDir の、このアプリが知らないファイル・フォルダ
 * - 「曲を歌わせる」で外した曲の読み取りの許可（Android 側にたまっていくため）
 *
 * アプリを開いたとき（MainActivity）と、0・4・8・12・16・20 時ごろの見回り（UpdateJobService）で呼ぶ。
 */
object Housekeeping {
    private const val TAG = "Housekeeping"

    /** filesDir に置いてよいもの（これ以外は消す）。profileinstaller は Android の部品が置く小さな印 */
    private fun known(name: String) = name == "updates" || name == CustomCharacters.DIR || name.startsWith("profileinstaller")

    /** apk：使い終わったアップデート用のファイルを消した大きさ、other：それ以外（キャッシュなど） */
    data class Result(val apk: Long, val other: Long)

    /** おそうじする */
    fun sweep(context: Context): Result {
        val apk = ApkUpdater.cleanup(context)
        var other = 0L
        other += clearDir(context.cacheDir)
        context.externalCacheDir?.let { other += clearDir(it) }
        context.filesDir.listFiles()?.forEach { f ->
            if (!known(f.name)) other += delete(f)
        }
        // 自分のキャラ：一覧にない画像（取り込みの途中でやめたものなど）を消す
        other += CustomCharacters.prune(context)
        releaseUnusedSongPermissions(context)
        if (apk + other > 0) Log.i(TAG, "おそうじ：APK ${apk / 1024} KB・そのほか ${other / 1024} KB を消しました")
        return Result(apk, other)
    }

    /** いまこのアプリが使っている大きさ（ファイルとキャッシュ） */
    fun usedBytes(context: Context): Long =
        size(context.filesDir) + size(context.cacheDir) + (context.externalCacheDir?.let { size(it) } ?: 0L)

    /** 「曲を歌わせる」のリストにない曲の、読み取りの許可を返す */
    fun releaseUnusedSongPermissions(context: Context) {
        val keep = Prefs(context).songs.map { it.uri }.toSet()
        val cr = context.contentResolver
        for (p in cr.persistedUriPermissions) {
            if (p.uri.toString() in keep) continue
            try {
                cr.releasePersistableUriPermission(p.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: SecurityException) {
                Log.w(TAG, "release ${p.uri}", e)
            }
        }
    }

    /** 1 曲外したときに、その曲の許可をすぐ返す */
    fun releaseSong(context: Context, uri: String) {
        try {
            context.contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            // もともと許可がなかった（一時的にしか読めなかった）曲
        }
    }

    private fun clearDir(dir: File): Long {
        var freed = 0L
        dir.listFiles()?.forEach { freed += delete(it) }
        return freed
    }

    private fun delete(f: File): Long {
        val s = size(f)
        f.deleteRecursively()
        return s
    }

    private fun size(f: File): Long = if (f.isDirectory) (f.listFiles()?.sumOf { size(it) } ?: 0L) else f.length()

    fun mb(bytes: Long): String = ApkUpdater.mb(bytes)
}
