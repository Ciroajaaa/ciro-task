package com.ciro.alarm.ui

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.TextView
import com.ciro.alarm.data.TerminalThemeMode

data class TerminalPalette(
    val bg: Int,
    val surface: Int,
    val fg: Int,
    val fgMuted: Int,
    val border: Int,
    val accent: Int,
    val danger: Int
)

object TerminalTheme {
    val mono: Typeface = Typeface.MONOSPACE

    fun palette(mode: TerminalThemeMode): TerminalPalette = when (mode) {
        TerminalThemeMode.DARK_GREEN -> TerminalPalette(
            bg = Color.parseColor("#080C08"),
            surface = Color.parseColor("#0F160F"),
            fg = Color.parseColor("#00FF66"),
            fgMuted = Color.parseColor("#3D8B5A"),
            border = Color.parseColor("#1E4D2B"),
            accent = Color.parseColor("#00FF66"),
            danger = Color.parseColor("#FF4444")
        )
        TerminalThemeMode.DARK_AMBER -> TerminalPalette(
            bg = Color.parseColor("#0C0904"),
            surface = Color.parseColor("#161108"),
            fg = Color.parseColor("#FFB000"),
            fgMuted = Color.parseColor("#8A6212"),
            border = Color.parseColor("#4D3609"),
            accent = Color.parseColor("#FFB000"),
            danger = Color.parseColor("#FF4444")
        )
        TerminalThemeMode.LIGHT -> TerminalPalette(
            bg = Color.parseColor("#F4F4F0"),
            surface = Color.parseColor("#FFFFFF"),
            fg = Color.parseColor("#111111"),
            fgMuted = Color.parseColor("#666666"),
            border = Color.parseColor("#222222"),
            accent = Color.parseColor("#006633"),
            danger = Color.parseColor("#CC0000")
        )
    }

    fun sharpBox(fill: Int, stroke: Int, strokePx: Int = 2): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 0f
            setColor(fill)
            setStroke(strokePx, stroke)
        }

    fun styleText(tv: TextView, color: Int, sizeSp: Float = 12f, bold: Boolean = false) {
        tv.typeface = if (bold) Typeface.create(mono, Typeface.BOLD) else mono
        tv.setTextColor(color)
        tv.textSize = sizeSp
    }

    fun applySharpBorder(view: View, fill: Int, stroke: Int, strokePx: Int = 2) {
        view.background = sharpBox(fill, stroke, strokePx)
    }
}
