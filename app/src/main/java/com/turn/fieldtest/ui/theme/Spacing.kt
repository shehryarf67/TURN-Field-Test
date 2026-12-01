package com.turn.fieldtest.ui.theme

import androidx.compose.ui.unit.dp

/** 8 dp spacing grid (with a 4 dp half-step for tight rows). */
object Spacing {
    val xxs = 4.dp
    val xs = 8.dp
    val sm = 12.dp
    val md = 16.dp
    val lg = 24.dp
    val xl = 32.dp
    val xxl = 40.dp

    /** Side margin of every page. */
    val page = 16.dp

    /** Minimum touch target. */
    val touch = 48.dp
}

/** Corner radii used by the premium components. */
object Radii {
    val chip = 10.dp
    val row = 14.dp
    val card = 20.dp
    val sheet = 28.dp
}

/** Soft, low-opacity shadows that replace Material's tonal tints. */
object Elevation {
    val card = 10.dp
    val floating = 16.dp
    val sheet = 24.dp
}
