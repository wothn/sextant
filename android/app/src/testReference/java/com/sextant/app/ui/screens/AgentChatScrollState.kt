package com.sextant.app.ui.screens

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource

@Stable
internal class AgentChatScrollState(
  val list: LazyListState = LazyListState(),
  initiallyFollowing: Boolean = true,
) {
  var following by mutableStateOf(initiallyFollowing)
    private set

  val userScroll = object : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
      if (source == NestedScrollSource.UserInput && available.y != 0f) following = false
      return Offset.Zero
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
      if (source == NestedScrollSource.UserInput && consumed.y < 0f && !list.canScrollForward) following = true
      return Offset.Zero
    }
  }

  fun requestBottom() {
    following = true
  }

  companion object {
    val Saver = listSaver<AgentChatScrollState, Any>(
      save = { listOf(it.list.firstVisibleItemIndex, it.list.firstVisibleItemScrollOffset, it.following) },
      restore = { AgentChatScrollState(LazyListState(it[0] as Int, it[1] as Int), it[2] as Boolean) },
    )
  }
}

@Composable
internal fun rememberAgentChatScrollState(conversationId: String?): AgentChatScrollState {
  val state = key("chronological", conversationId) {
    rememberSaveable(saver = AgentChatScrollState.Saver) { AgentChatScrollState() }
  }
  LaunchedEffect(state) {
    val list = state.list
    snapshotFlow { Triple(list.layoutInfo, list.isScrollInProgress, state.following) }.collect { (layout, scrolling, _) ->
      if (layout.totalItemsCount == 0) return@collect
      // A fling or a viewport resize can reach the bottom without another drag event.
      if (!scrolling && !list.canScrollForward) state.requestBottom()
      if (state.following && list.canScrollForward) {
        list.scrollToItem(layout.totalItemsCount - 1)
      }
    }
  }
  return state
}
