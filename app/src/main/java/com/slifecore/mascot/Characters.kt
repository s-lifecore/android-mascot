package com.slifecore.mascot

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PointF
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** キャラ1人分の設定（デスクトップ版の characters.json と同じ形） */
data class CharacterInfo(
    val key: String,
    val label: String,
    val group: String,
    val file: String,
    /** 向かって左の目・右の目の中心（画像のピクセル座標）。null なら「揺れのみ」の子 */
    val eyes: List<PointF>?,
    val eyeRx: Float,
    val eyeRy: Float,
    val mouth: PointF?,
    val lash: Int,
    /** まぶたの色（書いていなければ、両目のあいだの色を取る） */
    val skin: Int? = null,
    /** false なら、まばたきしない（もとから目を閉じている子） */
    val blink: Boolean = true,
    /** 自分で追加したキャラ（画像は filesDir の file にある） */
    val custom: Boolean = false,
    /** KIND_IMAGE（1 枚の画像）・KIND_DIFF（表情の差分の画像）・KIND_ANIM（動く画像） */
    val kind: String = KIND_IMAGE,
    /** 差分：目を閉じた画像・口を開けた画像（なければ null） */
    val fileClosed: String? = null,
    val fileMouth: String? = null,
) {
    /** まばたき・口パクをしない（目と口の位置も差分の画像もない） */
    val swayOnly: Boolean
        get() = when (kind) {
            KIND_DIFF -> fileClosed == null && fileMouth == null
            KIND_ANIM -> false
            else -> eyes == null
        }
    val menuLabel: String get() = if (swayOnly) "$label（揺れのみ）" else label

    /** 一覧に出す、動きの説明 */
    val motionLabel: String
        get() = when {
            kind == KIND_ANIM -> "動く画像"
            kind == KIND_DIFF && !swayOnly -> "差分の画像" + listOfNotNull(
                fileClosed?.let { "まばたき" },
                fileMouth?.let { "口パク" },
            ).joinToString("・", "（", "）")
            swayOnly -> "揺れのみ"
            else -> "まばたき・口パクあり"
        }
}

const val KIND_IMAGE = "image"
const val KIND_DIFF = "diff"
const val KIND_ANIM = "anim"

/** キャラの見た目（MascotView に渡す）。差分の画像・動く画像のときは、そのぶんも持つ */
class CharacterVisual(
    val base: Bitmap,
    val closed: Bitmap? = null,
    val mouth: Bitmap? = null,
    /** 動く画像（Android 9 以降）。null なら止まった画像 */
    val anim: android.graphics.drawable.Drawable? = null,
)

/**
 * キャラの一覧と「今日の子」の選び方。
 * 日替わりの決め方はデスクトップ版（main.js の dailyPick）と同じなので、
 * PC とスマホで同じ日には同じ子が出てくる（PC に自分のキャラを足していなければ）。
 */
object Characters {
    private var cache: List<CharacterInfo>? = null

    /** 組み込みのキャラ（assets/characters/characters.json）。「今日の子」はこの中から選ぶ */
    fun builtIns(context: Context): List<CharacterInfo> {
        cache?.let { return it }
        val text = context.assets.open("characters/characters.json").bufferedReader().use { it.readText() }
        val json = JSONObject(text)
        val list = mutableListOf<CharacterInfo>()
        val keys = json.keys() // 書いてある順（Android の JSONObject は順番を保つ）
        while (keys.hasNext()) {
            val key = keys.next()
            list += parse(key, json.getJSONObject(key), custom = false)
        }
        cache = list
        return list
    }

    /** 組み込みのキャラ＋自分で追加したキャラ */
    fun all(context: Context): List<CharacterInfo> = builtIns(context) + CustomCharacters.list(context)

    /** characters.json の 1 人分を読む（自分で追加したキャラも同じ形で保存している） */
    fun parse(key: String, o: JSONObject, custom: Boolean): CharacterInfo {
        run {
            val eyes = o.optJSONArray("eyes")?.let { arr ->
                (0 until arr.length()).map { i ->
                    val p = arr.getJSONArray(i)
                    PointF(p.getDouble(0).toFloat(), p.getDouble(1).toFloat())
                }
            }
            val mouth = o.optJSONArray("mouth")?.let { PointF(it.getDouble(0).toFloat(), it.getDouble(1).toFloat()) }
            val lash = try {
                Color.parseColor(o.optString("lash", "#3a2f3d"))
            } catch (e: IllegalArgumentException) {
                Color.rgb(0x3a, 0x2f, 0x3d)
            }
            return CharacterInfo(
                key = key,
                label = o.optString("label", key),
                group = o.optString("group", "そのほか"),
                file = o.getString("file"),
                eyes = if (eyes != null && eyes.size == 2) eyes else null,
                eyeRx = o.optDouble("eyeRx", 15.0).toFloat(),
                eyeRy = o.optDouble("eyeRy", 13.0).toFloat(),
                mouth = mouth,
                lash = lash,
                skin = o.optString("skin", "").takeIf { it.isNotEmpty() }?.let {
                    try {
                        Color.parseColor(it)
                    } catch (e: IllegalArgumentException) {
                        null
                    }
                },
                blink = o.optBoolean("blink", true),
                custom = custom,
                kind = o.optString("kind", KIND_IMAGE),
                fileClosed = o.optString("fileClosed", "").ifEmpty { null },
                fileMouth = o.optString("fileMouth", "").ifEmpty { null },
            )
        }
    }

    /** グループの並び：マイキャラ → 女の子 → 男の子 → どうぶつ（知らないグループはそのあと） */
    private val GROUP_ORDER = listOf(CustomCharacters.GROUP, "女の子", "男の子", "どうぶつ")

    fun groups(context: Context): List<String> =
        all(context).map { it.group }.distinct().sortedBy { g ->
            GROUP_ORDER.indexOf(g).let { if (it < 0) GROUP_ORDER.size else it }
        }

    /** グループの子を、同じ雰囲気の子が並ぶように名前と番号の順で（「元気な女の子2」は「元気な女の子10」より前） */
    fun members(context: Context, group: String): List<CharacterInfo> =
        all(context).filter { it.group == group }.sortedWith(
            compareBy({ it.label.trimEnd { c -> c.isDigit() } }, { it.label.takeLastWhile { c -> c.isDigit() }.toIntOrNull() ?: 0 }),
        )

    /** 一覧用の小さな画像（高さが heightPx くらいになるように縮めて読む） */
    fun loadThumbnail(context: Context, info: CharacterInfo, heightPx: Int): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open(context, info).use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outHeight / (sample * 2) >= heightPx) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        open(context, info).use { BitmapFactory.decodeStream(it, null, opts) }
    } catch (e: Exception) {
        null
    }

    /** 画像を開く（組み込みは assets、自分で追加したキャラは filesDir） */
    private fun open(context: Context, info: CharacterInfo): java.io.InputStream =
        if (info.custom) java.io.File(context.filesDir, info.file).inputStream()
        else context.assets.open("characters/" + info.file)

    fun find(context: Context, key: String?): CharacterInfo? = all(context).firstOrNull { it.key == key }

    /** 見た目をまとめて読む（差分の画像・動く画像も） */
    fun loadVisual(context: Context, info: CharacterInfo): CharacterVisual {
        val base = loadBitmap(context, info)
        if (!info.custom) return CharacterVisual(base)
        fun file(name: String?) = name?.let { java.io.File(context.filesDir, it) }?.takeIf { it.exists() }
        return when (info.kind) {
            KIND_DIFF -> CharacterVisual(
                base,
                closed = file(info.fileClosed)?.let { BitmapFactory.decodeFile(it.path) },
                mouth = file(info.fileMouth)?.let { BitmapFactory.decodeFile(it.path) },
            )
            KIND_ANIM -> CharacterVisual(base, anim = file(info.file)?.let { CustomCharacters.decodeAnimation(it) })
            else -> CharacterVisual(base)
        }
    }

    fun loadBitmap(context: Context, info: CharacterInfo): Bitmap =
        open(context, info).use { BitmapFactory.decodeStream(it) }
            ?: builtIns(context).first().let { b -> context.assets.open("characters/" + b.file).use { BitmapFactory.decodeStream(it) } }

    fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    /** 日付から決まる「今日の子」（FNV-1a。デスクトップ版と同じ計算） */
    fun dailyPick(names: List<String>, date: String): String {
        var h = 0x811C9DC5.toInt()
        for (ch in date) h = (h xor ch.code) * 16777619
        val u = h.toLong() and 0xFFFFFFFFL
        return names[(u % names.size).toInt()]
    }

    // ---------- 選び方（デスクトップ版の右クリック →「キャラを変える」と同じ） ----------

    fun current(context: Context): CharacterInfo {
        val list = all(context)
        val names = list.map { it.key }
        val p = Prefs(context)
        val key = when {
            p.charMode == "fixed" && p.charFixed in names -> p.charFixed
            p.overrideDate == today() && p.overrideName in names -> p.overrideName
            // 日替わりは組み込みのキャラだけから選ぶ（デスクトップ版と同じ子になるように）
            else -> dailyPick(builtIns(context).map { it.key }, today())
        }
        return list.first { it.key == key }
    }

    /** 一覧から選ぶ：固定中ならその子に固定、そうでなければ今日のあいだだけその子 */
    fun choose(context: Context, key: String) {
        val p = Prefs(context)
        if (p.charMode == "fixed") {
            p.charFixed = key
        } else {
            p.overrideDate = today()
            p.overrideName = key
        }
    }

    /** すべての子の中からランダムに選ぶ（いまの子は除く） */
    fun random(context: Context) {
        val list = all(context)
        val cur = current(context).key
        val others = list.filter { it.key != cur }
        choose(context, others.random().key)
    }

    fun setFixed(context: Context, on: Boolean) {
        val p = Prefs(context)
        if (on) {
            p.charFixed = current(context).key
            p.charMode = "fixed"
        } else {
            val keep = p.charFixed ?: current(context).key
            p.charMode = "daily"
            p.overrideDate = today()
            p.overrideName = keep
        }
    }

    fun backToDaily(context: Context) {
        val p = Prefs(context)
        p.charMode = "daily"
        p.overrideDate = null
        p.overrideName = null
    }

    fun canGoBackToDaily(context: Context): Boolean {
        val p = Prefs(context)
        return p.charMode == "fixed" || p.overrideDate == today()
    }
}
