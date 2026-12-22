package com.recon.dash.ui.route

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.recon.dash.R
import com.recon.dash.ui.theme.GoldAccent
import com.recon.dash.ui.theme.OnSurfaceDim
import com.recon.dash.ui.theme.Radius
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.TextSize
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val ROW_HEIGHT = 44.dp
/** The wheels turn without end: this many laps, starting in the middle. */
private const val LAPS = 400

private enum class Part { HOUR, MINUTE }

/**
 * The hour that typing [text] means, or null if it is not one. On a 12 h clock 1 to 12 keep the
 * half of the day of [current]; anything else is read as 24 h.
 */
internal fun typedHour(text: String, current: Int, is24hour: Boolean): Int? {
    val typed = text.toIntOrNull()?.takeIf { it in 0..23 } ?: return null
    return if (is24hour || typed !in 1..12) typed else typed % 12 + if (current >= 12) 12 else 0
}

/**
 * Hour and minute as two vertical wheels that write straight into [state]. Tapping the chosen
 * number types it instead, going on to the minutes after the hour.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimeWheels(state: TimePickerState) {
    var typing by remember { mutableStateOf<Part?>(null) }
    fun stop(part: Part) { if (typing == part) typing = null }
    Box(contentAlignment = Alignment.Center) {
        // The chosen time is whatever sits in this band.
        Box(
            Modifier
                .width(200.dp)
                .height(ROW_HEIGHT)
                .background(GoldAccent.copy(alpha = 0.15f), RoundedCornerShape(Radius.s)),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Wheel(
                count = 24,
                initial = state.hour,
                name = stringResource(R.string.weather_hour),
                label = { if (state.is24hour) "%02d".format(it) else "${(it + 11) % 12 + 1} ${if (it < 12) "AM" else "PM"}" },
                onValue = { state.hour = it },
                typing = typing == Part.HOUR,
                read = { typedHour(it, state.hour, state.is24hour) },
                onType = { typing = Part.HOUR },
                onFull = { typing = Part.MINUTE },
                onStop = { stop(Part.HOUR) },
            )
            Text(":", color = GoldAccent, fontSize = TextSize.display, fontWeight = FontWeight.SemiBold)
            Wheel(
                count = 60,
                initial = state.minute,
                name = stringResource(R.string.weather_minute),
                label = { "%02d".format(it) },
                onValue = { state.minute = it },
                typing = typing == Part.MINUTE,
                read = { text -> text.toIntOrNull()?.takeIf { it in 0..59 } },
                onType = { typing = Part.MINUTE },
                onFull = { typing = null },
                onStop = { stop(Part.MINUTE) },
            )
        }
    }
}

@Composable
private fun Wheel(
    count: Int,
    initial: Int,
    name: String,
    label: (Int) -> String,
    onValue: (Int) -> Unit,
    typing: Boolean,
    /** What the typed text means, or null when it is not a value of this wheel. */
    read: (String) -> Int?,
    onType: () -> Unit,
    /** Both digits are in. */
    onFull: () -> Unit,
    onStop: () -> Unit,
) {
    // Three rows show, so the chosen one is the row after the first.
    val list = rememberLazyListState(initialFirstVisibleItemIndex = count * (LAPS / 2) + initial - 1)
    val rowPx = with(LocalDensity.current) { ROW_HEIGHT.toPx() }
    val middle by remember(list, rowPx) {
        derivedStateOf { list.firstVisibleItemIndex + 1 + (list.firstVisibleItemScrollOffset / rowPx).roundToInt() }
    }
    val report by rememberUpdatedState(onValue)
    LaunchedEffect(list) { snapshotFlow { middle % count }.collect { report(it) } }
    val scope = rememberCoroutineScope()
    val typeIt = stringResource(R.string.weather_type_it)
    fun turnTo(value: Int) {
        onValue(value) // at once: OK may be the very next tap
        scope.launch { list.scrollToItem(middle - middle % count + value - 1) }
    }

    Box(contentAlignment = Alignment.Center) {
        LazyColumn(
            state = list,
            userScrollEnabled = !typing,
            flingBehavior = rememberSnapFlingBehavior(list),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .width(92.dp)
                .height(ROW_HEIGHT * 3)
                .alpha(if (typing) 0f else 1f)
                // One adjustable control for a screen reader, not a list of thousands of numbers.
                .clearAndSetSemantics {
                    if (typing) return@clearAndSetSemantics // the text field speaks for itself
                    contentDescription = name
                    stateDescription = label(middle % count)
                    progressBarRangeInfo = ProgressBarRangeInfo((middle % count).toFloat(), 0f..(count - 1).toFloat(), count - 2)
                    setProgress { target ->
                        turnTo(target.roundToInt().coerceIn(0, count - 1))
                        true
                    }
                    onClick(typeIt) { onType(); true }
                },
        ) {
            items(count * LAPS) { i ->
                val chosen = i == middle
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(ROW_HEIGHT)
                        .clickable(remember { MutableInteractionSource() }, indication = null, enabled = !typing) {
                            if (i == middle) onType() else scope.launch { list.animateScrollToItem(i - 1) }
                        }
                        .padding(horizontal = Space.xxs),
                ) {
                    Text(
                        text = label(i % count),
                        color = if (chosen) GoldAccent else OnSurfaceDim.copy(alpha = 0.6f),
                        fontSize = if (chosen) TextSize.display else TextSize.title,
                        fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                    )
                }
            }
        }
        if (typing) TypedNumber(name, read, ::turnTo, onFull, onStop)
    }
}

/** The chosen number while it is being typed: empty, so the first digit starts a new one. */
@Composable
private fun TypedNumber(name: String, read: (String) -> Int?, onValue: (Int) -> Unit, onFull: () -> Unit, onStop: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var focused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BasicTextField(
        value = text,
        onValueChange = { new ->
            val value = read(new)
            when {
                new.isEmpty() -> text = new
                new.length > 2 || value == null -> Unit // 27 h or 75 min: keep what was there
                else -> {
                    text = new
                    onValue(value)
                    if (new.length == 2) onFull()
                }
            }
        },
        singleLine = true,
        textStyle = TextStyle(GoldAccent, TextSize.display, FontWeight.SemiBold, textAlign = TextAlign.Center),
        cursorBrush = SolidColor(GoldAccent),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onStop() }),
        modifier = Modifier
            .width(64.dp)
            .focusRequester(focus)
            .onFocusChanged {
                if (focused && !it.isFocused) onStop()
                focused = it.isFocused
            }
            .semantics { contentDescription = name },
    )
}
