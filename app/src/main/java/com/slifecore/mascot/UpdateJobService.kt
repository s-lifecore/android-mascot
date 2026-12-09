package com.slifecore.mascot

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log

/**
 * キャラを出していないとき・アプリを閉じているときも、新しい版を確かめて通知する。
 * Android の予約実行（JobScheduler）で、インターネットにつながっているときに 4 時間に 1 回ほど動く
 * （電池の節約のため、Android の都合で少し遅れることがある）。スマホを再起動しても続く。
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
            android.util.Log.w("UpdateJobService", "sweep", e)
        }
        UpdateChecker.check(this, force = true) { info ->
            UpdateChecker.notifyIfNeeded(this, info)
            jobFinished(params, false)
        }
        return true // 結果は裏で待つ
    }

    override fun onStopJob(params: JobParameters): Boolean = true // 途中で止められたら、あとでやり直す

    companion object {
        private const val JOB_ID = 2001
        private const val PERIOD = 4 * 60 * 60 * 1000L

        /** 予約する（すでに予約してあれば何もしない）。アプリを開いたとき・キャラを出したときに呼ぶ */
        fun schedule(context: Context) {
            val js = context.getSystemService(JobScheduler::class.java) ?: return
            if (js.getPendingJob(JOB_ID) != null) return
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, UpdateJobService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(PERIOD)
                .setPersisted(true) // 再起動しても続ける
                .build()
            try {
                js.schedule(job)
            } catch (e: Exception) {
                Log.w("UpdateJobService", "schedule", e)
            }
        }
    }
}
