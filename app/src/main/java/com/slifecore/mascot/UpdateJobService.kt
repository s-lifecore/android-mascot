package com.slifecore.mascot

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import java.util.Calendar

/**
 * キャラを出していないとき・アプリを閉じているときも、新しい版を確かめて通知する（ついでにおそうじもする）。
 *
 * 毎日 0・4・8・12・16・20 時ごろに確かめる。
 * - 時刻になったら（AlarmManager。電池のため 15 分ほどの幅がある）UpdateAlarmReceiver が呼ばれ、
 *   インターネットにつながったらすぐ動く 1 回きりの予約（JobScheduler）を入れて、次の時刻の目覚ましをかけなおす
 * - 夜中（0〜8 時）に見つかった新しい版は、その場では鳴らさず、8 時の確認のときに知らせる（UpdateChecker.notifyIfNeeded）
 * - スマホを再起動したら、目覚ましをかけなおす（UpdateAlarmReceiver が BOOT_COMPLETED を受ける）
 */
class UpdateJobService : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        // ついでに、おそうじ（アップデート用のファイルを消したら、次にアプリを開いたときに知らせる）
        try {
            val r = Housekeeping.sweep(this)
            if (r.apk > 0) {
                val p = Prefs(this)
                p.cleanedWhileAway = p.cleanedWhileAway + r.apk
            }
        } catch (e: Exception) {
            Log.w(TAG, "sweep", e)
        }
        UpdateChecker.check(this, force = true) { info ->
            UpdateChecker.notifyIfNeeded(this, info)
            jobFinished(params, false)
        }
        return true // 結果は裏で待つ
    }

    override fun onStopJob(params: JobParameters): Boolean = true // 途中で止められたら、あとでやり直す

    companion object {
        private const val TAG = "UpdateJobService"
        /** 前の版の「4 時間に 1 回」の予約（もう使わないので消す） */
        private const val OLD_PERIODIC_JOB_ID = 2001
        private const val JOB_ID = 2002
        /** 確かめる時刻 */
        val HOURS = intArrayOf(0, 4, 8, 12, 16, 20)
        private const val WINDOW = 15 * 60 * 1000L

        /**
         * 次の確認の時刻に目覚ましをかける（かけなおしても 1 つだけ）。
         * アプリを開いたとき・キャラを出したとき・アップデートのあと・再起動のあとに呼ぶ。
         */
        fun schedule(context: Context) {
            val js = context.getSystemService(JobScheduler::class.java)
            if (js?.getPendingJob(OLD_PERIODIC_JOB_ID) != null) js.cancel(OLD_PERIODIC_JOB_ID)
            val am = context.getSystemService(AlarmManager::class.java) ?: return
            val next = nextSlot(System.currentTimeMillis())
            try {
                // 時刻ぴったりにする権限はいらない（15 分ほどの幅の中で、Android がまとめて起こす）
                am.setWindow(AlarmManager.RTC_WAKEUP, next, WINDOW, alarmIntent(context))
            } catch (e: Exception) {
                Log.w(TAG, "setWindow", e)
            }
        }

        /** 目覚ましが鳴ったとき：インターネットにつながったらすぐ確かめる */
        fun runNow(context: Context) {
            val js = context.getSystemService(JobScheduler::class.java) ?: return
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, UpdateJobService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .build()
            try {
                js.schedule(job)
            } catch (e: Exception) {
                Log.w(TAG, "schedule", e)
            }
        }

        private fun alarmIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, UpdateAlarmReceiver::class.java).setAction(UpdateAlarmReceiver.ACTION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** now より後の、いちばん近い確認の時刻（今日の 0・4・8・12・16・20 時、なければ明日の 0 時） */
        fun nextSlot(now: Long): Long {
            val c = Calendar.getInstance().apply { timeInMillis = now }
            for (h in HOURS) {
                c.set(Calendar.HOUR_OF_DAY, h)
                c.set(Calendar.MINUTE, 0)
                c.set(Calendar.SECOND, 0)
                c.set(Calendar.MILLISECOND, 0)
                if (c.timeInMillis > now + 60_000) return c.timeInMillis
            }
            c.add(Calendar.DAY_OF_YEAR, 1)
            c.set(Calendar.HOUR_OF_DAY, HOURS[0])
            return c.timeInMillis
        }
    }
}
