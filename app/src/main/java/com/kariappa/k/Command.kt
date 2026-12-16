package com.kariappa.k

enum class VolumeDir { UP, DOWN, MUTE, UNMUTE, MAX }
enum class Panel { WIFI, BLUETOOTH, INTERNET, SETTINGS }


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
        is Command.Volume -> Capability.VOLUME
        is Command.Navigate -> Capability.NAVIGATION
        is Command.WebSearch, is Command.YouTube -> Capability.SEARCH
        is Command.OpenCamera -> Capability.CAMERA
        Command.TellTime, Command.TellDate, Command.Battery -> Capability.INFO
        is Command.OpenPanel -> Capability.PANELS
        is Command.Say -> Capability.AI
        is Command.NeedMoreInfo, Command.Cancel, is Command.Unknown -> null
    }

/** What happens after K tries to run a command. */
sealed interface Outcome {
    /** Speak [speech], then run [after] (if any), then close. */
    data class Done(
        val speech: String,
        val closeAfter: Boolean = true,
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
