package com.slifecore.mascot

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log

/**
 * 最近使ったアプリの一覧から消された（「すべて消去」など）あと、少しして、
 * キャラを出しておきたいなら出しなおす。もう出ていれば何もしない。
 */
class RestoreJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        MascotService.restoreIfWanted(this)
        return false
    }

    override fun onStopJob(params: JobParameters): Boolean = false

    companion object {
        private const val JOB_ID = 2002

        fun schedule(context: Context, delayMs: Long = 1500) {
            val js = context.getSystemService(JobScheduler::class.java) ?: return
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, RestoreJobService::class.java))
                .setMinimumLatency(delayMs)
                .setOverrideDeadline(delayMs + 5000)
                .build()
            try {
                js.schedule(job)
            } catch (e: Exception) {
                Log.w("RestoreJobService", "schedule", e)
            }
        }
    }
}
