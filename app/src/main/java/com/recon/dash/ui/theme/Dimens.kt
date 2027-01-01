package com.recon.dash.ui.theme

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Text sizes. Screens pick from these instead of typing a number, so the app keeps a
 * small set of sizes. Plain sizes (not Material text styles) so line heights stay as they are.
 */
object TextSize {
    /** Units and fine print under a figure ("km/h", "est.", map credits). */
    val micro = 11.sp
    val caption = 12.sp
    val small = 13.sp
    val body = 14.sp
    val bodyLarge = 15.sp
    /** Main buttons and prominent one-line labels. */
    val button = 16.sp
    val title = 18.sp
    /** Screen titles. */
    val headline = 20.sp
    /** Big figures: speed, odometer, "Navigation Ended". */
    val display = 24.sp
    /** The range figure beside the bike, on the home screen. */
    val range = 26.sp
    /** The distance to the turn, while navigating. */
    val hero = 28.sp
}

/** Padding and gaps. */
object Space {
    val tiny = 2.dp
    val xxs = 4.dp
    val xs = 6.dp
    val s = 8.dp
    val sm = 10.dp
    val m = 12.dp
    val ml = 14.dp
    /** Screen edges and card insides. */
    val l = 16.dp
    val xl = 20.dp
    val xxl = 24.dp
    val xxxl = 32.dp
    val huge = 48.dp
}

/** Corner radii. */
object Radius {
    /** Thin bars (progress, the range gauge). */
    val hairline = 2.dp
    /** Small badges and tags. */
    val xs = 4.dp
    val s = 8.dp
    val sm = 10.dp
    val m = 12.dp
    val l = 14.dp
    /** Home and place tiles. */
    val tile = 22.dp
    /** Floating search bars. */
    val pill = 28.dp
}
