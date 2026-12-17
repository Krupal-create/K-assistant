package com.kariappa.k

import java.util.Locale

/**
 * Offline "brain": turns what you said into a [Command] with plain rules.
 * Fast, free and works without internet. Anything it can't match becomes
 * [Command.Unknown] and goes to the AI fallback (if you allowed it).
 */
object CommandParser {

    // ---- clean-up ----
    private val WAKE_PREFIX = Regex("""^(?:(?:hey|hi|ok|okay)\s+)?(?:k|kay|kei|kaye|key|cay|okay)\b[\s,]*""")
    private val POLITE = Regex("""^(?:please|can you|could you|would you|will you|i want you to|go ahead and|just)\s+""")

    // ---- rules ----
    private val CANCEL = Regex("""^(?:cancel|stop|never ?mind|nothing|exit|bye|go away|that's all|leave it)$""")
    private val TIME = Regex("""^(?:what(?:'s| is)?\s+(?:the\s+)?(?:current\s+)?time(?:\s+now)?|what time is it(?:\s+now)?|time(?:\s+now)?|tell me the time|current time)$""")
    private val DATE = Regex("""^(?:what(?:'s| is)?\s+(?:the\s+|today's\s+)?date(?:\s+today)?|what day is (?:it|today)|today's date|date(?:\s+today)?)$""")

    private const val SAYING = """(?:saying|that says|and say|telling|that|message|:)"""
    private const val MSG_WORD = """(?:sms|text message|text|message|msg)"""
    private val WA_1 = Regex("""^(?:send\s+)?(?:an?\s+)?whats ?app(?:\s+message)?\s+(?:to\s+)?(.+?)(?:\s+$SAYING\s+(.+))?$""")
    private val WA_2 = Regex("""^(?:send\s+)?(?:an?\s+)?$MSG_WORD\s+(?:to\s+)?(.+?)\s+(?:on|in|via)\s+whats ?app(?:\s+$SAYING\s+(.+))?$""")
    private val SMS_FULL = Regex("""^(?:send\s+)?(?:an?\s+)?$MSG_WORD\s+(?:to\s+)?(.+?)\s+$SAYING\s+(.+)$""")
    private val SMS_BARE = Regex("""^(?:send\s+)?(?:an?\s+)?$MSG_WORD\s+(?:to\s+)?(.+)$""")
    private val TELL_THAT = Regex("""^tell\s+(.+?)\s+that\s+(.+)$""")
    private val TELL = Regex("""^tell\s+(\S+)\s+(.+)$""")
    private val CALL = Regex("""^(?:make\s+an?\s+(?:phone\s+)?call\s+to|give\s+(?:a\s+)?call\s+to|call|dial|phone|ring)\s+(?:to\s+)?(.+?)(?:\s+(?:now|on (?:mobile|phone|speaker)))?$""")

    private val TORCH = Regex("""\b(?:torch|flash ?light)\b""")
    private val OFF = Regex("""\b(?:off|disable|stop|close)\b""")
    private val ALARM = Regex("""\balarm\b|\bwake me\b""")
    private val TIMER = Regex("""\btimer\b|\bcount ?down\b""")
    private val NAV = Regex("""^(?:navigate|directions|get directions|take me|drive|route|show (?:me )?the way)\s+(?:to\s+)?(.+)$""")
    private val NAV_2 = Regex("""^how (?:do|can) i (?:get|go|reach)\s+(?:to\s+)?(.+)$""")
    private val YT_1 = Regex("""^(?:play|watch|search|find)\s+(.+?)\s+on\s+youtube$""")
    private val YT_2 = Regex("""^(?:search\s+|open\s+)?youtube\s+(?:for\s+|and (?:search|play)\s+)?(.+)$""")
    private val PLAY = Regex("""^(?:play|watch)\s+(.+)$""")
    private val CAMERA = Regex("""\b(?:camera|(?:take|click|capture)\s+an?\s+(?:photo|picture|pic|selfie|snap))\b""")
    private val SELFIE = Regex("""\bselfie\b|\bfront camera\b""")
    private val PANEL_VERB = Regex("""^(?:turn|switch|open|enable|disable|connect|show|start|stop)\b|\b(?:on|off|settings)$""")
    private val BATTERY = Regex("""\bbattery\b""")
    private val SEARCH = Regex("""^(?:search(?:\s+google)?|google|look up|find out)\s+(?:for\s+|about\s+)?(.+)$""")
    // ---- on-screen control ----
    private val G_BACK = Regex("""^(?:go\s+)?back$|^previous (?:screen|page)$""")
    private val G_HOME = Regex("""^(?:go\s+(?:to\s+)?)?home(?:\s+screen)?$""")
    private val G_RECENTS = Regex("""^(?:show\s+|open\s+)?(?:recent apps|recents|switch apps|app switcher)$""")
    private val G_NOTIF = Regex("""^(?:open\s+|show\s+|pull down\s+)?(?:my\s+|the\s+)?notifications?(?:\s+panel)?$""")
    private val G_QS = Regex("""^(?:open\s+|show\s+)?quick settings$""")
    private val G_LOCK = Regex("""^(?:lock|lock up)(?:\s+(?:the|my))?(?:\s+(?:phone|screen|device|mobile))?$|^screen lock$|^turn off (?:the )?screen$""")
    private val UNLOCK = Regex("""^(?:unlock|open)(?:\s+(?:the|my))?\s+(?:phone|screen|device|mobile)$|^unlock$""")
    private val SEND = Regex("""^send(?:\s+it|\s+(?:the|this)\s+(?:email|mail|message))?$""")
    private val G_SHOT = Regex("""^(?:take\s+(?:a\s+)?)?screen ?shot$""")
    private val SCROLL = Regex("""^(?:scroll|swipe|move|go)\s+(up|down|left|right)(?:\s+.*)?$""")
    private val NEXT_ITEM = Regex("""^(?:next|show next)\s+(?:video|reel|short|post|story|one)$""")
    private val PREV_ITEM = Regex("""^(?:previous|last)\s+(?:video|reel|short|post|story|one)$""")
    private val LONG_PRESS = Regex("""^(?:long press|long-press|press and hold|hold)\s+(?:on\s+)?(?:the\s+)?(.+)$""")
    private val SUBMIT = Regex("""^(?:press enter|hit enter|press search|submit|press go|press done)$""")
    private val TAP = Regex("""^(?:tap|click|press|select|hit|touch)\s+(?:on\s+)?(?:the\s+)?(.+?)(?:\s+button)?$""")
    private val TYPE = Regex("""^(?:type|write|enter text)\s+(.+)$""")
    private val SEARCH_HERE = Regex("""^search\s+(?:for\s+)?(.+?)\s+(?:here|in this app|in the app|on this page)$""")
    private val M_PAUSE = Regex("""^(?:pause|stop)(?:\s+(?:the\s+)?(?:music|song|video|playback|audio))?$""")
    private val M_PLAY = Regex("""^(?:play|resume|continue)(?:\s+(?:the\s+)?(?:music|song|video|playback))?$""")
    private val M_NEXT = Regex("""^(?:next|skip)(?:\s+(?:song|track))?$|^(?:play\s+)?next\s+(?:song|track)$""")
    private val M_PREV = Regex("""^(?:previous|last)\s+(?:song|track)$""")

    private val OPEN = Regex("""^(?:open|launch|start|run|go to|show)\s+(?:the\s+|my\s+)?(.+?)(?:\s+app)?$""")

    fun normalize(raw: String): String {
        var t = raw.lowercase(Locale.ROOT).trim()
            .replace("a.m.", "am").replace("p.m.", "pm")
            .replace("wi-fi", "wifi")
            .replace(Regex("""[!?¿¡]"""), "")
            .replace(Regex("""[.,]+$"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
        t = WAKE_PREFIX.replaceFirst(t, "").trim()
        repeat(3) { t = POLITE.replaceFirst(t, "").trim() }
        t = t.removeSuffix(" please").removeSuffix(" for me").trim()
        return t
    }

    /** Google gives several guesses for what you said; prefer the first one that is a real command. */
    fun best(alternatives: List<String>): String =
        alternatives.firstOrNull { it.isNotBlank() && parse(it) !is Command.Unknown }
            ?: alternatives.firstOrNull { it.isNotBlank() }.orEmpty()

    fun parse(raw: String): Command {
        val t = normalize(raw)
        if (t.isBlank()) return Command.Unknown(raw)

        if (M_PAUSE.matches(t) && t != "stop") return Command.Media(MediaKey.PAUSE)
        if (CANCEL.matches(t)) return Command.Cancel
        if (M_PLAY.matches(t)) return Command.Media(MediaKey.PLAY)
        if (M_NEXT.matches(t)) return Command.Media(MediaKey.NEXT)
        if (M_PREV.matches(t)) return Command.Media(MediaKey.PREVIOUS)
        if (UNLOCK.matches(t)) return Command.Unlock
        if (G_LOCK.matches(t)) return Command.Global(GlobalAct.LOCK)
        if (TIME.matches(t)) return Command.TellTime
        if (DATE.matches(t)) return Command.TellDate

        // Messaging first, so words inside the message ("volume", "battery"...) don't trigger other rules.
        WA_2.matchEntire(t)?.let { return Command.WhatsApp(name(it.groupValues[1]), original(raw, it.groupValues[2])) }
        WA_1.matchEntire(t)?.let { return Command.WhatsApp(name(it.groupValues[1]), original(raw, it.groupValues[2])) }
        SMS_FULL.matchEntire(t)?.let { return Command.Sms(name(it.groupValues[1]), original(raw, it.groupValues[2])) }
        TELL_THAT.matchEntire(t)?.let {
            if (it.groupValues[1] != "me") return Command.Sms(name(it.groupValues[1]), original(raw, it.groupValues[2]))
        }
        TELL.matchEntire(t)?.let {
            if (it.groupValues[1] != "me") return Command.Sms(name(it.groupValues[1]), original(raw, it.groupValues[2]))
        }
        SMS_BARE.matchEntire(t)?.let { return Command.Sms(name(it.groupValues[1]), "") }
        CALL.matchEntire(t)?.let { return Command.Call(name(it.groupValues[1])) }
        TYPE.matchEntire(t)?.let { return Command.TypeText(original(raw, it.groupValues[1])) }
        SEARCH_HERE.matchEntire(t)?.let { return Command.SearchInApp(it.groupValues[1].trim()) }

        if (TORCH.containsMatchIn(t)) return Command.Flashlight(on = !OFF.containsMatchIn(t))

        if (ALARM.containsMatchIn(t)) {
            val time = parseTime(t) ?: return Command.NeedMoreInfo("For what time? Say something like: set an alarm for 6:30 am.")
            return Command.SetAlarm(time.first, time.second)
        }
        if (TIMER.containsMatchIn(t)) {
            val secs = parseDuration(t) ?: return Command.NeedMoreInfo("For how long? Say something like: set a timer for 10 minutes.")
            return Command.SetTimer(secs)
        }

        volume(t)?.let { return Command.Volume(it) }
        NAV.matchEntire(t)?.let { return Command.Navigate(it.groupValues[1].trim()) }
        NAV_2.matchEntire(t)?.let { return Command.Navigate(it.groupValues[1].trim()) }
        YT_1.matchEntire(t)?.let { return Command.YouTube(it.groupValues[1].trim()) }
        YT_2.matchEntire(t)?.let { return Command.YouTube(it.groupValues[1].trim()) }
        if (CAMERA.containsMatchIn(t)) return Command.OpenCamera(selfie = SELFIE.containsMatchIn(t))
        panel(t)?.let { return Command.OpenPanel(it) }
        if (UNLOCK.matches(t)) return Command.Unlock
        if (SEND.matches(t)) return Command.Tap("send")
        if (G_BACK.matches(t)) return Command.Global(GlobalAct.BACK)
        if (G_HOME.matches(t)) return Command.Global(GlobalAct.HOME)
        if (G_RECENTS.matches(t)) return Command.Global(GlobalAct.RECENTS)
        if (G_NOTIF.matches(t)) return Command.Global(GlobalAct.NOTIFICATIONS)
        if (G_QS.matches(t)) return Command.Global(GlobalAct.QUICK_SETTINGS)
        if (G_LOCK.matches(t)) return Command.Global(GlobalAct.LOCK)
        if (G_SHOT.matches(t)) return Command.Global(GlobalAct.SCREENSHOT)
        SCROLL.matchEntire(t)?.let {
            val finger = it.groupValues[1]
            // "swipe up" moves the finger up = content scrolls down
            val dir = when (finger) {
                "up" -> if (t.startsWith("swipe")) Dir.DOWN else Dir.UP
                "down" -> if (t.startsWith("swipe")) Dir.UP else Dir.DOWN
                "left" -> if (t.startsWith("swipe")) Dir.RIGHT else Dir.LEFT
                else -> if (t.startsWith("swipe")) Dir.LEFT else Dir.RIGHT
            }
            return Command.Scroll(dir)
        }
        if (NEXT_ITEM.matches(t)) return Command.Scroll(Dir.DOWN)
        if (PREV_ITEM.matches(t)) return Command.Scroll(Dir.UP)
        LONG_PRESS.matchEntire(t)?.let { return Command.LongPress(it.groupValues[1].trim()) }
        if (SUBMIT.matches(t)) return Command.Submit
        TAP.matchEntire(t)?.let { return Command.Tap(it.groupValues[1].trim()) }
        if (BATTERY.containsMatchIn(t)) return Command.Battery
        SEARCH.matchEntire(t)?.let { return Command.WebSearch(it.groupValues[1].trim()) }
        PLAY.matchEntire(t)?.let { return Command.YouTube(it.groupValues[1].trim()) }
        OPEN.matchEntire(t)?.let { return Command.OpenApp(it.groupValues[1].trim()) }

        return Command.Unknown(raw)
    }

    // ---- helpers ----

    private fun name(s: String) = s.trim().removePrefix("to ").removePrefix("my ").trim()

    /** Recover the original casing of the message part ("I'm on the way" instead of "i'm on the way"). */
    private fun original(raw: String, piece: String): String {
        val p = piece.trim()
        if (p.isEmpty()) return ""
        val i = raw.lowercase(Locale.ROOT).lastIndexOf(p)
        val text = if (i >= 0) raw.substring(i, i + p.length) else p
        return text.replaceFirstChar { it.uppercaseChar() }
    }

    private fun volume(t: String): VolumeDir? = when {
        Regex("""\bunmute\b""").containsMatchIn(t) -> VolumeDir.UNMUTE
        Regex("""^(?:mute|silence)\b|\bmute (?:the )?(?:phone|sound|volume|media)\b""").containsMatchIn(t) -> VolumeDir.MUTE
        Regex("""\b(?:max|maximum|full)\b.*\b(?:volume|sound)\b|\b(?:volume|sound)\b.*\b(?:max|maximum|full)\b""").containsMatchIn(t) -> VolumeDir.MAX
        Regex("""\b(?:volume|sound)\b.*\b(?:up|increase|higher|louder|raise)\b|\b(?:increase|raise|turn up)\b.*\b(?:volume|sound)\b|^louder$""").containsMatchIn(t) -> VolumeDir.UP
        Regex("""\b(?:volume|sound)\b.*\b(?:down|decrease|lower|reduce|less)\b|\b(?:decrease|lower|reduce|turn down)\b.*\b(?:volume|sound)\b|^(?:quieter|softer)$""").containsMatchIn(t) -> VolumeDir.DOWN
        else -> null
    }

    private fun panel(t: String): Panel? {
        if (Regex("""^(?:open\s+)?(?:phone\s+)?settings$""").matches(t)) return Panel.SETTINGS
        if (!PANEL_VERB.containsMatchIn(t)) return null
        return when {
            Regex("""\bwi ?fi\b""").containsMatchIn(t) -> Panel.WIFI
            Regex("""\bbluetooth\b""").containsMatchIn(t) -> Panel.BLUETOOTH
            Regex("""\bmobile data\b|\binternet\b|\bdata connection\b""").containsMatchIn(t) -> Panel.INTERNET
            else -> null
        }
    }

    // ---- numbers, times, durations ----

    private val UNITS: Map<String, Int> = listOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
    ).withIndex().associate { it.value to it.index }
    private val TENS = mapOf("twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50, "sixty" to 60)
    private val NUMBER_WORDS = Regex("""\b(${(UNITS.keys + TENS.keys).joinToString("|")})\b""")

    fun wordsToDigits(s: String): String {
        var t = s.replace("an hour and a half", "90 minutes")
            .replace("one and a half hours", "90 minutes")
            .replace("half an hour", "30 minutes")
            .replace("half hour", "30 minutes")
        t = Regex("""\b(twenty|thirty|forty|fifty)[\s-](one|two|three|four|five|six|seven|eight|nine)\b""")
            .replace(t) { (TENS.getValue(it.groupValues[1]) + UNITS.getValue(it.groupValues[2])).toString() }
        t = NUMBER_WORDS.replace(t) { ((UNITS[it.value] ?: TENS[it.value]) ?: 0).toString() }
        t = Regex("""\ban?\s+(hour|minute|second)\b""").replace(t) { "1 " + it.groupValues[1] }
        return t
    }

    /** "6:30 am", "six thirty pm", "7 in the morning", "half past 6" -> (hour 0-23, minute). */
    fun parseTime(text: String): Pair<Int, Int>? {
        val t = wordsToDigits(text)
            .replace("o'clock", "").replace("o clock", "")
            .replace(Regex("""(\d)(am|pm)\b"""), "\$1 \$2")

        Regex("""half past (\d{1,2})""").find(t)?.let { return adjust(it.groupValues[1].toInt(), 30, t) }
        Regex("""quarter past (\d{1,2})""").find(t)?.let { return adjust(it.groupValues[1].toInt(), 15, t) }
        Regex("""quarter to (\d{1,2})""").find(t)?.let {
            val h = it.groupValues[1].toInt()
            return adjust(if (h <= 1) 12 else h - 1, 45, t)
        }

        val m = Regex("""\b(?:at|for|to|by)\s+(\d{1,2})(?:[:.](\d{2})|\s(\d{2})\b)?""").find(t)
            ?: Regex("""\b(\d{1,2})(?:[:.](\d{2})|\s(\d{2})\b)?""").find(t)
            ?: return null
        val hour = m.groupValues[1].toInt()
        val minute = m.groupValues[2].ifEmpty { m.groupValues[3] }.ifEmpty { "0" }.toInt()
        return adjust(hour, minute, t)
    }

    private fun adjust(h0: Int, m: Int, t: String): Pair<Int, Int>? {
        if (h0 !in 0..23 || m !in 0..59) return null
        var h = h0
        val pm = Regex("""\bpm\b|\bevening\b|\bafternoon\b|\bnight\b|\btonight\b""").containsMatchIn(t)
        val am = Regex("""\bam\b|\bmorning\b""").containsMatchIn(t)
        if (pm && h < 12) h += 12
        if (am && h == 12) h = 0
        return h to m
    }

    /** "10 minutes", "1 hour 30 minutes", "half an hour" -> seconds. */
    fun parseDuration(text: String): Int? {
        val t = wordsToDigits(text)
        var total = 0
        Regex("""(\d+)\s*(hours?|hrs?|minutes?|mins?|seconds?|secs?)\b""").findAll(t).forEach {
            val n = it.groupValues[1].toInt()
            val unit = it.groupValues[2]
            total += when {
                unit.startsWith("h") -> n * 3600
                unit.startsWith("m") -> n * 60
                else -> n
            }
        }
        return total.takeIf { it > 0 }
    }
}
