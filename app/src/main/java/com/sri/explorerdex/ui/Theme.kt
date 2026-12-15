package com.sri.explorerdex.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import com.sri.explorerdex.R

object Dex {
    // shell
    val Shell = Color(0xFFC8232C)
    val ShellDark = Color(0xFF8C1218)
    val ShellLight = Color(0xFFE2414A)
    val Bezel = Color(0xFF23232B)
    val BezelEdge = Color(0xFF3A3A46)
    // classic handheld LCD (four-shade green)
    val Lcd = Color(0xFF9BBC0F)
    val LcdMid = Color(0xFF8BAC0F)
    val LcdDark = Color(0xFF306230)
    val Ink = Color(0xFF0F380F)
    // face buttons
    val A = Color(0xFFD7263D)
    val B = Color(0xFFF2C14E)
    val X = Color(0xFF3A86FF)
    val Y = Color(0xFF2BA84A)
    val Pad = Color(0xFF1F1F26)
    val Led = Color(0xFF6BFF6B)

    val Pixel = FontFamily(Font(R.font.press_start))
    val Term = FontFamily(Font(R.font.vt323))

    fun pixel(size: Int, color: Color = Ink) = TextStyle(fontFamily = Pixel, fontSize = size.sp, color = color, lineHeight = (size * 1.6).sp)
    fun term(size: Int, color: Color = Ink) = TextStyle(fontFamily = Term, fontSize = size.sp, color = color, lineHeight = (size * 1.05).sp)
}
