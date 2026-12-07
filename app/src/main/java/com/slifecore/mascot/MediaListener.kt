package com.slifecore.mascot

import android.service.notification.NotificationListenerService

/**
 * 「通知へのアクセス」を許可してもらうためだけのサービス。
 * これがあると、Spotify・YouTube Music などで再生中の曲名と再生状態を知ることができる（MediaSessionManager）。
 * 通知の中身は読まない。
 */
class MediaListener : NotificationListenerService()
