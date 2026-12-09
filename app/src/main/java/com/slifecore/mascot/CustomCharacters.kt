package com.slifecore.mascot

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PointF
import android.net.Uri
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 自分で追加したキャラ（マイキャラ）。
 *
 * - 画像は filesDir/custom/<key>.png に、高さ 560px までに縮めて保存する（元の画像が消えても使えるように）
 * - 設定は filesDir/custom/characters.json に、組み込みの characters.json と同じ形で保存する
 * - 「今日の子」（日替わり）には入らない。選んだときだけ出てくる
 *
 * いまは画像（PNG・JPG・WebP）だけ。2D（差分・動く画像・Live2D）と 3D は準備中。
 */
object CustomCharacters {
    private const val TAG = "CustomCharacters"
    const val GROUP = "マイキャラ"
    const val DIR = "custom"
    private const val MAX_HEIGHT = 560
    private const val DEFAULT_LASH = "#3a2f3d"

    private var cache: List<CharacterInfo>? = null

    private fun dir(context: Context) = File(context.filesDir, DIR)
    private fun jsonFile(context: Context) = File(dir(context), "characters.json")

    fun list(context: Context): List<CharacterInfo> {
        cache?.let { return it }
        val out = mutableListOf<CharacterInfo>()
        val json = readJson(context)
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            try {
                out += Characters.parse(key, json.getJSONObject(key), custom = true)
            } catch (e: Exception) {
                Log.w(TAG, "読めないキャラ $key", e)
            }
        }
        cache = out
        return out
    }

    private fun readJson(context: Context): JSONObject {
        val f = jsonFile(context)
        if (!f.exists()) return JSONObject()
        return try {
            JSONObject(f.readText())
        } catch (e: Exception) {
            Log.w(TAG, "characters.json を読めませんでした", e)
            JSONObject()
        }
    }

    private fun writeJson(context: Context, json: JSONObject) {
        dir(context).mkdirs()
        val tmp = File(dir(context), "characters.json.tmp")
        tmp.writeText(json.toString(1))
        tmp.renameTo(jsonFile(context))
        cache = null
    }

    /** 次の「マイキャラ〇」の名前 */
    fun nextName(context: Context): String {
        val used = list(context).map { it.label }.toSet()
        var i = 1
        while ("マイキャラ$i" in used) i++
        return "マイキャラ$i"
    }

    // ---------- 画像を取り込む ----------

    /**
     * 画像を取り込んで、filesDir/custom/<key>.png に保存する（まだ一覧には入れない）。
     * removeBg なら、まわりの白っぽい（四すみと同じ色の）背景を透明にする。
     * うまくいけば保存した画像を返す。重いので、裏のスレッドで呼ぶこと。
     */
    fun importImage(context: Context, uri: Uri, key: String, removeBg: Boolean): Bitmap? {
        val cr = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1200) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        var bmp = if (decoded.isMutable && decoded.config == Bitmap.Config.ARGB_8888) decoded else decoded.copy(Bitmap.Config.ARGB_8888, true)
        if (removeBg) removeBackground(bmp)
        bmp = trim(bmp) ?: return null
        if (bmp.height > MAX_HEIGHT) {
            val w = (bmp.width * MAX_HEIGHT.toFloat() / bmp.height).roundToInt().coerceAtLeast(1)
            bmp = Bitmap.createScaledBitmap(bmp, w, MAX_HEIGHT, true)
        }
        dir(context).mkdirs()
        File(dir(context), "$key.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bmp
    }

    /** 四すみの色に近い画素を、ふちからつながっている範囲だけ透明にする */
    private fun removeBackground(bmp: Bitmap) {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val corners = intArrayOf(px[0], px[w - 1], px[(h - 1) * w], px[h * w - 1])
        // 四すみがすでに透明なら、背景はもう抜けている
        if (corners.all { Color.alpha(it) < 16 }) return
        val bg = corners.filter { Color.alpha(it) >= 16 }
        val r0 = bg.map { Color.red(it) }.average()
        val g0 = bg.map { Color.green(it) }.average()
        val b0 = bg.map { Color.blue(it) }.average()
        fun isBg(c: Int) = Color.alpha(c) < 16 ||
            (abs(Color.red(c) - r0) + abs(Color.green(c) - g0) + abs(Color.blue(c) - b0) < 60)
        val seen = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var head = 0
        var tail = 0
        fun push(i: Int) {
            if (!seen[i] && isBg(px[i])) {
                seen[i] = true
                queue[tail++] = i
            }
        }
        for (x in 0 until w) {
            push(x)
            push((h - 1) * w + x)
        }
        for (y in 0 until h) {
            push(y * w)
            push(y * w + w - 1)
        }
        while (head < tail) {
            val i = queue[head++]
            px[i] = 0
            val x = i % w
            val y = i / w
            if (x > 0) push(i - 1)
            if (x < w - 1) push(i + 1)
            if (y > 0) push(i - w)
            if (y < h - 1) push(i + w)
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
    }

    /** まわりの透明なところを切り落とす（キャラの足元が、ウィンドウの下にそろうように） */
    private fun trim(bmp: Bitmap): Bitmap? {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        var x0 = w
        var y0 = h
        var x1 = -1
        var y1 = -1
        for (y in 0 until h) for (x in 0 until w) {
            if (Color.alpha(px[y * w + x]) > 16) {
                if (x < x0) x0 = x
                if (x > x1) x1 = x
                if (y < y0) y0 = y
                if (y > y1) y1 = y
            }
        }
        if (x1 < 0) return null // 全部透明
        val pad = 2
        val left = max(0, x0 - pad)
        val top = max(0, y0 - pad)
        val right = min(w - 1, x1 + pad)
        val bottom = min(h - 1, y1 + pad)
        return Bitmap.createBitmap(bmp, left, top, right - left + 1, bottom - top + 1)
    }

    // ---------- 一覧に入れる・直す・消す ----------

    /** 目と口の位置（画像のピクセル座標）。null なら「揺れのみ」 */
    class Face(val leftEye: PointF, val rightEye: PointF, val mouth: PointF?)

    /** 取り込んだ画像を、一覧に入れる（同じ key があれば上書き） */
    fun save(context: Context, key: String, label: String, face: Face?, bmp: Bitmap) {
        val json = readJson(context)
        val o = JSONObject()
            .put("label", label)
            .put("group", GROUP)
            .put("file", "$DIR/$key.png")
        if (face != null) putFace(o, face, bmp)
        json.put(key, o)
        writeJson(context, json)
    }

    /** 目と口の位置だけ直す */
    fun updateFace(context: Context, key: String, face: Face?) {
        val json = readJson(context)
        val o = json.optJSONObject(key) ?: return
        listOf("eyes", "eyeRx", "eyeRy", "mouth", "lash", "skin").forEach { o.remove(it) }
        if (face != null) {
            val bmp = BitmapFactory.decodeFile(File(dir(context), "$key.png").path) ?: return
            putFace(o, face, bmp)
        }
        writeJson(context, json)
    }

    fun rename(context: Context, key: String, label: String) {
        val json = readJson(context)
        json.optJSONObject(key)?.put("label", label) ?: return
        writeJson(context, json)
    }

    /** 消す（画像のファイルも消す） */
    fun remove(context: Context, key: String) {
        val json = readJson(context)
        json.remove(key)
        writeJson(context, json)
        File(dir(context), "$key.png").delete()
    }

    /** 目の間の長さから目の大きさを決め、まぶたの色を目の下の肌から取る */
    private fun putFace(o: JSONObject, face: Face, bmp: Bitmap) {
        val d = hypot(face.rightEye.x - face.leftEye.x, face.rightEye.y - face.leftEye.y)
        val rx = (d * 0.27f).coerceIn(4f, 80f)
        val ry = rx * 0.85f
        o.put("eyes", JSONArray().put(point(face.leftEye)).put(point(face.rightEye)))
        o.put("eyeRx", rx.toDouble())
        o.put("eyeRy", ry.toDouble())
        face.mouth?.let { o.put("mouth", point(it)) }
        o.put("lash", DEFAULT_LASH)
        skinColor(bmp, face, rx, ry)?.let { o.put("skin", String.format("#%06x", it and 0xFFFFFF)) }
    }

    private fun point(p: PointF) = JSONArray().put(p.x.roundToInt()).put(p.y.roundToInt())

    /** 目のすぐ下の、明るい不透明な画素の色の真ん中の値 */
    private fun skinColor(bmp: Bitmap, face: Face, rx: Float, ry: Float): Int? {
        val rs = ArrayList<Int>()
        val gs = ArrayList<Int>()
        val bs = ArrayList<Int>()
        for (e in listOf(face.leftEye, face.rightEye)) {
            val y0 = (e.y + ry + 2).roundToInt()
            for (y in y0 until y0 + max(4, (ry * 0.5f).roundToInt())) {
                for (x in (e.x - rx * 0.6f).roundToInt()..(e.x + rx * 0.6f).roundToInt()) {
                    if (x !in 0 until bmp.width || y !in 0 until bmp.height) continue
                    val c = bmp.getPixel(x, y)
                    if (Color.alpha(c) < 240) continue
                    val lum = 0.3 * Color.red(c) + 0.59 * Color.green(c) + 0.11 * Color.blue(c)
                    if (lum < 150) continue
                    rs += Color.red(c)
                    gs += Color.green(c)
                    bs += Color.blue(c)
                }
            }
        }
        if (rs.size < 8) return null
        fun med(a: ArrayList<Int>) = a.sorted()[a.size / 2]
        return Color.rgb(med(rs), med(gs), med(bs))
    }

    /** 一覧にない画像ファイル（取り込みの途中でやめたものなど）を消す。おそうじから呼ぶ */
    fun prune(context: Context): Long {
        val keep = readJson(context).keys().asSequence().map { "$it.png" }.toSet() + "characters.json"
        var freed = 0L
        dir(context).listFiles()?.forEach { f ->
            if (f.name !in keep) {
                freed += f.length()
                f.delete()
            }
        }
        return freed
    }
}
