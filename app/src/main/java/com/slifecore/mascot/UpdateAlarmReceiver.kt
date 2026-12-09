package com.slifecore.mascot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 新しい版を確かめる時刻（0・4・8・12・16・20 時ごろ）になったときと、スマホを再起動したときに呼ばれる。
 * 時刻になったら確かめる予約を入れ、次の時刻の目覚ましをかけなおす。
 */
class UpdateAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION) UpdateJobService.runNow(context)
        UpdateJobService.schedule(context)
    }

    companion object {
        const val ACTION = "com.slifecore.mascot.CHECK_UPDATE"
    }
}
