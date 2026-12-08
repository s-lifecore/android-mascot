package com.slifecore.mascot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * このアプリがアップデートされたとき（入れ替わった直後）に呼ばれる。
 * アップデートの前にキャラを出していたら、同じ様子（出す・隠す・場所・大きさ・キャラ）で出しなおす。
 */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        MascotService.restoreIfWanted(context)
        // 新しい版の確認の予約も入れなおしておく
        UpdateJobService.schedule(context)
    }
}
