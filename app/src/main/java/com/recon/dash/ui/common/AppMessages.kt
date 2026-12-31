package com.recon.dash.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.recon.dash.ui.theme.Space
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Something that just happened, and the way to take it back if there is one. */
class AppMessage(
    val text: String,
    val action: String? = null,
    val kind: NoticeKind = NoticeKind.INFO,
    val onAction: () -> Unit = {},
) {
    /** Longer when there is something to decide: the rider may be wearing gloves. */
    val shownMs: Long get() = if (action != null) 8_000L else 4_500L
}

/**
 * Short notices in the app's own look, in place of Android's grey ones. One at a time, over whatever
 * screen is open; a new one replaces the last. From any thread.
 */
object AppMessages {
    private val _current = MutableStateFlow<AppMessage?>(null)
    val current = _current.asStateFlow()

    fun show(message: AppMessage) { _current.value = message }

    fun show(text: String, kind: NoticeKind = NoticeKind.INFO) = show(AppMessage(text, kind = kind))

    /** Only if it is still the one shown: a later message is not taken away with it. */
    fun dismiss(message: AppMessage) { _current.compareAndSet(message, null) }
}

@Composable
fun AppMessageHost(modifier: Modifier = Modifier, bottom: Dp = Space.xl) {
    val message by AppMessages.current.collectAsStateWithLifecycle()
    // Kept while it slides away, when there is no current one any more.
    var last by remember { mutableStateOf<AppMessage?>(null) }
    LaunchedEffect(message) {
        val shown = message ?: return@LaunchedEffect
        last = shown
        delay(shown.shownMs)
        AppMessages.dismiss(shown)
    }
    AnimatedVisibility(
        visible = message != null,
        modifier = modifier.navigationBarsPadding().padding(horizontal = Space.l).padding(bottom = bottom),
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
    ) {
        (message ?: last)?.let { shown ->
            NoticeBar(
                shown.text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, shown.kind,
                action = shown.action, onAction = { AppMessages.dismiss(shown); shown.onAction() },
            )
        }
    }
}
