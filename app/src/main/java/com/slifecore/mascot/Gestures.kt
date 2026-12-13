package com.slifecore.mascot

/** キャラをさわったときの種類 */
enum class Gesture { DOUBLE_TAP, LONG_PRESS }

/**
 * ダブルタップ・長押しに割り当てられる動き。
 * key は設定の保存に使うので、あとから変えないこと（label は変えてよい）。
 */
enum class GestureAction(val key: String, val label: String) {
    NONE("none", "なにもしない"),
    SETTINGS("settings", "設定画面を開く"),
    PLAY_PAUSE("playPause", "音楽の再生／一時停止"),
    NEXT("next", "次の曲へ"),
    PREV("prev", "前の曲へ"),
    OPEN_PLAYER("openPlayer", "流れている音楽のアプリを開く"),
    RANDOM("random", "キャラをランダムで替える"),
    CAMERA("camera", "キャラといっしょに撮る"),
    HIDE("hide", "キャラを隠す"),
    ;

    companion object {
        fun of(key: String?, fallback: GestureAction) = entries.firstOrNull { it.key == key } ?: fallback
    }
}
