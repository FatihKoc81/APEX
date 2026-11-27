package com.apex.canlidublaj

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

data class DubLine(val source: String, val text: String, val speaker: Int, val female: Boolean)

data class LiveUi(
    val running: Boolean = false,
    val status: String = "",
    val warning: String = "",
    val lines: List<DubLine> = emptyList(),
    val level: Float = 0f,
    val needsEnroll: Boolean = false,
)

/** Shared between DubService and the screen. */
object LiveState {
    val ui = MutableStateFlow(LiveUi())
    fun status(s: String) = ui.update { it.copy(status = s) }
    fun warning(s: String) = ui.update { it.copy(warning = s) }
    fun line(l: DubLine) = ui.update { it.copy(lines = (it.lines + l).takeLast(8)) }
}

data class PlayUi(
    val filmId: String = "",
    val title: String = "",
    val running: Boolean = false,
    val source: String = "",     // which film app is followed
    val position: String = "",
    val line: String = "",
    val warning: String = "",
)

object PlayState { val ui = MutableStateFlow(PlayUi()) }
