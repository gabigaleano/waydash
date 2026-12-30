package com.recon.dash.ui.nav

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DirectionsBoat
import androidx.compose.material.icons.rounded.Merge
import androidx.compose.material.icons.rounded.RoundaboutRight
import androidx.compose.material.icons.rounded.SportsScore
import androidx.compose.material.icons.rounded.Straight
import androidx.compose.material.icons.rounded.TurnLeft
import androidx.compose.material.icons.rounded.TurnRight
import androidx.compose.material.icons.rounded.TurnSharpLeft
import androidx.compose.material.icons.rounded.TurnSharpRight
import androidx.compose.material.icons.rounded.TurnSlightLeft
import androidx.compose.material.icons.rounded.TurnSlightRight
import androidx.compose.material.icons.rounded.UTurnLeft
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import com.recon.dash.R
import com.recon.dash.dash.nav.Maneuver
import com.recon.dash.dash.nav.ManeuverType
import com.recon.dash.dash.nav.VoiceManager

/** What the turn card shows: an arrow, how far, and the street or exit. [action] says the arrow in words. */
data class TurnView(val arrow: ImageVector, val distance: String, val label: String, val action: String)

/** Further than this from the turn, what matters is to go on along this road. */
private const val STRAIGHT_ON_M = 2_000.0
/** A second turn this close to the first is shown with it. */
private const val THEN_M = 400.0

/** The card for [next], [meters] ahead: a straight arrow while it is far, then the turn itself. */
internal fun turnView(
    context: Context, next: Maneuver, meters: Double, distance: String, currentStreet: String, destination: String,
): TurnView =
    if (meters > STRAIGHT_ON_M) {
        val action = context.getString(R.string.nav_turn_straight)
        TurnView(
            Icons.Rounded.Straight, distance,
            if (currentStreet.isBlank()) action else context.getString(R.string.nav_turn_along, currentStreet), action,
        )
    } else {
        TurnView(arrow(next), distance, label(context, next, currentStreet, destination), action(context, next))
    }

/** The small line under the card: the turn itself while the arrow says "straight on", or the one right after it. */
internal fun thenView(
    context: Context, next: Maneuver?, second: Maneuver?, meters: Double, currentStreet: String, destination: String,
): TurnView? {
    if (next == null) return null
    val then = when {
        meters > STRAIGHT_ON_M -> next
        // Leaving the roundabout is part of the exit already shown.
        second == null || VoiceManager.isRoundaboutExit(second) -> return null
        second.cumulativeMeters - next.cumulativeMeters > THEN_M -> return null
        else -> second
    }
    // By the second turn the rider is on the first one's street.
    val street = if (then === next) currentStreet else next.streetName
    return TurnView(arrow(then), "", label(context, then, street, destination), action(context, then))
}

private fun label(context: Context, m: Maneuver, currentStreet: String, destination: String): String {
    val road = m.sign.ifBlank { m.streetName }
    return when {
        m.type == ManeuverType.ARRIVE -> if (destination.isBlank()) action(context, m) else context.getString(R.string.nav_turn_arrive_at, destination)
        m.type == ManeuverType.ROUNDABOUT && m.roundaboutExitCount > 0 ->
            context.getString(R.string.nav_turn_roundabout_exit, m.roundaboutExitCount)
        m.type == ManeuverType.ROUNDABOUT || m.type == ManeuverType.FERRY || road.isBlank() -> action(context, m)
        m.isExit -> context.getString(R.string.nav_turn_exit, road)
        m.type == ManeuverType.CONTINUE -> context.getString(R.string.nav_turn_along, road)
        // The road's own name does not tell which side to keep to.
        road == currentStreet && m.type != ManeuverType.UTURN -> action(context, m)
        else -> road
    }
}

private fun action(context: Context, m: Maneuver): String = context.getString(
    when (m.type) {
        ManeuverType.CONTINUE, ManeuverType.DEPART -> R.string.nav_turn_straight
        ManeuverType.ARRIVE -> R.string.nav_turn_arrive
        ManeuverType.TURN_LEFT, ManeuverType.SHARP_LEFT -> R.string.nav_turn_left
        ManeuverType.TURN_RIGHT, ManeuverType.SHARP_RIGHT -> R.string.nav_turn_right
        ManeuverType.SLIGHT_LEFT, ManeuverType.KEEP_LEFT ->
            if (m.isExit) R.string.nav_turn_exit_left else R.string.nav_turn_keep_left
        ManeuverType.SLIGHT_RIGHT, ManeuverType.KEEP_RIGHT ->
            if (m.isExit) R.string.nav_turn_exit_right else R.string.nav_turn_keep_right
        ManeuverType.UTURN -> R.string.nav_turn_uturn
        ManeuverType.ROUNDABOUT ->
            if (VoiceManager.isRoundaboutExit(m)) R.string.nav_turn_roundabout_leave else R.string.nav_turn_roundabout
        ManeuverType.MERGE_LEFT, ManeuverType.MERGE_RIGHT -> R.string.nav_turn_merge
        ManeuverType.FERRY -> R.string.nav_turn_ferry
    },
)

private fun arrow(m: Maneuver): ImageVector = when (m.type) {
    ManeuverType.CONTINUE, ManeuverType.DEPART -> Icons.Rounded.Straight
    ManeuverType.ARRIVE -> Icons.Rounded.SportsScore
    ManeuverType.TURN_LEFT -> Icons.Rounded.TurnLeft
    ManeuverType.TURN_RIGHT -> Icons.Rounded.TurnRight
    ManeuverType.SHARP_LEFT -> Icons.Rounded.TurnSharpLeft
    ManeuverType.SHARP_RIGHT -> Icons.Rounded.TurnSharpRight
    ManeuverType.SLIGHT_LEFT -> Icons.Rounded.TurnSlightLeft
    ManeuverType.SLIGHT_RIGHT -> Icons.Rounded.TurnSlightRight
    ManeuverType.KEEP_LEFT -> BranchLeft
    ManeuverType.KEEP_RIGHT -> BranchRight
    // The Argentine side, as on the dash.
    ManeuverType.UTURN -> Icons.Rounded.UTurnLeft
    ManeuverType.ROUNDABOUT -> Icons.Rounded.RoundaboutRight
    ManeuverType.MERGE_LEFT, ManeuverType.MERGE_RIGHT -> Icons.Rounded.Merge
    ManeuverType.FERRY -> Icons.Rounded.DirectionsBoat
}

/** An exit or a fork: the branch to take, beside the road left behind. The library's own look like a merge. */
private fun branch(name: String, x: (Float) -> Float): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        val ink = SolidColor(Color.Black)   // tinted by the Icon
        path(stroke = ink, strokeAlpha = 0.4f, strokeLineWidth = 2.2f, strokeLineCap = StrokeCap.Round) {
            moveTo(x(8f), 14f); lineTo(x(8f), 4f)
        }
        path(stroke = ink, strokeLineWidth = 2.2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(x(8f), 21f); lineTo(x(8f), 18f)
            curveTo(x(8f), 12.5f, x(16f), 13f, x(16f), 7f); lineTo(x(16f), 4.5f)
            moveTo(x(12.5f), 7.5f); lineTo(x(16f), 4f); lineTo(x(19.5f), 7.5f)
        }
    }.build()

private val BranchRight by lazy { branch("BranchRight") { it } }
private val BranchLeft by lazy { branch("BranchLeft") { 24f - it } }
