package com.recon.dash.ui.map

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.recon.dash.R
import com.recon.dash.ui.theme.DarkBackground
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.ui.theme.Radius
import com.recon.dash.ui.theme.Space
import kotlinx.coroutines.delay

/** OpenStreetMap asks for five seconds at least; the map itself takes a moment to be drawn. */
internal const val CREDIT_SHOWN_MS = 6_000L
private const val FADE_MS = 400
/** Under the app's smallest size on purpose, but it still has to be readable. */
private val CREDIT_SIZE = 9.sp

/**
 * The credit the map's licenses require: whole when the screen opens, then only a small icon that
 * brings it back. About keeps it always at hand. Each screen places it where its own cards leave the
 * map free; [link] = false where a stray tap must not leave the app (riding) or where the whole map
 * is a button: nothing stays there.
 */
@Composable
internal fun MapCredit(modifier: Modifier = Modifier, link: Boolean = true) {
    val uriHandler = LocalUriHandler.current
    var open by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(open) {
        if (open) {
            delay(CREDIT_SHOWN_MS)
            open = false
        }
    }
    val alpha by animateFloatAsState(if (open) 1f else 0f, tween(FADE_MS), label = "credit")
    if (open || alpha > 0f) {
        Text(
            "© OpenMapTiles © OpenStreetMap",
            color = OnSurface.copy(alpha = 0.75f),
            fontSize = CREDIT_SIZE,
            lineHeight = CREDIT_SIZE,
            maxLines = 1,
            modifier = modifier
                .graphicsLayer { this.alpha = alpha }
                .clip(RoundedCornerShape(Radius.xs))
                // Some fallback maps are light.
                .background(DarkBackground.copy(alpha = 0.45f))
                .then(
                    if (link) {
                        Modifier.clickable { runCatching { uriHandler.openUri("https://www.openstreetmap.org/copyright") } }
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = Space.xxs, vertical = 1.dp),
        )
    } else if (link) {
        Icon(
            Icons.Outlined.Info,
            contentDescription = stringResource(R.string.map_credit_show),
            tint = OnSurface.copy(alpha = 0.55f),
            modifier = modifier
                .clip(CircleShape)
                .background(DarkBackground.copy(alpha = 0.35f))
                .clickable { open = true }
                .padding(1.dp)
                .size(12.dp),
        )
    }
}
