package com.sextant.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * One composer surface and one editable field, not two screens or two copies of the input.
 * The attachment and send buttons travel from the sides of the field to its bottom row.
 * The parent chat already consumes IME insets, so the bottom stays anchored to the keyboard.
 */
@Composable
internal fun AgentComposerLayout(
  expanded: Boolean,
  imeCollapseProgress: () -> Float?,
  field: @Composable () -> Unit,
  attachment: @Composable () -> Unit,
  options: @Composable RowScope.() -> Unit,
  send: @Composable () -> Unit,
) {
  val imeProgress = imeCollapseProgress()
  val localProgress by animateFloatAsState(
    targetValue = if (expanded) 1f else 0f,
    animationSpec = if (imeProgress == 0f && !expanded) snap()
      else tween(durationMillis = 240, easing = FastOutSlowInEasing),
    label = "agent composer expansion",
  )
  val lineHeight = MaterialTheme.typography.bodyLarge.lineHeight
  Layout(
    modifier = Modifier.fillMaxWidth().clipToBounds(),
    content = {
      Box(Modifier.clipToBounds()) { field() }
      Box(contentAlignment = Alignment.Center) { attachment() }
      Box(contentAlignment = Alignment.CenterStart) {
        if (imeProgress != 0f) {
          AnimatedVisibility(visible = expanded && localProgress >= 0.95f && (imeProgress ?: 1f) >= 0.95f,
            enter = fadeIn(tween(90)), exit = fadeOut(tween(70))) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, content = options)
          }
        }
      }
      Box(contentAlignment = Alignment.Center) { send() }
    },
  ) { measurables, constraints ->
    // Read the live IME inset in measure, just like the parent's imePadding.
    // During hide, both geometries advance on the same system animation frame.
    val progress = imeCollapseProgress()?.let { minOf(it, localProgress) } ?: localProgress
    val width = constraints.maxWidth
    val actionSize = 48.dp.roundToPx().coerceAtMost(width / 2)
    val sideInset = (actionSize * (1f - progress)).roundToInt()
    val actionRowHeight = (actionSize * progress).roundToInt()
    // Let multiline text grow within the expanding container instead of jumping
    // to its full five-line height as soon as the editor receives focus.
    val singleLineHeight = maxOf(56.dp.roundToPx(), lineHeight.roundToPx() + 32.dp.roundToPx())
    val textHeightLimit = singleLineHeight + (4 * lineHeight.toPx() * progress).roundToInt()
    val fieldWidth = (width - 2 * sideInset).coerceAtLeast(0)
    val fieldPlaceable = measurables[0].measure(Constraints(
      minWidth = fieldWidth, maxWidth = fieldWidth,
      maxHeight = minOf(textHeightLimit, (constraints.maxHeight - actionRowHeight).coerceAtLeast(0)),
    ))
    val actionConstraints = Constraints.fixed(actionSize, actionSize)
    val attachPlaceable = measurables[1].measure(actionConstraints)
    val optionsPlaceable = measurables[2].measure(Constraints.fixed(width - 2 * actionSize, actionSize))
    val sendPlaceable = measurables[3].measure(actionConstraints)
    val height = constraints.constrainHeight(maxOf(fieldPlaceable.height, actionSize) + actionRowHeight)
    val actionY = ((height - actionSize) - (fieldPlaceable.height - actionSize).coerceAtLeast(0) *
      (1f - progress) / 2f).roundToInt().coerceAtLeast(0)
    layout(width, height) {
      fieldPlaceable.placeRelative(sideInset, 0)
      attachPlaceable.placeRelative(0, actionY)
      optionsPlaceable.placeRelative(actionSize, actionY)
      sendPlaceable.placeRelative(width - actionSize, actionY)
    }
  }
}
