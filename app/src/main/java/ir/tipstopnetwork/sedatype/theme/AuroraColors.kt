package ir.tipstopnetwork.sedatype.theme

import android.graphics.Color

/**
 * Design tokens for SedaType's app screens.
 *
 * v0.6: Samsung One UI tokens from the Stitch one_ui_3 design —
 * calm flat surfaces (#F9F9F9 canvas, white cards, #EEEEEE/#E8E8E8
 * container steps), primary #0061A4, primary-container (filled
 * buttons) #2196F3. The class name is kept from the Aurora era so
 * call sites do not change; values are One UI now. Dark mirrors
 * the one_ui_4 keyboard tokens.
 */
data class AuroraPalette(
    val background: Int,
    val surfaceContainerLowest: Int,
    val surfaceContainerLow: Int,
    val surfaceContainer: Int,
    val surfaceContainerHigh: Int,
    val surfaceContainerHighest: Int,
    val onSurface: Int,
    val onSurfaceVariant: Int,
    val outline: Int,
    val outlineVariant: Int,
    /** Brand blue as a *fill* (#2196F3 in both themes). */
    val primaryContainer: Int,
    /** Light tonal primary used for text/icons on dark glass (#9ECAFF dark). */
    val primary: Int,
    val onPrimary: Int,
    /** Violet fill (#5203D5 in both themes). */
    val secondaryContainer: Int,
    val secondary: Int,
    /** Electric cyan (#00DAF3 in both themes). */
    val tertiary: Int,
    val error: Int,
    /** Translucent glass fill laid over the canvas (Liquid Glass layer). */
    val glassFill: Int,
    /** 1px specular edge highlight for glass surfaces. */
    val glassEdge: Int
)

object AuroraColors {

    // ---- Raw One UI tokens (exact hex from the one_ui_* designs) ----
    const val DEEP_NAVY = "#1A1C1C"
    const val BRAND_BLUE = "#2196F3"
    const val VIOLET = "#416084"
    const val CYAN = "#0061A4"
    const val LIGHT_CANVAS = "#F9F9F9"

    val Dark = AuroraPalette(
        background = Color.parseColor("#1A1C1C"),
        surfaceContainerLowest = Color.parseColor("#1E2021"),
        surfaceContainerLow = Color.parseColor("#232526"),
        surfaceContainer = Color.parseColor("#2F3131"),
        surfaceContainerHigh = Color.parseColor("#3A3D3F"),
        surfaceContainerHighest = Color.parseColor("#45484A"),
        onSurface = Color.parseColor("#F1F1F1"),
        onSurfaceVariant = Color.parseColor("#BFC7D4"),
        outline = Color.parseColor("#89919D"),
        outlineVariant = Color.parseColor("#404752"),
        primaryContainer = Color.parseColor("#2196F3"),
        primary = Color.parseColor("#9ECAFF"),
        onPrimary = Color.parseColor("#FFFFFF"),
        secondaryContainer = Color.parseColor("#28496B"),
        secondary = Color.parseColor("#A9C9F2"),
        tertiary = Color.parseColor("#9ECAFF"),
        error = Color.parseColor("#FFB4AB"),
        glassFill = Color.parseColor("#2F3131"),
        // subtle light edge on dark cards
        glassEdge = Color.argb(56, 255, 255, 255)
    )

    val Light = AuroraPalette(
        background = Color.parseColor("#F9F9F9"),
        surfaceContainerLowest = Color.parseColor("#FFFFFF"),
        surfaceContainerLow = Color.parseColor("#F3F3F3"),
        surfaceContainer = Color.parseColor("#EEEEEE"),
        surfaceContainerHigh = Color.parseColor("#E8E8E8"),
        surfaceContainerHighest = Color.parseColor("#E2E2E2"),
        onSurface = Color.parseColor("#1A1C1C"),
        onSurfaceVariant = Color.parseColor("#404752"),
        outline = Color.parseColor("#707883"),
        outlineVariant = Color.parseColor("#BFC7D4"),
        primaryContainer = Color.parseColor("#2196F3"),
        primary = Color.parseColor("#0061A4"),
        onPrimary = Color.parseColor("#FFFFFF"),
        secondaryContainer = Color.parseColor("#D1E4FF"),
        secondary = Color.parseColor("#416084"),
        tertiary = Color.parseColor("#0061A4"),
        error = Color.parseColor("#BA1A1A"),
        glassFill = Color.parseColor("#FFFFFF"),
        // hairline container edge on light cards
        glassEdge = Color.parseColor("#E2E2E2")
    )
}
