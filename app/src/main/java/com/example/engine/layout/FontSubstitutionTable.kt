package com.example.engine.layout

import android.content.Context
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.example.R
import java.util.concurrent.ConcurrentHashMap

/**
 * Result of resolving a requested OOXML font family against bundled metric-compatible fonts.
 */
data class FontResolution(
    val requestedFamily: String,
    val resolvedFamily: String,
    val metricEquivalence: String,
    val typeface: Typeface,
    val isSubstituted: Boolean,
)

/**
 * Maps missing Windows / Microsoft Office font families to bundled, metrically compatible
 * open-source fonts inside `res/font/` so line breaks and pagination stay faithful on Android.
 *
 * Bundled metric matches:
 * - *Calibri* -> **Carlito** (`R.font.carlito`)
 * - *Arial* / *Liberation Sans* -> **Arimo** (`R.font.arimo`)
 * - *Times New Roman* / *Liberation Serif* -> **Tinos** (`R.font.tinos`)
 * - *Cambria* -> **Caladea** (`R.font.caladea`)
 * - *Courier New* / *Consolas* -> **JetBrains Mono** (`R.font.jetbrains_mono`)
 *
 * Note: Complex scripts (Devanagari/Hindi conjuncts, Arabic/Hebrew RTL) automatically fall back
 * through Android's HarfBuzz font chain inside `TextPaint` + `StaticLayout`.
 */
class FontSubstitutionTable(private val context: Context) {

    private data class FontTarget(
        val resId: Int,
        val displayName: String,
        val equivalenceLabel: String,
        val fallback: Typeface,
    )

    private val baseTypefaceCache = ConcurrentHashMap<Int, Typeface>()
    private val styledTypefaceCache = ConcurrentHashMap<String, Typeface>()
    private val observedSubstitutions = ConcurrentHashMap<String, String>()

    private val carlito = FontTarget(
        resId = R.font.carlito,
        displayName = "Carlito",
        equivalenceLabel = "Calibri metrics",
        fallback = Typeface.SANS_SERIF,
    )
    private val arimo = FontTarget(
        resId = R.font.arimo,
        displayName = "Arimo",
        equivalenceLabel = "Arial / Liberation Sans metrics",
        fallback = Typeface.SANS_SERIF,
    )
    private val tinos = FontTarget(
        resId = R.font.tinos,
        displayName = "Tinos",
        equivalenceLabel = "Times New Roman / Liberation Serif metrics",
        fallback = Typeface.SERIF,
    )
    private val caladea = FontTarget(
        resId = R.font.caladea,
        displayName = "Caladea",
        equivalenceLabel = "Cambria metrics",
        fallback = Typeface.SERIF,
    )
    private val jetBrainsMono = FontTarget(
        resId = R.font.jetbrains_mono,
        displayName = "JetBrains Mono",
        equivalenceLabel = "Monospace fallback",
        fallback = Typeface.MONOSPACE,
    )

    private val exactAliases: Map<String, FontTarget> = mapOf(
        // Sans-serif (Calibri family -> Carlito)
        "calibri" to carlito,
        "calibri light" to carlito,
        "carlito" to carlito,
        "segoe ui" to carlito,
        "candara" to carlito,
        "aptos" to carlito,
        // Sans-serif (Arial / Liberation Sans -> Arimo)
        "arial" to arimo,
        "arial narrow" to arimo,
        "helvetica" to arimo,
        "helvetica neue" to arimo,
        "liberation sans" to arimo,
        "arimo" to arimo,
        "verdana" to arimo,
        "tahoma" to arimo,
        "roboto" to arimo,
        // Serif (Times New Roman / Liberation Serif -> Tinos)
        "times new roman" to tinos,
        "times" to tinos,
        "liberation serif" to tinos,
        "tinos" to tinos,
        "palatino" to tinos,
        "garamond" to tinos,
        // Serif (Cambria -> Caladea)
        "cambria" to caladea,
        "caladea" to caladea,
        "georgia" to caladea,
        "constantia" to caladea,
        // Monospace
        "courier new" to jetBrainsMono,
        "courier" to jetBrainsMono,
        "consolas" to jetBrainsMono,
        "liberation mono" to jetBrainsMono,
        "lucida console" to jetBrainsMono,
        "jetbrains mono" to jetBrainsMono,
    )

    /**
     * Resolves [requestedFamily] with bold/italic flags into a cached Android [Typeface].
     */
    fun resolve(
        requestedFamily: String?,
        bold: Boolean = false,
        italic: Boolean = false,
    ): FontResolution {
        val rawName = requestedFamily?.trim().takeUnless { it.isNullOrEmpty() } ?: "Calibri"
        val normalized = rawName.lowercase()

        val target = exactAliases[normalized] ?: when {
            normalized.contains("mono") || normalized.contains("courier") || normalized.contains("console") -> jetBrainsMono
            normalized.contains("serif") && !normalized.contains("sans") -> tinos
            normalized.contains("times") -> tinos
            normalized.contains("cambria") -> caladea
            normalized.contains("arial") || normalized.contains("helvetica") -> arimo
            else -> carlito
        }

        val isSubstituted = !normalized.equals(target.displayName, ignoreCase = true)
        if (isSubstituted) {
            observedSubstitutions[rawName] = "${target.displayName} (${target.equivalenceLabel})"
        }

        val style = when {
            bold && italic -> Typeface.BOLD_ITALIC
            bold -> Typeface.BOLD
            italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        val cacheKey = "${target.resId}_$style"
        val typeface = styledTypefaceCache.getOrPut(cacheKey) {
            val base = baseTypefaceCache.getOrPut(target.resId) {
                try {
                    ResourcesCompat.getFont(context, target.resId) ?: target.fallback
                } catch (_: Exception) {
                    target.fallback
                }
            }
            if (style == Typeface.NORMAL) base else Typeface.create(base, style)
        }

        return FontResolution(
            requestedFamily = rawName,
            resolvedFamily = target.displayName,
            metricEquivalence = target.equivalenceLabel,
            typeface = typeface,
            isSubstituted = isSubstituted,
        )
    }

    /**
     * Returns an immutable snapshot of Windows -> bundled Android substitutions used so far.
     */
    fun activeSubstitutions(): Map<String, String> = HashMap(observedSubstitutions)

    fun clearSubstitutionReport() {
        observedSubstitutions.clear()
    }
}
