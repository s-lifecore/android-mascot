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
    /**
     * いっしょに過ごすときのモード：MODE_MUSIC（音楽を一緒に聴く）・MODE_NOTIFY（通知を知らせる）・MODE_BOTH（どちらも）。
     */
    var mode: String
        get() = sp.getString("mode", MODE_MUSIC) ?: MODE_MUSIC
        set(v) = sp.edit().putString("mode", v).apply()

    /** 一緒に聴くモード（ほかのアプリの音楽に乗る）か */
    val listen: Boolean get() = mode == MODE_MUSIC || mode == MODE_BOTH

    /** 通知を知らせるモードか */
    val notifyMode: Boolean get() = mode == MODE_NOTIFY || mode == MODE_BOTH

    // ---------- 暮らしの動き（それぞれオン／オフ。はじめはオン） ----------

    /** 時間に合わせて過ごす（あいさつ・夜は眠そう・深夜は寝る） */
    var lifeTime: Boolean
        get() = sp.getBoolean("lifeTime", true)
        set(v) = sp.edit().putBoolean("lifeTime", v).apply()

    /** 電池に合わせて様子が変わる（充電で喜ぶ・電池が少ないと疲れる） */
    var lifeBattery: Boolean
        get() = sp.getBoolean("lifeBattery", true)
        set(v) = sp.edit().putBoolean("lifeBattery", v).apply()

    /** 休憩をすすめる */
    var lifeRest: Boolean
        get() = sp.getBoolean("lifeRest", true)
        set(v) = sp.edit().putBoolean("lifeRest", v).apply()

    /** 休憩をすすめるまでの時間（分） */
    var restMinutes: Int
        get() = sp.getInt("restMinutes", 60)
        set(v) = sp.edit().putInt("restMinutes", v).apply()

    /**
     * アプリを開いていないあいだ（0・4・8・12・16・20 時ごろの見回り）に消した、アップデート用のファイルの大きさ。
     * 次にアプリを開いたときに「消しておきました」と知らせて、0 に戻す。
     */
    var cleanedWhileAway: Long
        get() = sp.getLong("cleanedWhileAway", 0L)
        set(v) = sp.edit().putLong("cleanedWhileAway", v).apply()

    /** あいさつなど「1日1回」のことばを、最後に言った日（yyyy-MM-dd） */
    fun saidOn(key: String): String? = sp.getString("said_$key", null)
    fun markSaid(key: String, date: String) = sp.edit().putString("said_$key", date).apply()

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

    // ---------- いっしょに撮る ----------

    /** 前のカメラ（自撮り）で撮るか */
    var camFront: Boolean
        get() = sp.getBoolean("camFront", true)
        set(v) = sp.edit().putBoolean("camFront", v).apply()

    /** 撮る瞬間のポーズ：CAM_POSE_SMILE・CAM_POSE_JUMP・CAM_POSE_NONE */
    var camPose: String
        get() = sp.getString("camPose", CAM_POSE_SMILE) ?: CAM_POSE_SMILE
        set(v) = sp.edit().putString("camPose", v).apply()

    /** タイマー（秒）。0 ならすぐ */
    var camTimer: Int
        get() = sp.getInt("camTimer", 3)
        set(v) = sp.edit().putInt("camTimer", v).apply()

    /** 撮影画面のキャラの背の高さ（dp） */
    var camSizeDp: Int
        get() = sp.getInt("camSizeDp", 200)
        set(v) = sp.edit().putInt("camSizeDp", v).apply()

    /** 撮影画面のキャラの場所（写る範囲の幅・高さに対する割合）。-1 なら右下 */
    var camX: Float
        get() = sp.getFloat("camX", -1f)
        set(v) = sp.edit().putFloat("camX", v).apply()
    var camY: Float
        get() = sp.getFloat("camY", -1f)
        set(v) = sp.edit().putFloat("camY", v).apply()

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

const val CAM_POSE_SMILE = "smile"
const val CAM_POSE_JUMP = "jump"
const val CAM_POSE_NONE = "none"

const val MODE_MUSIC = "music"
const val MODE_NOTIFY = "notify"
/** どちらも：ふだんは音楽にノり、通知が来たら曲名のところに 5 秒だけ通知を出す */
const val MODE_BOTH = "both"
