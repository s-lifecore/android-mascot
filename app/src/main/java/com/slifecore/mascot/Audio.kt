package com.slifecore.mascot

import android.media.audiofx.Visualizer
import android.os.SystemClock
import android.util.Log
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * いま鳴っている音の様子。音を調べる側（MascotService）が書き、キャラ（MascotView）が毎フレーム読む。
 */
object MusicState {
    /** 自分の曲を流して歌っている */
    @Volatile var singing = false
    /** 一緒に聴くモードで、ほかのアプリの音楽に乗っている */
    @Volatile var grooving = false
    /** 本物の音のデータが届いている（false なら、それらしいリズムで動く） */
    @Volatile var live = false

    /** 音の大きさ 0〜1（曲ごとの音量差はならしてある） */
    @Volatile var level = 0f
    /** 歌声が出た瞬間の強さ 0〜1 */
    @Volatile var voice = 0f
    @Volatile var rms = 0f
    /** 拍が来るたびに 1 増える */
    @Volatile var beatCount = 0
    /** 最後に音が鳴っていた時刻（uptimeMillis） */
    @Volatile var lastLoudAt = 0L

    /** 頭の上の吹き出し（曲名など） */
    @Volatile var label: String? = null

    fun clearAudio() {
        level = 0f
        voice = 0f
        rms = 0f
    }
}

/**
 * 音の解析。デスクトップ版 renderer.js の analyze() を Visualizer 用に移したもの。
 * Visualizer は 1 秒に 20 回くらいしかデータをくれないので、ならし方の係数をそのぶん大きくしている。
 */
class AudioMeter {
    private var peak = 0.05f
    private var bassAvg = 0f
    private var lastBeat = 0L
    private var vFast = -1f
    private var vSlow = -1f
    private var rms = 0f

    data class Frame(val rms: Float, val level: Float, val beat: Boolean, val voice: Float)

    fun onWave(wave: ByteArray) {
        if (wave.isEmpty()) return
        var sum = 0.0
        for (b in wave) {
            val v = ((b.toInt() and 0xFF) - 128) / 128.0
            sum += v * v
        }
        rms = sqrt(sum / wave.size).toFloat()
    }

    /** fft: Visualizer の形（[0]=直流, [1]=最高周波数, そのあと 実部・虚部 の組）。rate: ミリヘルツ */
    fun onFft(fft: ByteArray, rateMilliHz: Int): Frame {
        val now = SystemClock.uptimeMillis()
        val r = rms
        peak = max(r, max(peak * 0.991f, 0.02f))
        val level = if (r < 0.008f) 0f else clamp((r / peak - 0.3f) / 0.6f, 0f, 1f)

        val n = fft.size
        val bins = n / 2
        if (bins < 4) return Frame(r, level, false, 0f)
        val binHz = (rateMilliHz / 1000f) / n
        // 各周波数の強さを 0〜255 くらいにそろえる（Web Audio の getByteFrequencyData に近い目盛り）
        fun mag(k: Int): Float {
            val re = fft[2 * k].toFloat()
            val im = fft[2 * k + 1].toFloat()
            return min(255f, 20f * log10(1f + hypot(re, im)) * 5.6f)
        }

        // 拍：低音（〜150Hz）が急に強くなった瞬間
        val hi = clampInt((150f / binHz).roundToInt(), 1, bins - 1)
        var bass = 0f
        for (k in 1..hi) bass += mag(k)
        bass /= hi
        val beat = r >= 0.008f && bass > 70f && bass > bassAvg * 1.18f && now - lastBeat > 280
        if (beat) lastBeat = now
        bassAvg = bassAvg * 0.83f + bass * 0.17f

        // 歌声のあたり（300〜3000Hz）の強さの「変化」。伴奏で口が開きっぱなしにならないように
        val v0 = clampInt((300f / binHz).roundToInt(), 1, bins - 1)
        val v1 = clampInt((3000f / binHz).roundToInt(), v0, bins - 1)
        var vocal = 0f
        for (k in v0..v1) vocal += mag(k)
        vocal /= (v1 - v0 + 1)
        vFast = if (vFast < 0) vocal else vFast * 0.2f + vocal * 0.8f
        vSlow = if (vSlow < 0) vocal else vSlow * 0.91f + vocal * 0.09f
        val voice = if (r < 0.008f) 0f else clamp((vFast - vSlow * 0.97f) / (vSlow * 0.18f + 2f), 0f, 1f)
        return Frame(r, level, beat, voice)
    }
}

/**
 * Visualizer で音を拾う。session = 0 で端末全体の音（ほかのアプリの音楽）、
 * MediaPlayer の audioSessionId を渡すとその曲だけを調べる。
 * 音の大きさと拍を調べるだけで、録音や保存はしない。
 */
class Analyzer(session: Int, private val onFrame: (AudioMeter.Frame) -> Unit) {
    private val viz = Visualizer(session)
    private val meter = AudioMeter()

    init {
        try {
            viz.setEnabled(false)
            val range = Visualizer.getCaptureSizeRange()
            viz.setCaptureSize(min(1024, range[1]).coerceAtLeast(range[0]))
            viz.setScalingMode(Visualizer.SCALING_MODE_NORMALIZED)
            viz.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(v: Visualizer?, waveform: ByteArray?, samplingRate: Int) {
                        if (waveform != null) meter.onWave(waveform)
                    }

                    override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, samplingRate: Int) {
                        if (fft != null) onFrame(meter.onFft(fft, samplingRate))
                    }
                },
                Visualizer.getMaxCaptureRate(),
                true,
                true,
            )
            viz.setEnabled(true)
        } catch (e: RuntimeException) {
            viz.release()
            throw e
        }
    }

    fun release() {
        try {
            viz.setEnabled(false)
        } catch (e: RuntimeException) {
            Log.w("Analyzer", "disable", e)
        }
        viz.release()
    }

    companion object {
        /** 作れなかったとき（権限がない・端末が対応していない）は null */
        fun tryCreate(session: Int, onFrame: (AudioMeter.Frame) -> Unit): Analyzer? = try {
            Analyzer(session, onFrame)
        } catch (e: Throwable) {
            Log.w("Analyzer", "Visualizer($session) を作れませんでした", e)
            null
        }
    }
}

fun clamp(v: Float, a: Float, b: Float) = max(a, min(b, v))
fun clampInt(v: Int, a: Int, b: Int) = max(a, min(b, v))
fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
