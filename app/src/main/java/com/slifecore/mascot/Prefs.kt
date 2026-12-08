package com.slifecore.mascot

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 自分で追加した曲（ファイルの場所と表示名） */
data class Song(val uri: String, val name: String)

/** 設定の保存場所 */
class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("mascot", Context.MODE_PRIVATE)

    var charMode: String
        get() = sp.getString("charMode", "daily") ?: "daily"
        set(v) = sp.edit().putString("charMode", v).apply()
    var charFixed: String?
        get() = sp.getString("charFixed", null)
        set(v) = sp.edit().putString("charFixed", v).apply()
    var overrideDate: String?
        get() = sp.getString("overrideDate", null)
        set(v) = sp.edit().putString("overrideDate", v).apply()
    var overrideName: String?
        get() = sp.getString("overrideName", null)
        set(v) = sp.edit().putString("overrideName", v).apply()

    /** 一緒に聴くモード（ほかのアプリの音楽に乗る）。最初からオン */
    var listen: Boolean
        get() = sp.getBoolean("listen", true)
        set(v) = sp.edit().putBoolean("listen", v).apply()

    /** キャラの背の高さ（dp） */
    var sizeDp: Int
        get() = sp.getInt("sizeDp", 150)
        set(v) = sp.edit().putInt("sizeDp", v).apply()

    /** 画面上の位置（左上の座標、px）。-1 なら右下に置く */
    var posX: Int
        get() = sp.getInt("posX", -1)
        set(v) = sp.edit().putInt("posX", v).apply()
    var posY: Int
        get() = sp.getInt("posY", -1)
        set(v) = sp.edit().putInt("posY", v).apply()

    var songs: List<Song>
        get() {
            val raw = sp.getString("songs", null) ?: return emptyList()
            return try {
                val arr = JSONArray(raw)
                (0 until arr.length()).map {
                    val o = arr.getJSONObject(it)
                    Song(o.getString("uri"), o.getString("name"))
                }
            } catch (e: Exception) {
                emptyList()
            }
        }
        set(list) {
            val arr = JSONArray()
            list.forEach { arr.put(JSONObject().put("uri", it.uri).put("name", it.name)) }
            sp.edit().putString("songs", arr.toString()).apply()
        }

    /** ダブルタップしたときの動き（はじめは音楽の再生／一時停止） */
    var doubleTapAction: GestureAction
        get() = GestureAction.of(sp.getString("doubleTap", null), GestureAction.PLAY_PAUSE)
        set(v) = sp.edit().putString("doubleTap", v.key).apply()

    /** 長押ししたときの動き（はじめは設定画面を開く） */
    var longPressAction: GestureAction
        get() = GestureAction.of(sp.getString("longPress", null), GestureAction.SETTINGS)
        set(v) = sp.edit().putString("longPress", v.key).apply()

    /** アプリの中でダウンロードした新しい版（入れ終わったら消すため） */
    var downloadedVersion: String?
        get() = sp.getString("downloadedVersion", null)
        set(v) = sp.edit().putString("downloadedVersion", v).apply()

    /**
     * キャラを出しておきたいか（「キャラを出す」で true、「しまう」で false）。
     * アップデートでアプリが入れ替わったあと、元の様子に戻すために使う。
     */
    var wantShown: Boolean
        get() = sp.getBoolean("wantShown", false)
        set(v) = sp.edit().putBoolean("wantShown", v).apply()

    /** キャラを隠していたか */
    var hiddenSaved: Boolean
        get() = sp.getBoolean("hiddenSaved", false)
        set(v) = sp.edit().putBoolean("hiddenSaved", v).apply()

    /** 新しい版を最後に確かめた時刻 */
    var lastUpdateCheck: Long
        get() = sp.getLong("lastUpdateCheck", 0L)
        set(v) = sp.edit().putLong("lastUpdateCheck", v).apply()

    /** 通知でお知らせ済みの版（同じ版で何度も通知しない） */
    var notifiedVersion: String?
        get() = sp.getString("notifiedVersion", null)
        set(v) = sp.edit().putString("notifiedVersion", v).apply()

    /** モーダルで「あとで」を押した版と、次に出してよい時刻 */
    var snoozedVersion: String?
        get() = sp.getString("snoozedVersion", null)
        set(v) = sp.edit().putString("snoozedVersion", v).apply()
    var snoozeUntil: Long
        get() = sp.getLong("snoozeUntil", 0L)
        set(v) = sp.edit().putLong("snoozeUntil", v).apply()
}
