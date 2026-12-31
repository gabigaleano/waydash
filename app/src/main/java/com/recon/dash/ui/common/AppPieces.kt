package com.recon.dash.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.recon.dash.ui.theme.DarkBackground
import com.recon.dash.ui.theme.DarkSurface
import com.recon.dash.ui.theme.DarkSurfaceElevated
import com.recon.dash.ui.theme.Error
import com.recon.dash.ui.theme.ErrorContainer
import com.recon.dash.ui.theme.GoldAccent
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.ui.theme.OnSurfaceDim
import com.recon.dash.ui.theme.Radius
import com.recon.dash.ui.theme.Separator
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.Success
import com.recon.dash.ui.theme.TextSize
import com.recon.dash.ui.theme.Warning

// The pieces every notice, question and panel is made of, so they all look like the same app.

enum class ButtonKind { PRIMARY, SOFT, DANGER }

/** The app's button: gold for what the rider most likely wants, grey for the rest, red for what is lost. */
@Composable
fun AppButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.PRIMARY,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    val (back, front) = when (kind) {
        ButtonKind.PRIMARY -> GoldAccent to DarkBackground
        ButtonKind.SOFT -> DarkSurfaceElevated to OnSurface
        ButtonKind.DANGER -> ErrorContainer to Error
    }
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 52.dp),
        enabled = enabled,
        shape = RoundedCornerShape(Radius.m),
        colors = ButtonDefaults.buttonColors(
            containerColor = back, contentColor = front,
            disabledContainerColor = DarkSurfaceElevated, disabledContentColor = OnSurfaceDim,
        ),
        contentPadding = PaddingValues(horizontal = Space.m, vertical = Space.s),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.padding(end = Space.s).size(20.dp))
        Text(text, fontSize = TextSize.button, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2)
    }
}

/** A question the rider must answer. [danger]: [confirm] loses something, so it is red and not gold. */
@Composable
fun AppDialog(
    title: String,
    body: String?,
    confirm: String,
    dismiss: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    danger: Boolean = false,
) {
    Dialog(onDismissRequest = onDismiss) {
        DialogBox {
            Text(title, color = OnSurface, fontSize = TextSize.headline, fontWeight = FontWeight.Bold)
            if (body != null) Text(body, color = OnSurface.copy(alpha = 0.75f), fontSize = TextSize.bodyLarge)
            Row(Modifier.fillMaxWidth().padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                AppButton(dismiss, onDismiss, Modifier.weight(1f), ButtonKind.SOFT)
                AppButton(confirm, onConfirm, Modifier.weight(1f), if (danger) ButtonKind.DANGER else ButtonKind.PRIMARY)
            }
        }
    }
}

/** Something under way that the rider only has to wait for. */
@Composable
fun AppProgressDialog(title: String) {
    Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
        DialogBox {
            Text(title, color = OnSurface, fontSize = TextSize.title, fontWeight = FontWeight.SemiBold)
            LinearProgressIndicator(color = GoldAccent, trackColor = Separator, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun DialogBox(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.widthIn(max = 420.dp).fillMaxWidth().clip(RoundedCornerShape(Radius.tile)).background(DarkSurface).padding(Space.xl),
        verticalArrangement = Arrangement.spacedBy(Space.m),
        content = content,
    )
}

/** What a notice is about. Only its icon carries the colour: the card is the same as the rest of the app's. */
enum class NoticeKind(val tint: Color, val icon: ImageVector) {
    WARNING(Warning, Icons.Rounded.WarningAmber),
    ERROR(Error, Icons.Rounded.ErrorOutline),
    GOOD(Success, Icons.Rounded.CheckCircle),
    INFO(GoldAccent, Icons.Rounded.Info),
}

/** A card over the map or a list: what is going on and, with [action], what to do about it. */
@Composable
fun NoticeBar(
    text: String,
    modifier: Modifier = Modifier,
    kind: NoticeKind = NoticeKind.WARNING,
    icon: ImageVector = kind.icon,
    detail: String? = null,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    val shape = RoundedCornerShape(Radius.l)
    Row(
        modifier.fillMaxWidth().clip(shape).background(DarkSurface.copy(alpha = 0.96f)).border(1.dp, Separator, shape)
            .heightIn(min = 60.dp).padding(start = Space.l, end = if (action != null) Space.s else Space.l, top = Space.s, bottom = Space.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        Icon(icon, contentDescription = null, tint = kind.tint, modifier = Modifier.size(26.dp))
        Column(Modifier.weight(1f)) {
            Text(text, color = OnSurface, fontSize = TextSize.bodyLarge, fontWeight = FontWeight.SemiBold)
            if (detail != null) Text(detail, color = OnSurfaceDim, fontSize = TextSize.small)
        }
        if (action != null) Box(
            Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(Radius.m)).background(DarkSurfaceElevated)
                .clickable(role = Role.Button, onClick = onAction).padding(horizontal = Space.ml),
            contentAlignment = Alignment.Center,
        ) {
            Text(action, color = GoldAccent, fontSize = TextSize.body, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** Nothing to list yet: says why, and what to do about it. */
@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = Space.xl, vertical = Space.huge),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(DarkSurface), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = GoldAccent, modifier = Modifier.size(30.dp))
        }
        Text(title, color = OnSurface, fontSize = TextSize.title, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Text(body, color = OnSurfaceDim, fontSize = TextSize.body, textAlign = TextAlign.Center)
        if (action != null) AppButton(action, onAction, Modifier.padding(top = Space.s))
    }
}

/** A panel resting on the bottom edge, over the map. It pads itself clear of the system bar. */
@Composable
fun BottomPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth()
            .clip(RoundedCornerShape(topStart = Radius.tile, topEnd = Radius.tile))
            .background(DarkSurface)
            // Taps between its buttons must not reach the map underneath.
            .clickable(interactionSource = null, indication = null, onClick = {})
            .navigationBarsPadding()
            .padding(horizontal = Space.l)
            .padding(top = Space.sm, bottom = Space.l),
        verticalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        Box(
            Modifier.align(Alignment.CenterHorizontally).clip(RoundedCornerShape(Radius.hairline)).background(Separator)
                .size(width = 36.dp, height = 4.dp),
        )
        content()
    }
}

/** A round number, the same one a pin on the map carries. */
@Composable
fun NumberBadge(number: Int, selected: Boolean = false, modifier: Modifier = Modifier) {
    Box(
        modifier.size(36.dp).clip(CircleShape).background(GoldAccent).padding(if (selected) 0.dp else 2.dp)
            .clip(CircleShape).background(if (selected) GoldAccent else DarkSurface),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            number.toString(), color = if (selected) DarkBackground else GoldAccent,
            fontSize = TextSize.bodyLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Clip,
        )
    }
}
