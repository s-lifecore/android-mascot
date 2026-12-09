package com.slifecore.mascot

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.Calendar

/**
 * キャラと「いっしょに暮らす」ための動き。MascotService が持ち、1 秒ごとに tick() を呼ぶ。
 *
 * - 時間に合わせて過ごす：朝・昼・夕方のあいさつ、夜は眠そう、深夜にしばらくさわらないと寝る
 * - 電池に合わせて様子が変わる：充電を始めると喜ぶ、電池が少ないと疲れて「充電してね」
 * - 休憩をすすめる：画面をつけたまま決めた時間がたつと「ちょっと休憩しよう？」
 * - 通知を知らせる（モード）：通知が届いたら跳ねて「アプリ名：件名」（本文は出さない）
 *
 * キャラのことばは吹き出しで出す。いくつも重なったら順番に出す。
 */
class Life(private val context: Context, private val host: Host) {

    interface Host {
        val mascotView: MascotView?
        /** キャラが画面に出ている（隠していない）か */
        fun isShowing(): Boolean
        /** 通知などを開く（裏からでも開けるようにして送る） */
        fun sendIntent(pi: PendingIntent)
    }

    private val prefs = Prefs(context)

    // ---------- 吹き出しの順番待ち ----------

    /** loops：長い文を何回流すか（0 なら ms のあいだだけ出す） */
    private class Bubble(val text: String, val ms: Long, val onTap: (() -> Unit)?, val surprised: Boolean, val loops: Int)

    private val queue = ArrayDeque<Bubble>()

    private fun post(
        text: String,
        ms: Long = 5000,
        onTap: (() -> Unit)? = null,
        surprised: Boolean = false,
        now: Boolean = false,
        loops: Int = 0,
    ) {
        val b = Bubble(text, ms, onTap, surprised, loops)
        if (now) {
            queue.addFirst(b)
            // 通知はすぐ出す（いま話していることばより先に）
            showNext(force = true)
        } else {
            queue.addLast(b)
        }
        while (queue.size > 4) queue.removeLast()
    }

    private fun showNext(force: Boolean = false) {
        val v = host.mascotView ?: return
        if (!host.isShowing() || !screenOn) return
        if (!force && v.isSpeaking()) return
        val b = queue.removeFirstOrNull() ?: return
        v.say(b.text, b.ms, b.onTap, b.surprised, b.loops)
    }

    // ---------- 1 秒ごと ----------

    fun tick() {
        val v = host.mascotView ?: return
        val musicBusy = MusicState.singing || MusicState.grooving
        if (prefs.lifeTime) greetings()
        if (prefs.lifeRest) restCheck()
        v.mood = when {
            musicBusy -> MascotView.Mood.NORMAL
            prefs.lifeTime && isDeepNight() && v.idleMs() > 3 * 60_000L -> MascotView.Mood.ASLEEP
            prefs.lifeTime && isLateNight() && v.idleMs() > 10 * 60_000L -> MascotView.Mood.ASLEEP
            prefs.lifeBattery && batteryLevel in 0..15 && !charging -> MascotView.Mood.TIRED
            prefs.lifeTime && isLateNight() -> MascotView.Mood.SLEEPY
            else -> MascotView.Mood.NORMAL
        }
        // 寝ているあいだは話さない（起きたら順番に）
        if (v.mood != MascotView.Mood.ASLEEP) showNext()
    }

    // ---------- 時間に合わせて過ごす ----------

    private fun hour() = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    private fun isLateNight() = hour().let { it >= 23 || it < 5 }
    private fun isDeepNight() = hour() in 1..4

    private fun greetings() {
        if (!screenOn || !host.isShowing()) return
        val h = hour()
        val today = Characters.today()
        fun once(key: String, text: String) {
            if (prefs.saidOn(key) == today) return
            prefs.markSaid(key, today)
            post(text)
        }
        when (h) {
            in 5..9 -> once("morning", "おはよう！今日もいっしょにがんばろうね ☀️")
            in 12..13 -> once("noon", "おひるごはん、もう食べた？ 🍙")
            in 18..20 -> once("evening", "今日もおつかれさま 🌙")
            23 -> once("night", "そろそろ寝る時間かも… 💤")
        }
    }

    /** 寝ているところを起こされたとき */
    fun onWokeUp() {
        post("…はっ！ねてないよ 💦", 3500, surprised = true, now = true)
    }

    // ---------- 電池に合わせて様子が変わる ----------

    private var batteryLevel = -1
    private var charging = false
    private var warnedAt = 101 // 最後に「充電してね」と言った残り（%）
    private var saidFull = false
    private var lastPlugSaid = 0L

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_BATTERY_CHANGED -> onBattery(i)
                Intent.ACTION_POWER_CONNECTED -> onPlug(true)
                Intent.ACTION_POWER_DISCONNECTED -> onPlug(false)
            }
        }
    }

    private fun onBattery(i: Intent) {
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level < 0 || scale <= 0) return
        batteryLevel = level * 100 / scale
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        if (!prefs.lifeBattery) return
        if (charging) {
            warnedAt = 101
            if (batteryLevel >= 100 && !saidFull) {
                saidFull = true
                post("満タンになったよ！ 🔋✨")
            }
            return
        }
        saidFull = false
        // 20% と 10% と 5% で 1 回ずつ
        val step = listOf(20, 10, 5).firstOrNull { batteryLevel <= it && warnedAt > it } ?: return
        warnedAt = step
        post(if (step >= 20) "電池が残り${batteryLevel}%だよ。充電してね 🔋" else "電池が${batteryLevel}%しかないよ…充電して〜 🪫", 6000)
    }

    private fun onPlug(connected: Boolean) {
        charging = connected
        if (!prefs.lifeBattery || !connected) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastPlugSaid < 60_000) return // 抜き差しをくり返しても、何度も言わない
        lastPlugSaid = now
        post("充電ありがとう！ ⚡", 3500)
    }

    // ---------- 休憩をすすめる ----------

    private var screenOn = true
    private var usingSince = SystemClock.elapsedRealtime() // 画面をつけて使い始めた時刻
    private var screenOffAt = 0L
    private var lastRestSaid = 0L

    fun onScreen(on: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (on) {
            // 2 分以上画面を消していたら、休んだとみなして数えなおす
            if (screenOffAt > 0 && now - screenOffAt > 2 * 60_000L) {
                usingSince = now
                lastRestSaid = 0
            }
        } else {
            screenOffAt = now
        }
        screenOn = on
    }

    private fun restCheck() {
        if (!screenOn) return
        val now = SystemClock.elapsedRealtime()
        val span = prefs.restMinutes * 60_000L
        if (now - usingSince < span) return
        if (lastRestSaid > 0 && now - lastRestSaid < span) return
        lastRestSaid = now
        val minutes = (now - usingSince) / 60_000L
        post("スマホを使い始めて${minutes}分たったよ。ちょっと休憩しよう？ ☕", 7000)
    }

    // ---------- 通知を知らせる ----------

    /** 通知ごとの、最後に知らせた時刻と、その通知の時刻（Notification.when） */
    private class Seen(val at: Long, val postedWhen: Long)

    private val recentKeys = HashMap<String, Seen>()

    /** MediaListener から呼ばれる（通知を知らせるモードのとき） */
    fun onNotification(sbn: StatusBarNotification, appName: String, messenger: Boolean) {
        if (!prefs.notifyMode) return
        val n = sbn.notification ?: return
        val now = SystemClock.elapsedRealtime()
        val call = messenger && n.category == Notification.CATEGORY_CALL
        val last = recentKeys[sbn.key]
        val skip = when {
            last == null -> false
            // 着信：鳴っているあいだに何度も更新されるので、1 分は知らせなおさない
            call -> now - last.at < 60_000
            // メッセージアプリ：同じトークの通知に新しいメッセージが来たら（通知の時刻が変わったら）知らせる。
            // 時刻が同じなら、既読などで更新されただけなので知らせない
            messenger -> last.postedWhen == n.`when` || now - last.at < 1500
            // そのほか：同じ通知が更新されただけのときは、10 秒は知らせなおさない
            else -> now - last.at < 10_000
        }
        recentKeys[sbn.key] = Seen(now, n.`when`)
        // 古い記録は捨てる（ずっと増えていかないように）
        if (recentKeys.size > 20) recentKeys.entries.removeAll { now - it.value.at > 10 * 60_000 }
        if (recentKeys.size > 100) recentKeys.clear()
        if (skip) return

        // 件名（タイトル）だけを使う。本文は出さない
        val title = n.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
            ?: n.extras?.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.trim()
        // ロック画面で「内容を隠す」にしている通知は、アプリ名だけ
        val secret = n.visibility == Notification.VISIBILITY_SECRET
        val icon = if (call) "📞" else "📩"
        val text = when {
            call && !title.isNullOrBlank() && !secret -> "$icon $appName：${title}から電話だよ"
            call -> "$icon ${appName}で電話がきてるよ"
            !title.isNullOrBlank() && !secret -> "$icon $appName：$title"
            else -> "$icon ${appName}から通知がきたよ"
        }
        val pi = n.contentIntent
        // 長い通知は 2 周流してから、短い通知は 5 秒出してから消える
        // （音楽にノっているときは、曲名のところに出て、終わったら曲名に戻る）
        post(text, 5000, onTap = pi?.let { { host.sendIntent(it) } }, surprised = true, now = true, loops = 2)
    }

    // ---------- はじめ・おわり ----------

    fun start() {
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        // 電池の様子は、登録したときにすぐ 1 回届く（いまの残り）。そのときは何も言わない
        val sticky = ContextCompat.registerReceiver(context, batteryReceiver, f, ContextCompat.RECEIVER_NOT_EXPORTED)
        if (sticky != null) {
            val level = sticky.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = sticky.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (level >= 0 && scale > 0) {
                batteryLevel = level * 100 / scale
                val status = sticky.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
                // 起動したときにすでに少なければ、その段階では言わない（次の段階から）
                warnedAt = listOf(20, 10, 5).lastOrNull { batteryLevel <= it } ?: 101
                saidFull = batteryLevel >= 100
            }
        }
    }

    fun stop() {
        try {
            context.unregisterReceiver(batteryReceiver)
        } catch (e: IllegalArgumentException) {
            Log.w("Life", "unregister", e)
        }
    }

    companion object {
        /** 裏から通知などを開くときに付ける設定（Android 14 以降で必要） */
        fun backgroundStartOptions() = if (Build.VERSION.SDK_INT >= 34) {
            @Suppress("DEPRECATION")
            ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                .toBundle()
        } else {
            null
        }
    }
}
