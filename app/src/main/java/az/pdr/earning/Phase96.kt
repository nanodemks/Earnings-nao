package az.pdr.earning

import android.content.Context
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.pow

enum class AccentMode(val key: String, val label: String) {
    WARM_PAPER("warm_paper", "ورق دافئ"),
    DYNAMIC("dynamic", "Material You"),
    PALETTE("palette", "الألوان الـ12"),
    CUSTOM("custom", "لون مخصص");

    companion object {
        fun fromKey(key: String?): AccentMode =
            entries.firstOrNull { it.key == key } ?: WARM_PAPER
    }
}

enum class MotionLevel(val code: Int, val label: String) {
    FULL(2, "كاملة"),
    SUBTLE(1, "خفيفة"),
    OFF(0, "إيقاف");

    companion object {
        fun fromCode(code: Int): MotionLevel =
            entries.firstOrNull { it.code == code } ?: FULL
    }
}

data class SwatchColor(val index: Int, val name: String, val appHex: String, val iconHex: String)

object AppColorPalette {
    const val DEFAULT_HEX = "#2C6E69"

    // Exact PALETTE, PNAMES, and ICON_PAL order from the legacy app
    val APP_HEXES = listOf(
        "#2C6E69", "#3D6A8F", "#4A7C59", "#6B5B95",
        "#A0623A", "#A14D63", "#4B5563", "#7A6A3A",
        "#FF5A5F", "#29A9E8", "#8BC34A", "#5C6BC0"
    )

    val NAMES = listOf(
        "أخضر مزرق", "أزرق", "أخضر", "بنفسجي",
        "بني", "وردي غامق", "رمادي", "كاكي",
        "مرجاني", "سماوي", "أخضر فاتح", "نيلي"
    )

    val ICON_HEXES = listOf(
        "#26A69A", "#4A90D9", "#4CAF50", "#7E57C2",
        "#FF7043", "#EC407A", "#607D8B", "#FFB300",
        "#FF5A5F", "#29A9E8", "#8BC34A", "#5C6BC0"
    )

    val swatches: List<SwatchColor> = APP_HEXES.indices.map { i ->
        SwatchColor(i, NAMES[i], APP_HEXES[i], ICON_HEXES[i])
    }

    private val hexRegex = Regex("^#?[0-9A-Fa-f]{6}$")

    fun parseHexColor(raw: String?): Int? {
        val clean = raw?.trim().orEmpty()
        if (!hexRegex.matches(clean)) return null
        val hex = clean.removePrefix("#")
        val r = hex.substring(0, 2).toInt(16)
        val g = hex.substring(2, 4).toInt(16)
        val b = hex.substring(4, 6).toInt(16)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun formatHexColor(argb: Int): String {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return String.format(Locale.US, "#%02X%02X%02X", r, g, b)
    }

    fun paletteIndexForHex(hex: String?): Int? {
        val clean = hex?.trim()?.uppercase(Locale.US)?.let { if (it.startsWith("#")) it else "#$it" } ?: return null
        return APP_HEXES.indexOfFirst { it == clean }.takeIf { it >= 0 }
    }

    fun nearestIconIndex(argb: Int): Int {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        var bestIdx = 0
        var bestDist = Long.MAX_VALUE
        ICON_HEXES.forEachIndexed { idx, hex ->
            val target = parseHexColor(hex) ?: return@forEachIndexed
            val dr = (r - ((target ushr 16) and 0xFF)).toLong()
            val dg = (g - ((target ushr 8) and 0xFF)).toLong()
            val db = (b - (target and 0xFF)).toLong()
            val dist = dr * dr + dg * dg + db * db
            if (dist < bestDist) {
                bestDist = dist
                bestIdx = idx
            }
        }
        return bestIdx
    }

    fun resolveIconIndex(mode: AccentMode, accentHex: String, followColor: Boolean): Int {
        if (!followColor) return 0
        return when (mode) {
            AccentMode.WARM_PAPER, AccentMode.DYNAMIC -> 0
            AccentMode.PALETTE -> paletteIndexForHex(accentHex)
                ?: nearestIconIndex(parseHexColor(accentHex) ?: parseHexColor(DEFAULT_HEX)!!)
            AccentMode.CUSTOM -> nearestIconIndex(parseHexColor(accentHex) ?: parseHexColor(DEFAULT_HEX)!!)
        }
    }

    fun relativeLuminance(argb: Int): Double {
        fun channel(v: Int): Double {
            val s = v / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        val r = channel((argb ushr 16) and 0xFF)
        val g = channel((argb ushr 8) and 0xFF)
        val b = channel(argb and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    fun contrastRatio(fgArgb: Int, bgArgb: Int): Double {
        val l1 = relativeLuminance(fgArgb)
        val l2 = relativeLuminance(bgArgb)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    fun bestOnColor(bgArgb: Int): Int {
        val white = 0xFFFFFFFF.toInt()
        val nearBlack = 0xFF151515.toInt()
        return if (contrastRatio(white, bgArgb) >= contrastRatio(nearBlack, bgArgb)) white else nearBlack
    }

    fun mixRgb(aArgb: Int, bArgb: Int, ratio: Double): Int {
        val t = ratio.coerceIn(0.0, 1.0)
        val ar = (aArgb ushr 16) and 0xFF
        val ag = (aArgb ushr 8) and 0xFF
        val ab = aArgb and 0xFF
        val br = (bArgb ushr 16) and 0xFF
        val bg = (bArgb ushr 8) and 0xFF
        val bb = bArgb and 0xFF
        val r = (ar + (br - ar) * t).toInt().coerceIn(0, 255)
        val g = (ag + (bg - ag) * t).toInt().coerceIn(0, 255)
        val b = (ab + (bb - ab) * t).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun ensureReadableAccent(accentArgb: Int, surfaceArgb: Int, dark: Boolean, minRatio: Double = 4.5): Int {
        if (contrastRatio(accentArgb, surfaceArgb) >= minRatio) return accentArgb
        val target = if (dark) 0xFFFFFFFF.toInt() else 0xFF151515.toInt()
        var current = accentArgb
        for (step in 1..16) {
            current = mixRgb(accentArgb, target, step / 16.0)
            if (contrastRatio(current, surfaceArgb) >= minRatio) return current
        }
        return target
    }
}

object FontScaleUtils {
    const val MIN_PCT = 85
    const val MAX_PCT = 140
    const val DEFAULT_PCT = 100

    fun clamp(pct: Int): Int = pct.coerceIn(MIN_PCT, MAX_PCT)
    fun toMultiplier(pct: Int): Float = clamp(pct) / 100f
}

object SuggestionLimitUtils {
    const val MIN = 3
    const val MAX = 12
    const val DEFAULT = 8

    fun clamp(value: Int): Int = value.coerceIn(MIN, MAX)
}

data class LegacyAppearancePatch(
    val hasAnySetting: Boolean,
    val appliedFields: List<String>,
    val accentMode: AccentMode? = null,
    val accentHex: String? = null,
    val fontScalePct: Int? = null,
    val motionLevel: MotionLevel? = null,
    val hapticsEnabled: Boolean? = null,
    val swipeTabs: Boolean? = null,
    val searchEnabled: Boolean? = null,
    val trashAutoClean: Boolean? = null,
    val iconFollowsColor: Boolean? = null
) {
    fun applyTo(base: SettingsData): SettingsData {
        if (!hasAnySetting) return base
        return base.copy(
            accentMode = accentMode?.key ?: base.accentMode,
            accentColorHex = accentHex ?: base.accentColorHex,
            fontScalePct = fontScalePct?.let(FontScaleUtils::clamp) ?: base.fontScalePct,
            motionLevel = motionLevel?.code ?: base.motionLevel,
            hapticsEnabled = hapticsEnabled ?: base.hapticsEnabled,
            featureSwipeTabs = swipeTabs ?: base.featureSwipeTabs,
            featureSearch = searchEnabled ?: base.featureSearch,
            trashAutoClean = trashAutoClean ?: base.trashAutoClean,
            iconFollowsColor = iconFollowsColor ?: base.iconFollowsColor
        )
    }
}

object LegacyAppearanceImport {
    /**
     * Parses appearance/behavior preferences from an old app JSON backup (plain root JSON).
     * Never throws; invalid or missing fields are ignored gracefully.
     */
    fun parseFromBackupJson(plainJson: String): LegacyAppearancePatch {
        val obj = runCatching { JSONObject(plainJson.removePrefix("\uFEFF")) }.getOrNull()
            ?: return LegacyAppearancePatch(false, emptyList())

        // Skip if this is already a new backup containing structured appSettings (handled natively)
        val hasAppSettings = obj.optJSONObject("appSettings") != null
        if (hasAppSettings) return LegacyAppearancePatch(false, emptyList())

        val fields = mutableListOf<String>()
        var accentMode: AccentMode? = null
        var accentHex: String? = null
        var fontScalePct: Int? = null
        var motionLevel: MotionLevel? = null
        var hapticsEnabled: Boolean? = null
        var swipeTabs: Boolean? = null
        var searchEnabled: Boolean? = null
        var trashAutoClean: Boolean? = null
        var iconFollowsColor: Boolean? = null

        val useSys = if (obj.has("sys")) obj.optBoolean("sys", false) else null
        val rawColor = if (obj.has("color")) obj.optString("color", "") else ""
        val parsedColor = AppColorPalette.parseHexColor(rawColor)

        if (useSys == true) {
            accentMode = AccentMode.DYNAMIC
            fields += "Material You"
        } else if (parsedColor != null) {
            val formatted = AppColorPalette.formatHexColor(parsedColor)
            val isDefault = formatted == AppColorPalette.DEFAULT_HEX
            accentMode = when {
                isDefault && useSys == null -> AccentMode.PALETTE
                AppColorPalette.paletteIndexForHex(formatted) != null -> AccentMode.PALETTE
                else -> AccentMode.CUSTOM
            }
            accentHex = formatted
            fields += "اللون"
        }

        if (obj.has("fsv")) {
            val fsv = obj.optDouble("fsv", Double.NaN)
            if (!fsv.isNaN() && fsv > 0.0) {
                fontScalePct = FontScaleUtils.clamp(Math.round(fsv).toInt())
                fields += "حجم الخط"
            }
        }

        if (obj.has("search")) {
            searchEnabled = obj.optBoolean("search", true)
            fields += "البحث"
        }

        if (obj.has("trashAuto")) {
            trashAutoClean = obj.optBoolean("trashAuto", true)
            fields += "التفريغ التلقائي للسلة"
        }

        val prefs = obj.optJSONObject("prefs")
        if (prefs != null) {
            if (prefs.has("mo")) {
                val mo = prefs.optInt("mo", -1)
                if (mo in 0..2) {
                    motionLevel = MotionLevel.fromCode(mo)
                    fields += "الحركات"
                }
            }
            if (prefs.has("hp")) {
                hapticsEnabled = prefs.optBoolean("hp", true)
                fields += "الاهتزاز"
            }
            if (prefs.has("sw")) {
                swipeTabs = prefs.optBoolean("sw", true)
                fields += "السحب بين التبويبات"
            }
            val ic = prefs.optJSONObject("ic")
            if (ic != null && ic.has("follow")) {
                iconFollowsColor = ic.optBoolean("follow", true)
                fields += "لون الأيقونة"
            }
        }

        return LegacyAppearancePatch(
            hasAnySetting = fields.isNotEmpty(),
            appliedFields = fields,
            accentMode = accentMode,
            accentHex = accentHex,
            fontScalePct = fontScalePct,
            motionLevel = motionLevel,
            hapticsEnabled = hapticsEnabled,
            swipeTabs = swipeTabs,
            searchEnabled = searchEnabled,
            trashAutoClean = trashAutoClean,
            iconFollowsColor = iconFollowsColor
        )
    }
}

object ErrorLog {
    private const val PREF_KEY = "last_error_log"
    private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)

    fun record(context: Context, area: String, error: Throwable?) {
        val msg = error?.message?.take(400) ?: error?.javaClass?.simpleName ?: "Unknown error"
        recordMessage(context, area, msg)
    }

    fun recordMessage(context: Context, area: String, message: String) {
        runCatching {
            val stamp = Instant.now().atZone(ZoneId.systemDefault()).format(fmt)
            val entry = "[$stamp] $area: ${message.take(500)}"
            context.applicationContext
                .getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_KEY, entry)
                .apply()
        }
    }

    fun read(context: Context): String = runCatching {
        context.applicationContext
            .getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
            .getString(PREF_KEY, "")
            .orEmpty()
    }.getOrDefault("")

    fun clear(context: Context) {
        runCatching {
            context.applicationContext
                .getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
                .edit()
                .remove(PREF_KEY)
                .apply()
        }
    }
}
