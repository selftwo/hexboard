package dev.selftwo.hexboard.keyboard

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.view.inputmethod.EditorInfo
import dev.selftwo.hexboard.R

/** Key themes: Material You (dynamic Android 12+ wallpaper palette, default), Automatic (monochrome),
 * and Hex's curated palettes. */
internal enum class KeyColor(val key: String, val label: Int, val keys: KeyColorSet?) {
    MaterialYou("material_you", R.string.key_color_material_you, null),
    Automatic("automatic", R.string.settings_automatic, null),
    /** Black keys with white labels, on whichever background the phone shows. */
    Black("black", R.string.key_color_black, KeyColorSet(keyFill = 0x000000, keyPressedFill = 0x2C2C2E,
        functionHeldFill = 0x48484A, bubbleFill = 0x1C1C1E, accentSelectFill = 0x3A3A3C, actionFill = 0x007AFF,
        actionPressedFill = 0x0062CC)),
    /** White keys with black labels: the light keys, kept in dark mode too. */
    White("white", R.string.key_color_white, KeyColorSet(darkLabels = true, keyFill = 0xFFFFFF, keyPressedFill = 0xD8DCE4,
        functionHeldFill = 0xC5C5C9, bubbleFill = 0xFFFFFF, accentSelectFill = 0xE3E3E6, actionFill = 0x007AFF,
        actionPressedFill = 0x0062CC)),
    // The tinted themes are OKLCH lightness 0.40 keys, each state a fixed step lighter at the theme's hue
    // (KeyboardTheme.swift has the recipe), and the theme's own action colour.
    Navy("navy", R.string.key_color_navy, KeyColorSet(keyFill = 0x294875, keyPressedFill = 0x416190,
        functionHeldFill = 0x4F70A0, bubbleFill = 0x345381, accentSelectFill = 0x4F70A0, actionFill = 0x2563EB,
        actionPressedFill = 0x1D4ED8)),
    Forest("forest", R.string.key_color_forest, KeyColorSet(keyFill = 0x215339, keyPressedFill = 0x3B6D51,
        functionHeldFill = 0x4A7B5F, bubbleFill = 0x2D5E44, accentSelectFill = 0x4A7B5F, actionFill = 0x1F7A4C,
        actionPressedFill = 0x186B41)),
    Ember("ember", R.string.key_color_ember, KeyColorSet(keyFill = 0x6E3524, keyPressedFill = 0x894E3C,
        functionHeldFill = 0x995D4A, bubbleFill = 0x7A402E, accentSelectFill = 0x995D4A, actionFill = 0xC2410C,
        actionPressedFill = 0x9A3412)),
    Burgundy("burgundy", R.string.key_color_burgundy, KeyColorSet(keyFill = 0x6F303C, keyPressedFill = 0x8B4955,
        functionHeldFill = 0x9B5763, bubbleFill = 0x7C3B47, accentSelectFill = 0x9B5763, actionFill = 0xBC4059,
        actionPressedFill = 0x9E354A));

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: MaterialYou
    }
}

/** One theme's key colours (0xRRGGBB, opaque), the same in light and dark. */
internal class KeyColorSet(val darkLabels: Boolean = false, keyFill: Int, keyPressedFill: Int, functionHeldFill: Int,
                           bubbleFill: Int, accentSelectFill: Int, actionFill: Int, actionPressedFill: Int) {
    val keyFill = opaque(keyFill)
    val keyPressedFill = opaque(keyPressedFill)
    val functionHeldFill = opaque(functionHeldFill)
    val bubbleFill = opaque(bubbleFill)
    val accentSelectFill = opaque(accentSelectFill)
    val actionFill = opaque(actionFill)
    val actionPressedFill = opaque(actionPressedFill)
    val ink = if (darkLabels) Color.BLACK else Color.WHITE
    val quiet = if (darkLabels) opaque(0x525763) else 0xB3FFFFFF.toInt()
    private companion object { fun opaque(rgb: Int) = rgb or 0xFF000000.toInt() }
}

/** What the keyboard, strip and keys are drawn with: Material You dynamic system tones, a fixed theme, or Automatic. */
internal class KeyPaints(private val context: Context, val color: KeyColor) {
    private val set = color.keys
    private val materialYou = color == KeyColor.MaterialYou
    private val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun sys(res: Int, fallback: Int): Int = runCatching { context.getColor(res) }.getOrElse { context.getColor(fallback) }

    val keyboard: Int = if (materialYou) {
        if (night) sys(android.R.color.system_neutral1_900, R.color.keyboard)
        else sys(android.R.color.system_neutral2_50, R.color.keyboard)
    } else context.getColor(R.color.keyboard)

    val sheet: Int = if (materialYou) {
        if (night) sys(android.R.color.system_neutral2_800, R.color.sheet)
        else sys(android.R.color.system_neutral2_100, R.color.sheet)
    } else context.getColor(R.color.sheet)

    val rule: Int = if (materialYou) {
        if (night) sys(android.R.color.system_neutral2_700, R.color.rule)
        else sys(android.R.color.system_neutral2_200, R.color.rule)
    } else context.getColor(R.color.rule)

    val key: Int = when {
        materialYou -> if (night) sys(android.R.color.system_neutral1_800, R.color.key) else sys(android.R.color.system_neutral1_10, R.color.key)
        set != null -> set.keyFill
        else -> context.getColor(R.color.key)
    }

    val modifier: Int = when {
        materialYou -> if (night) sys(android.R.color.system_neutral2_800, R.color.modifier) else sys(android.R.color.system_accent2_100, R.color.modifier)
        set != null -> set.keyFill
        else -> context.getColor(R.color.modifier)
    }

    val pressed: Int = when {
        materialYou -> if (night) sys(android.R.color.system_neutral2_700, R.color.pressed) else sys(android.R.color.system_accent2_200, R.color.pressed)
        set != null -> set.keyPressedFill
        else -> context.getColor(R.color.pressed)
    }

    val ink: Int = when {
        materialYou -> if (night) sys(android.R.color.system_neutral1_50, R.color.ink) else sys(android.R.color.system_neutral1_900, R.color.ink)
        set != null -> set.ink
        else -> context.getColor(R.color.ink)
    }

    val quiet: Int = when {
        materialYou -> if (night) sys(android.R.color.system_neutral2_300, R.color.quiet) else sys(android.R.color.system_neutral2_700, R.color.quiet)
        set != null -> set.quiet
        else -> context.getColor(R.color.quiet)
    }

    val popup: Int = when {
        materialYou -> if (night) sys(android.R.color.system_neutral1_800, R.color.sheet) else sys(android.R.color.system_neutral1_50, R.color.sheet)
        set != null -> set.bubbleFill
        else -> context.getColor(R.color.sheet)
    }

    val popupRim: Int = when {
        materialYou -> if (night) sys(android.R.color.system_neutral2_600, R.color.modifier) else sys(android.R.color.system_accent2_200, R.color.modifier)
        set != null -> set.functionHeldFill
        else -> context.getColor(R.color.modifier)
    }

    val choice: Int = when {
        materialYou -> if (night) sys(android.R.color.system_accent1_200, R.color.ink) else sys(android.R.color.system_accent1_600, R.color.ink)
        set != null -> set.accentSelectFill
        else -> context.getColor(R.color.ink)
    }

    val choiceInk: Int = when {
        materialYou -> if (night) sys(android.R.color.system_neutral1_900, R.color.page) else Color.WHITE
        set != null -> set.ink
        else -> context.getColor(R.color.page)
    }

    private val materialActionFill: Int = if (night) sys(android.R.color.system_accent1_200, R.color.ink) else sys(android.R.color.system_accent1_600, R.color.ink)
    private val materialActionPressed: Int = if (night) sys(android.R.color.system_accent1_300, R.color.pressed) else sys(android.R.color.system_accent1_700, R.color.pressed)
    val actionInk: Int = if (materialYou) {
        if (night) sys(android.R.color.system_accent1_900, R.color.page) else Color.WHITE
    } else Color.WHITE

    val stripAccent: Int = if (materialYou) {
        if (night) sys(android.R.color.system_accent1_700, R.color.key) else sys(android.R.color.system_accent1_100, R.color.key)
    } else key

    val stripAccentInk: Int = if (materialYou) {
        if (night) sys(android.R.color.system_accent1_100, R.color.ink) else sys(android.R.color.system_accent1_900, R.color.ink)
    } else ink

    fun action(editorAction: Int): Int? = when {
        !isAction(editorAction) -> null
        materialYou -> materialActionFill
        set != null -> set.actionFill
        else -> null
    }

    val actionPressed get() = if (materialYou) materialActionPressed else (set?.actionPressedFill ?: pressed)

    companion object {
        fun isAction(editorAction: Int) = editorAction == EditorInfo.IME_ACTION_SEND || editorAction == EditorInfo.IME_ACTION_GO ||
            editorAction == EditorInfo.IME_ACTION_SEARCH || editorAction == EditorInfo.IME_ACTION_DONE
    }
}
