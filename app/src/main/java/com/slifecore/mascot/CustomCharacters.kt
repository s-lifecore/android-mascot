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
 * 種類：1 枚の画像（目と口の位置をタップ）・表情の差分の画像（ふつう／目を閉じた／口を開けた）・
 * 動く画像（GIF・WebP。Android 9 以降）。Live2D と 3D は準備中。
 */
object CustomCharacters {
    private const val TAG = "CustomCharacters"
    const val GROUP = "マイキャラ"
    const val DIR = "custom"
    private const val MAX_HEIGHT = 560
    private const val DEFAULT_LASH = "#3a2f3d"

    private var cache: List<CharacterInfo>? = null

    /** マイキャラが変わるたびに増える（出ているキャラを読みなおすかどうかの目印） */
    @Volatile var revision = 0
        private set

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
        revision++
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
        var bmp = decode(context, uri) ?: return null
        if (removeBg) removeBackground(bmp)
        bmp = trim(bmp) ?: return null
        bmp = fitHeight(bmp)
        dir(context).mkdirs()
        File(dir(context), "$key.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bmp
    }

    /** 画像を読む（大きすぎる画像は 1200px くらいまで縮めて読む）。書きかえられる形で返す */
    private fun decode(context: Context, uri: Uri): Bitmap? {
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
        return if (decoded.isMutable && decoded.config == Bitmap.Config.ARGB_8888) decoded else decoded.copy(Bitmap.Config.ARGB_8888, true)
    }

    private fun fitHeight(bmp: Bitmap): Bitmap {
        if (bmp.height <= MAX_HEIGHT) return bmp
        val w = (bmp.width * MAX_HEIGHT.toFloat() / bmp.height).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bmp, w, MAX_HEIGHT, true)
    }

    // ---------- 表情の差分の画像 ----------

    /**
     * 差分の画像を取り込む。uris は [ふつう, 目を閉じた（なければ null）, 口を開けた（なければ null）]。
     * すべて同じ大きさ・同じ位置で切り出す（切り替えたときに、キャラがずれないように）。
     * ふつうの画像と大きさがちがう画像は、ふつうの画像の大きさにそろえる。
     * うまくいけば [ふつう, 目を閉じた, 口を開けた] の画像を返す（ふつうの画像は必ずある）。
     */
    fun importDiff(context: Context, uris: List<Uri?>, key: String, removeBg: Boolean): List<Bitmap?>? {
        val base0 = uris.getOrNull(0)?.let { decode(context, it) } ?: return null
        val images: List<Bitmap?> = uris.mapIndexed { i, u ->
            if (i == 0) base0 else u?.let { decode(context, it) }?.let { b ->
                if (b.width == base0.width && b.height == base0.height) b
                else Bitmap.createScaledBitmap(b, base0.width, base0.height, true).copy(Bitmap.Config.ARGB_8888, true)
            }
        }
        if (removeBg) images.forEach { it?.let { b -> removeBackground(b) } }
        // すべての画像の、透明でないところを合わせた範囲で切り出す
        val box = images.filterNotNull().mapNotNull { opaqueBox(it) }.reduceOrNull { a, b ->
            android.graphics.Rect(min(a.left, b.left), min(a.top, b.top), max(a.right, b.right), max(a.bottom, b.bottom))
        } ?: return null
        val out = images.map { it?.let { b -> fitHeight(Bitmap.createBitmap(b, box.left, box.top, box.width(), box.height())) } }
        dir(context).mkdirs()
        listOf("", "_closed", "_mouth").forEachIndexed { i, suffix ->
            out.getOrNull(i)?.let { b -> File(dir(context), "$key$suffix.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
        return out
    }

    fun saveDiff(context: Context, key: String, label: String, hasClosed: Boolean, hasMouth: Boolean) {
        val json = readJson(context)
        val o = JSONObject()
            .put("label", label)
            .put("group", GROUP)
            .put("kind", KIND_DIFF)
            .put("file", "$DIR/$key.png")
        if (hasClosed) o.put("fileClosed", "$DIR/${key}_closed.png")
        if (hasMouth) o.put("fileMouth", "$DIR/${key}_mouth.png")
        json.put(key, o)
        writeJson(context, json)
    }

    // ---------- 動く画像（GIF・WebP） ----------

    /** 動く画像を読める Android か（Android 9 以降） */
    val canAnimate: Boolean get() = android.os.Build.VERSION.SDK_INT >= 28

    /** 動く画像は、この大きさまで（大きいと、メモリと電池をたくさん使うため） */
    const val MAX_ANIM_BYTES = 8L * 1024 * 1024

    /**
     * 動く画像を、そのままの形で取り込む（filesDir/custom/<key>.gif か .webp）。
     * 背景は抜かないので、背景が透明な GIF・WebP を使ってもらう。
     * うまくいけば、保存したファイルの名前（custom/〇〇）を返す。だめなら理由のことばを返す。
     */
    fun importAnim(context: Context, uri: Uri, key: String): Result<String> {
        if (!canAnimate) return Result.failure(Exception("動く画像は Android 9 以降で使えます"))
        val cr = context.contentResolver
        val type = cr.getType(uri) ?: ""
        val ext = when {
            type.contains("gif") -> "gif"
            type.contains("webp") -> "webp"
            else -> return Result.failure(Exception("GIF か WebP の画像を選んでください"))
        }
        dir(context).mkdirs()
        val f = File(dir(context), "$key.$ext")
        var size = 0L
        cr.openInputStream(uri)?.use { input ->
            f.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    size += n
                    if (size > MAX_ANIM_BYTES) {
                        out.close()
                        f.delete()
                        return Result.failure(Exception("画像が大きすぎます（8MB まで）"))
                    }
                    out.write(buf, 0, n)
                }
            }
        } ?: return Result.failure(Exception("画像を読めませんでした"))
        val d = decodeAnimation(f)
        if (d == null) {
            f.delete()
            return Result.failure(Exception("動く画像として読めませんでした"))
        }
        return Result.success("$DIR/$key.$ext")
    }

    fun saveAnim(context: Context, key: String, label: String, file: String) {
        val json = readJson(context)
        json.put(
            key,
            JSONObject()
                .put("label", label)
                .put("group", GROUP)
                .put("kind", KIND_ANIM)
                .put("file", file),
        )
        writeJson(context, json)
    }

    /** 動く画像を読む（くり返し動く Drawable）。読めなければ null */
    fun decodeAnimation(f: File): android.graphics.drawable.Drawable? {
        if (!canAnimate) return null
        return try {
            val d = android.graphics.ImageDecoder.decodeDrawable(android.graphics.ImageDecoder.createSource(f))
            (d as? android.graphics.drawable.AnimatedImageDrawable)?.repeatCount =
                android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE
            d
        } catch (e: Exception) {
            Log.w(TAG, "動く画像を読めませんでした", e)
            null
        }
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
        val r = opaqueBox(bmp) ?: return null
        return Bitmap.createBitmap(bmp, r.left, r.top, r.width(), r.height())
    }

    /** 透明でないところを囲む四角（まわりに 2px の余白）。全部透明なら null */
    private fun opaqueBox(bmp: Bitmap): android.graphics.Rect? {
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
        return android.graphics.Rect(left, top, right + 1, bottom + 1)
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
        val o = json.optJSONObject(key)
        json.remove(key)
        writeJson(context, json)
        if (o != null) filesOf(o).forEach { File(context.filesDir, it).delete() }
    }

    /** そのキャラが使っているファイル（custom/〇〇） */
    private fun filesOf(o: JSONObject) = listOf("file", "fileClosed", "fileMouth").mapNotNull { k -> o.optString(k, "").ifEmpty { null } }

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
        val json = readJson(context)
        val keep = json.keys().asSequence()
            .flatMap { k -> json.optJSONObject(k)?.let { filesOf(it) }.orEmpty().asSequence() }
            .map { it.substringAfterLast('/') }
            .toSet() + "characters.json"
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
