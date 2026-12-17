package com.kariappa.k

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** What K's panel shows. Updated on the main thread by [KSession]; drawn by the panel and the lock-screen view. */
object KState {
    enum class Phase { IDLE, LISTENING, THINKING, SPEAKING, CONFIRM }

    var phase by mutableStateOf(Phase.IDLE)
    var heard by mutableStateOf("")
    var reply by mutableStateOf("")
    var level by mutableFloatStateOf(0f)
    var confirm by mutableStateOf<String?>(null)
    /** Small status line, e.g. "Offline mode" or a problem. */
    var note by mutableStateOf("")
}

/** Lets the UI and helper screens reach the running session. */
object KBus {
    @Volatile
    var session: KSession? = null
}
