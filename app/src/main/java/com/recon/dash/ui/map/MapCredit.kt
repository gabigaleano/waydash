package com.recon.dash.ui.map

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.recon.dash.ui.theme.DarkBackground
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.ui.theme.Radius
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.TextSize

/**
 * The credit the map's licenses require. Each screen places it where its own cards leave the map
 * free; [link] = false where a stray tap must not leave the app (riding) or where the whole map is
 * a button.
 */
@Composable
internal fun MapCredit(modifier: Modifier = Modifier, link: Boolean = true) {
    val uriHandler = LocalUriHandler.current
    Text(
        "© OpenMapTiles © OpenStreetMap",
        color = OnSurface.copy(alpha = 0.75f),
        fontSize = TextSize.micro,
        maxLines = 1,
        modifier = modifier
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
}
