package com.sextant.app.ui.components

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.sextant.app.ui.theme.SextantMotion
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

// A page kept on screen for a transition must not take Back from the committed page.
private val LocalBackActive = staticCompositionLocalOf { true }
private const val BackSlideDurationMillis = 240
private const val BackPreviewFraction = 0.85f
private val BackPreviewEasing = CubicBezierEasing(0f, 0f, 0f, 1f)

private val LocalSharedPageBounds =
  staticCompositionLocalOf<(@Composable (Any) -> Modifier)?> { null }

@Composable
internal fun sharedPageBounds(key: Any): Modifier =
  LocalSharedPageBounds.current?.invoke(key) ?: Modifier

/** Each nested navigation level owns its keys and lets ancestor keys pass through. */
@Composable
internal fun <T> SextantSharedPageContent(
  targetState: T,
  depth: (T) -> Int,
  sharedKeys: Set<Any>,
  modifier: Modifier = Modifier,
  backTarget: T = targetState,
  backEnabled: Boolean = true,
  onBack: (() -> Unit)? = null,
  content: @Composable (T) -> Unit,
) {
  val parent = LocalSharedPageBounds.current
  SharedTransitionLayout(modifier) {
    SextantPageContent(targetState, depth, backTarget = backTarget, backEnabled = backEnabled, onBack = onBack) { page ->
      val pageScope = this
      val bounds: @Composable (Any) -> Modifier = { key ->
        if (key in sharedKeys) {
          Modifier.sharedBounds(
            sharedContentState = rememberSharedContentState(key),
            animatedVisibilityScope = pageScope,
          )
        } else {
          parent?.invoke(key) ?: Modifier
        }
      }
      CompositionLocalProvider(LocalSharedPageBounds provides bounds) { content(page) }
    }
  }
}

/**
 * 动效包装层。
 *
 * 只放「怎么动」，不放任何颜色、圆角或尺寸 token。Expressive 的动效原则是——位移用空间弹簧，
 * 颜色与透明度用临界阻尼的效果弹簧，反馈要短、要在手指上，不要循环装饰。
 */

/**
 * 主页面切换：按底栏标签顺序，新旧页面沿水平方向同步平移。
 *
 * 用 `AnimatedContent` + 弹簧而不是默认的淡入淡出，因为底部导航的切换是有方向的
 * ——用户按的是「更右」还是「更左」的标签，位移把这个方向说清楚。
 */
@Composable
fun SextantTabContent(
  selectedIndex: Int,
  modifier: Modifier = Modifier,
  content: @Composable (Int) -> Unit,
) {
  val backActive = LocalBackActive.current
  // 弹簧来自 CompositionLocal，而 transitionSpec 不是 composable lambda，
  // 所以先把值取出来再传进去。
  val spatialSpec = SextantMotion.defaultSpatial<IntOffset>()
  AnimatedContent(
    targetState = selectedIndex,
    modifier = modifier.clipToBounds(),
    transitionSpec = {
      val direction = if (targetState > initialState) {
        AnimatedContentTransitionScope.SlideDirection.Left
      } else {
        AnimatedContentTransitionScope.SlideDirection.Right
      }
      slideIntoContainer(direction, animationSpec = spatialSpec) togetherWith
        slideOutOfContainer(direction, animationSpec = spatialSpec)
    },
    label = "tabContent",
  ) { index ->
    CompositionLocalProvider(LocalBackActive provides (backActive && index == selectedIndex)) {
      content(index)
    }
  }
}

/** 子页面与面板共用层级方向；内容必须按传入的目标绘制，才能保留离场页面。 */
@Composable
fun <T> SextantPageContent(
  targetState: T,
  depth: (T) -> Int,
  modifier: Modifier = Modifier,
  backTarget: T = targetState,
  backEnabled: Boolean = true,
  onBack: (() -> Unit)? = null,
  content: @Composable AnimatedContentScope.(T) -> Unit,
) {
  val spatial = SextantMotion.defaultSpatial<IntOffset>()
  val size = SextantMotion.defaultSpatial<IntSize>()
  val effects = SextantMotion.fastEffects<Float>()
  val backActive = LocalBackActive.current
  val transition = if (onBack == null) {
    updateTransition(targetState, label = "pageContent")
  } else {
    val pageState = remember { SeekableTransitionState(targetState) }
    val pageTransition = rememberTransition(pageState, label = "pageContent")
    var backInProgress by remember { mutableStateOf(false) }
    val canGoBack = backActive && backEnabled && targetState != backTarget
    val latestBackState by rememberUpdatedState(targetState to canGoBack)

    PredictiveBackHandler(enabled = canGoBack) { events ->
      // The dispatcher can deliver a gesture before a change to enabled takes effect.
      if (!canGoBack) {
        events.collect { }
        return@PredictiveBackHandler
      }
      backInProgress = true
      try {
        events.collect { event ->
          if (pageState.currentState != targetState) pageState.snapTo(targetState)
          // Keep part of the current page visible until the gesture is committed,
          // even once Android reports full progress.
          val previewFraction = BackPreviewEasing.transform(event.progress) * BackPreviewFraction
          pageState.seekTo(previewFraction, backTarget)
        }
        if (latestBackState == (targetState to true)) onBack()
      } finally {
        backInProgress = false
      }
    }

    LaunchedEffect(targetState, backInProgress) {
      if (!backInProgress) {
        if (pageState.currentState == targetState && pageState.targetState != targetState) {
          // Rewind the same transition after a cancelled gesture.
          val durationMillis = (pageTransition.totalDurationNanos / 1_000_000 * pageState.fraction).toInt()
          animate(pageState.fraction, 0f, animationSpec = tween(durationMillis, easing = LinearEasing)) { fraction, _ ->
            launch {
              if (fraction > 0f) pageState.seekTo(fraction) else pageState.snapTo(targetState)
            }
          }
        } else {
          pageState.animateTo(targetState)
        }
      }
    }
    pageTransition
  }
  transition.AnimatedContent(
    modifier = modifier.clipToBounds(),
    transitionSpec = {
      val goingBack = depth(this.targetState) < depth(initialState)
      if (onBack != null && goingBack) {
        // Equal-duration tracks use the eased preview fraction directly.
        // Slide the pages side by side so both remain legible throughout the preview.
        val slide = tween<IntOffset>(BackSlideDurationMillis, easing = LinearEasing)
        return@AnimatedContent (
          slideIntoContainer(AnimatedContentTransitionScope.SlideDirection.Right, animationSpec = slide) togetherWith
            slideOutOfContainer(AnimatedContentTransitionScope.SlideDirection.Right, animationSpec = slide)
          ).using(SizeTransform(clip = true, sizeAnimationSpec = { _, _ ->
            tween(BackSlideDurationMillis, easing = LinearEasing)
          }))
      }
      val direction = if (goingBack) -1 else 1
      (slideInHorizontally(spatial) { it / 8 * direction } + fadeIn(effects) togetherWith
        slideOutHorizontally(spatial) { -it / 12 * direction } + fadeOut(effects))
        .using(SizeTransform(clip = true, sizeAnimationSpec = { _, _ -> size }))
    },
  ) { page ->
    CompositionLocalProvider(LocalBackActive provides (backActive && page == targetState)) {
      content(page)
    }
  }
}
