package com.abdownloadmanager.android.ui

import androidx.compose.ui.graphics.Color

internal data class HyperGetGlassPalette(
    val base: Color,
    val lens: Color,
    val rim: Color,
    val liquid: List<Color>,
    val glint: Color,
)

internal val hyperGetGlassPalettes = mapOf(
    "burgundy" to HyperGetGlassPalette(
        Color(0xFF2B1422), Color(0xFF8A4D65), Color(0xFFE2A992),
        listOf(Color(0xFF76334F), Color(0xFFA55671), Color(0xFFD18D8A), Color(0xFFE8B4A0)),
        Color(0xFFF9D5D2),
    ),
    "sand" to HyperGetGlassPalette(
        Color(0xFFF7EDDA), Color(0xFFC39B70), Color(0xFFAD7956),
        listOf(Color(0xFF885939), Color(0xFFB27E53), Color(0xFFCC9B68), Color(0xFFC1A269)),
        Color(0xFFF8E2B9),
    ),
    "sage" to HyperGetGlassPalette(
        Color(0xFF1D3128), Color(0xFF527963), Color(0xFFB4BE89),
        listOf(Color(0xFF436950), Color(0xFF688F68), Color(0xFFA1B681), Color(0xFFC8C28D)),
        Color(0xFFE8F1D3),
    ),
    "slate_blue" to HyperGetGlassPalette(
        Color(0xFF222F41), Color(0xFF56728D), Color(0xFFA1C7CF),
        listOf(Color(0xFF456180), Color(0xFF6E95B0), Color(0xFF91B1BC), Color(0xFFA9C9C3)),
        Color(0xFFD7ECF3),
    ),
    "lilac_mist" to HyperGetGlassPalette(
        Color(0xFFEFE5F3), Color(0xFFAF92BF), Color(0xFFBB89A8),
        listOf(Color(0xFF705184), Color(0xFF946FA9), Color(0xFFAF88B6), Color(0xFFBF93A9)),
        Color(0xFFF5DCEE),
    ),
)
