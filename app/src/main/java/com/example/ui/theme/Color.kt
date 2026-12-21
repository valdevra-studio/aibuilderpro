package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// Obsidian Studio Dark Palette
val ObsidianCanvas = Color(0xFF0B0E14)
val ObsidianSurface = Color(0xFF121722)
val ObsidianSurfaceElevated = Color(0xFF1A2130)
val ObsidianSurfaceHighest = Color(0xFF232C3F)
val ObsidianOutline = Color(0xFF2D384F)
val ObsidianTextPrimary = Color(0xFFF1F5F9)
val ObsidianTextSecondary = Color(0xFF94A3B8)

// Electric Accents
val ElectricCyan = Color(0xFF38BDF8)
val ElectricCyanDark = Color(0xFF0284C7)
val ElectricCyanContainer = Color(0xFF0C2D48)
val IndigoSpark = Color(0xFF818CF8)
val IndigoSparkDark = Color(0xFF4F46E5)
val IndigoContainer = Color(0xFF1E224A)

// Semantic Status
val EmeraldSuccess = Color(0xFF10B981)
val EmeraldContainer = Color(0xFF063326)
val AmberWarning = Color(0xFFF59E0B)
val AmberContainer = Color(0xFF3B2805)
val RoseError = Color(0xFFF43F5E)
val RoseContainer = Color(0xFF3F0D19)

// Crisp Studio Light Palette
val SlateCanvas = Color(0xFFF8FAFC)
val SlateSurface = Color(0xFFFFFFFF)
val SlateSurfaceElevated = Color(0xFFF1F5F9)
val SlateSurfaceHighest = Color(0xFFE2E8F0)
val SlateOutline = Color(0xFFCBD5E1)
val SlateTextPrimary = Color(0xFF0F172A)
val SlateTextSecondary = Color(0xFF475569)

@Immutable
data class SyntaxPalette(
    val background: Color,
    val gutterBackground: Color,
    val lineNumber: Color,
    val currentLineHighlight: Color,
    val plainText: Color,
    val keyword: Color,
    val type: Color,
    val string: Color,
    val number: Color,
    val comment: Color,
    val function: Color,
    val annotation: Color,
    val operator: Color,
    val diffAddedBg: Color,
    val diffAddedText: Color,
    val diffRemovedBg: Color,
    val diffRemovedText: Color
)

val DarkSyntaxPalette = SyntaxPalette(
    background = Color(0xFF0D1117),
    gutterBackground = Color(0xFF111620),
    lineNumber = Color(0xFF5A657D),
    currentLineHighlight = Color(0xFF172030),
    plainText = Color(0xFFE2E8F0),
    keyword = Color(0xFFC084FC),
    type = Color(0xFF38BDF8),
    string = Color(0xFF4ADE80),
    number = Color(0xFFFBBF24),
    comment = Color(0xFF64748B),
    function = Color(0xFF60A5FA),
    annotation = Color(0xFFF472B6),
    operator = Color(0xFF94A3B8),
    diffAddedBg = Color(0xFF0A2E1F),
    diffAddedText = Color(0xFF4ADE80),
    diffRemovedBg = Color(0xFF38121B),
    diffRemovedText = Color(0xFFFB7185)
)

val LightSyntaxPalette = SyntaxPalette(
    background = Color(0xFFFAFAFC),
    gutterBackground = Color(0xFFF1F5F9),
    lineNumber = Color(0xFF94A3B8),
    currentLineHighlight = Color(0xFFE0F2FE),
    plainText = Color(0xFF0F172A),
    keyword = Color(0xFF7C3AED),
    type = Color(0xFF0284C7),
    string = Color(0xFF15803D),
    number = Color(0xFFB45309),
    comment = Color(0xFF64748B),
    function = Color(0xFF2563EB),
    annotation = Color(0xFFDB2777),
    operator = Color(0xFF475569),
    diffAddedBg = Color(0xFFDCFCE7),
    diffAddedText = Color(0xFF166534),
    diffRemovedBg = Color(0xFFFFE4E6),
    diffRemovedText = Color(0xFF9F1239)
)

val LocalSyntaxPalette = staticCompositionLocalOf { DarkSyntaxPalette }
