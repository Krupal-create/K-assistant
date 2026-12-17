package com.kariappa.k

enum class VolumeDir { UP, DOWN, MUTE, UNMUTE, MAX }
enum class Panel { WIFI, BLUETOOTH, INTERNET, SETTINGS }
enum class GlobalAct { BACK, HOME, RECENTS, NOTIFICATIONS, QUICK_SETTINGS, LOCK, SCREENSHOT }
/** Direction the CONTENT should move: DOWN = see what's below (finger swipes up). */
enum class Dir { UP, DOWN, LEFT, RIGHT }
enum class MediaKey { PLAY_PAUSE, PLAY, PAUSE, NEXT, PREVIOUS }

/** What the user asked for, after parsing (offline rules or AI). */
sealed interface Command {
    data class Call(val contact: String) : Command
    data class Sms(val contact: String, val message: String) : Command
    data class WhatsApp(val contact: String, val message: String) : Command
    data class OpenApp(val app: String) : Command
    data class Flashlight(val on: Boolean) : Command
    data class SetAlarm(val hour: Int, val minute: Int) : Command
    data class SetTimer(val seconds: Int) : Command
    data class Volume(val direction: VolumeDir) : Command
    data class Navigate(val place: String) : Command
    data class WebSearch(val query: String) : Command
    data class YouTube(val query: String) : Command
    data class OpenCamera(val selfie: Boolean) : Command
    data object TellTime : Command
    data object TellDate : Command
    data object Battery : Command
    data class OpenPanel(val panel: Panel) : Command
    data object Unlock : Command
    data class ComposeEmail(val to: String, val subject: String, val body: String) : Command

    // ---- Controlling whatever app is on screen (needs K's Accessibility service) ----
    data class Global(val act: GlobalAct) : Command
    data class Scroll(val dir: Dir) : Command
    data class Tap(val target: String) : Command
    data class TypeText(val text: String) : Command
    data class SearchInApp(val query: String) : Command
    data class LongPress(val target: String) : Command
    data object Submit : Command
    data class Media(val key: MediaKey) : Command

    /** A spoken answer from the AI. */
    data class Say(val text: String) : Command
    /** K understood the intent but needs more detail (e.g. alarm without a time). */
    data class NeedMoreInfo(val prompt: String) : Command
    data object Cancel : Command
    data class Unknown(val text: String) : Command
}

val Command.capability: Capability?
    get() = when (this) {
        is Command.Call -> Capability.CALLS
        is Command.Sms -> Capability.SMS
        is Command.WhatsApp -> Capability.WHATSAPP
        is Command.OpenApp -> Capability.OPEN_APPS
        is Command.Flashlight -> Capability.FLASHLIGHT
        is Command.SetAlarm, is Command.SetTimer -> Capability.ALARMS
        is Command.Volume, is Command.Media -> Capability.VOLUME
        is Command.Navigate -> Capability.NAVIGATION
        is Command.WebSearch, is Command.YouTube -> Capability.SEARCH
        is Command.OpenCamera -> Capability.CAMERA
        Command.TellTime, Command.TellDate, Command.Battery -> Capability.INFO
        is Command.OpenPanel -> Capability.PANELS
        is Command.ComposeEmail -> Capability.EMAIL
        Command.Unlock -> Capability.LOCK
        is Command.Global -> if (act == GlobalAct.LOCK) Capability.LOCK else Capability.SCREEN
        is Command.Scroll, is Command.Tap, is Command.TypeText, is Command.SearchInApp,
        is Command.LongPress, Command.Submit -> Capability.SCREEN
        is Command.Say -> Capability.AI
        is Command.NeedMoreInfo, Command.Cancel, is Command.Unknown -> null
    }

/** What happens after K tries to run a command. */
sealed interface Outcome {
    /**
     * Speak [speech], then run [after] (if any).
     * [endSession] = close K afterwards (e.g. a phone call started, phone locked).
     */
    data class Done(
        val speech: String,
        val endSession: Boolean = false,
        val after: (() -> Unit)? = null,
    ) : Outcome

    /** Ask "yes or no?" first; run [action] only on yes. */
    class NeedsConfirm(val question: String, val action: () -> Outcome) : Outcome

    /** An Android permission is missing; request it, then [retry]. */
    class NeedsPermission(
        val permissions: Array<String>,
        val reason: String,
        val retry: () -> Outcome,
    ) : Outcome
}
