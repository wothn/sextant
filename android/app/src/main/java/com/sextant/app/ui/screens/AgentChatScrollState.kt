package com.sextant.app.ui.screens

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable

/** The chat uses reverseLayout, so index zero is always the bottom, even as messages grow. */
@Stable
internal class AgentChatScrollState(
  val list: LazyListState = LazyListState(),
) {
  var bottomRequest by mutableIntStateOf(0)
    private set

  fun requestBottom() {
    bottomRequest++
  }

  companion object {
    val Saver = listSaver<AgentChatScrollState, Any>(
      save = { listOf(it.list.firstVisibleItemIndex, it.list.firstVisibleItemScrollOffset) },
      restore = { AgentChatScrollState(LazyListState(it[0] as Int, it[1] as Int)) },
    )
  }
}

@Composable
internal fun rememberAgentChatScrollState(conversationId: String?): AgentChatScrollState {
  val state = key(conversationId) {
    rememberSaveable(saver = AgentChatScrollState.Saver) { AgentChatScrollState() }
  }
  LaunchedEffect(state, state.bottomRequest) {
    if (state.bottomRequest > 0) state.list.animateScrollToItem(0)
  }
  return state
}
