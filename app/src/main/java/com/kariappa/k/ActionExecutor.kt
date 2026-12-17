package com.kariappa.k

import android.Manifest
import android.app.KeyguardManager
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Turns a [Command] into a real phone action — but only if you allowed that
 * capability in K's settings. Every "can't do it" comes with the reason.
 */
class ActionExecutor(private val ctx: Context, private val prefs: KPrefs) {

    fun execute(cmd: Command): Outcome {
        val cap = cmd.capability
        if (cap != null && !prefs.isAllowed(cap)) {
            return Outcome.Done("I'm not allowed to ${cap.verb}, Sir. You can switch that on in K's settings.")
        }
        return guard {
            when (cmd) {
                is Command.Call -> call(cmd)
                is Command.Sms -> sms(cmd)
                is Command.WhatsApp -> whatsapp(cmd)
                is Command.ComposeEmail -> composeEmail(cmd.to, cmd.subject, cmd.body)
                is Command.OpenApp -> openApp(cmd.app)
                is Command.Flashlight -> flashlight(cmd.on)
                is Command.SetAlarm -> setAlarm(cmd.hour, cmd.minute)
                is Command.SetTimer -> setTimer(cmd.seconds)
                is Command.Volume -> volume(cmd.direction)
                is Command.Navigate -> navigate(cmd.place)
                is Command.WebSearch -> {
                    val c = ScreenControl.forContext(ctx, cmd)
                    if (c is Command.SearchInApp) screen(c) else webSearch(cmd.query)
                }
                is Command.YouTube -> youtube(cmd.query)
                is Command.OpenCamera -> camera(cmd.selfie)
                Command.TellTime -> Outcome.Done("It's ${SimpleDateFormat("h:mm a", Locale.ENGLISH).format(Date())}, Sir.")
                Command.TellDate -> Outcome.Done("Today is ${SimpleDateFormat("EEEE, d MMMM", Locale.ENGLISH).format(Date())}, Sir.")
                Command.Battery -> battery()
                is Command.OpenPanel -> panel(cmd.panel)
                Command.Unlock -> unlock()
                is Command.Global -> if (cmd.act == GlobalAct.LOCK) lock() else screen(cmd)
                is Command.Scroll, is Command.Tap, is Command.TypeText, is Command.SearchInApp,
                is Command.LongPress, Command.Submit -> screen(cmd)
                is Command.Media -> {
                    ScreenControl.media(ctx, cmd.key)
                    Outcome.Done("")
                }
                is Command.Say -> Outcome.Done(cmd.text)
                is Command.NeedMoreInfo -> Outcome.Done(cmd.prompt)
                Command.Cancel -> Outcome.Done("Okay, Sir.")
                is Command.Unknown -> Outcome.Done("Sorry Sir, I don't know how to do that yet.")
            }
        }
    }

    private inline fun guard(block: () -> Outcome): Outcome = try {
        block()
    } catch (e: SecurityException) {
        Log.w(TAG, "blocked", e)
        Outcome.Done("Android blocked that, Sir, because a permission is missing. Please check K's permissions.")
    } catch (e: Exception) {
        Log.e(TAG, "action failed", e)
        Outcome.Done("That didn't work, Sir. ${e.message?.take(80) ?: ""}")
    }

    private fun missing(vararg perms: String): Array<String> = perms.filter {
        ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED
    }.toTypedArray()

    private fun notFound(name: String) =
        Outcome.Done("I couldn't find $name in your contacts, Sir. Try the name exactly as it's saved.")

    private val locked: Boolean
        get() = ctx.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    /** Starts another app. If the phone is locked, shows the unlock screen first. */
    private fun launch(intent: Intent, unlock: Boolean = true): Boolean {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            if (unlock && locked) {
                ctx.startActivity(
                    Intent(ctx, UnlockActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra(UnlockActivity.EXTRA_THEN, intent)
                )
            } else {
                ctx.startActivity(intent)
            }
            true
        } catch (e: ActivityNotFoundException) {
            false
        }
    }

    private fun simProblem(): String? {
        val tm = ctx.getSystemService(TelephonyManager::class.java) ?: return "This device can't make calls or send SMS, Sir."
        return when (tm.simState) {
            TelephonyManager.SIM_STATE_READY -> null
            TelephonyManager.SIM_STATE_ABSENT -> "There's no SIM card in the phone, Sir."
            TelephonyManager.SIM_STATE_PIN_REQUIRED, TelephonyManager.SIM_STATE_PUK_REQUIRED -> "The SIM is locked, Sir."
            else -> null // dual-SIM phones often report UNKNOWN for the default slot; let Android decide
        }
    }

    // ---------- Calls & messages ----------

    private fun call(cmd: Command.Call): Outcome {
        val isNumber = cmd.contact.none { it.isLetter() }
        val need = if (isNumber) missing(Manifest.permission.CALL_PHONE)
        else missing(Manifest.permission.CALL_PHONE, Manifest.permission.READ_CONTACTS)
        if (need.isNotEmpty()) {
            return Outcome.NeedsPermission(need, "I need phone and contacts permission to call, Sir.") { call(cmd) }
        }
        simProblem()?.let { return Outcome.Done(it) }
        val c = ContactsHelper.find(ctx, cmd.contact) ?: return notFound(cmd.contact)
        val doCall: () -> Outcome = {
            Outcome.Done("Calling ${c.name}, Sir.", endSession = true, after = {
                if (!launch(Intent(Intent.ACTION_CALL, Uri.fromParts("tel", c.number, null)), unlock = false)) {
                    launch(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", c.number, null)))
                }
            })
        }
        return if (prefs.mustConfirm(Capability.CALLS)) Outcome.NeedsConfirm("Call ${c.name}, Sir?", doCall) else doCall()
    }

    private fun sms(cmd: Command.Sms): Outcome {
        val need = missing(Manifest.permission.SEND_SMS, Manifest.permission.READ_CONTACTS)
        if (need.isNotEmpty()) {
            return Outcome.NeedsPermission(need, "I need SMS and contacts permission to send messages, Sir.") { sms(cmd) }
        }
        if (cmd.message.isBlank()) {
            return Outcome.Done("What should the message say, Sir? Say, for example: message ${cmd.contact} saying I'm on the way.")
        }
        simProblem()?.let { return Outcome.Done(it) }
        val c = ContactsHelper.find(ctx, cmd.contact) ?: return notFound(cmd.contact)
        val send: () -> Outcome = {
            guard {
                val sm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    ctx.getSystemService(SmsManager::class.java)
                } else {
                    @Suppress("DEPRECATION") SmsManager.getDefault()
                }
                sm.sendMultipartTextMessage(c.number, null, sm.divideMessage(cmd.message), null, null)
                Outcome.Done("Message sent to ${c.name}, Sir.")
            }
        }
        return if (prefs.mustConfirm(Capability.SMS)) {
            Outcome.NeedsConfirm("Send “${cmd.message}” to ${c.name}, Sir?", send)
        } else send()
    }

    private fun whatsapp(cmd: Command.WhatsApp): Outcome {
        val need = missing(Manifest.permission.READ_CONTACTS)
        if (need.isNotEmpty()) {
            return Outcome.NeedsPermission(need, "I need contacts permission for WhatsApp, Sir.") { whatsapp(cmd) }
        }
        val c = ContactsHelper.find(ctx, cmd.contact) ?: return notFound(cmd.contact)
        if (cmd.message.isBlank()) {
            openWhatsApp(c.number, "")
            return Outcome.Done("Opening ${c.name} on WhatsApp, Sir.")
        }
        val send: () -> Outcome = {
            if (!openWhatsApp(c.number, cmd.message)) Outcome.Done("WhatsApp isn't installed, Sir.")
            else if (ScreenControl.enabled) {
                // Tap WhatsApp's Send button once the chat has opened.
                ScreenControl.perform(ctx, Command.Tap("send"), 2500)
                Outcome.Done("Sending it to ${c.name} on WhatsApp, Sir.")
            } else {
                Outcome.Done("The message is typed in WhatsApp, Sir. Tap send, or switch on Accessibility for K so I can send it myself.")
            }
        }
        return if (prefs.mustConfirm(Capability.WHATSAPP)) {
            Outcome.NeedsConfirm("Send “${cmd.message}” to ${c.name} on WhatsApp, Sir?", send)
        } else send()
    }

    private fun openWhatsApp(number: String, message: String): Boolean {
        val text = if (message.isBlank()) "" else "?text=" + Uri.encode(message)
        val uri = Uri.parse("https://wa.me/${toInternational(number)}$text")
        return launch(Intent(Intent.ACTION_VIEW, uri).setPackage("com.whatsapp")) ||
            launch(Intent(Intent.ACTION_VIEW, uri).setPackage("com.whatsapp.w4b")) ||
            launch(Intent(Intent.ACTION_VIEW, uri))
    }

    /** WhatsApp needs a country code. 10-digit numbers are treated as Indian (+91). */
    private fun toInternational(raw: String): String {
        val plus = raw.trim().startsWith("+")
        val d = raw.filter { it.isDigit() }
        return when {
            plus -> d
            d.startsWith("00") -> d.drop(2)
            d.length == 11 && d.startsWith("0") -> "91" + d.drop(1)
            d.length == 10 -> "91$d"
            else -> d
        }
    }

    /** Opens Gmail (or any mail app) with the email ready to send. */
    fun composeEmail(to: String, subject: String, body: String): Outcome {
        val base = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .putExtra(Intent.EXTRA_TEXT, body)
        if (to.contains("@")) base.putExtra(Intent.EXTRA_EMAIL, arrayOf(to))
        val ok = launch(Intent(base).setPackage("com.google.android.gm")) || launch(base)
        if (!ok) return Outcome.Done("I couldn't find an email app, Sir. Please install Gmail.")
        return Outcome.Done(
            if (to.contains("@")) "It's ready in Gmail, Sir. Say “send” when you want me to send it."
            else "It's ready in Gmail, Sir. Add who it's for, then say “send”."
        )
    }

    // ---------- Apps ----------

    private fun openApp(name: String): Outcome {
        val pm = ctx.packageManager
        val target = TextUtil.norm(name).replace(" ", "")
        if (target.isEmpty()) return Outcome.Done("Which app should I open, Sir?")

        @Suppress("DEPRECATION")
        val apps = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        ).filter { it.activityInfo.packageName != ctx.packageName }

        val best = apps
            .map { it to TextUtil.matchScore(TextUtil.norm(it.loadLabel(pm).toString()).replace(" ", ""), target) }
            .minByOrNull { it.second }
        if (best == null || best.second >= TextUtil.NO_MATCH) {
            // Not an app: maybe a button or tab on screen ("open comments").
            if (ScreenControl.enabled && ScreenControl.currentApp(ctx) != null) return screen(Command.Tap(name))
            return Outcome.Done("I couldn't find an app called $name on your phone, Sir.")
        }
        val info = best.first.activityInfo
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(info.packageName, info.name)
            .addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        if (!launch(intent)) return Outcome.Done("Android didn't let me open $name, Sir.")
        return Outcome.Done("Opening ${best.first.loadLabel(pm)}, Sir.")
    }

    // ---------- The app on screen ----------

    private fun screen(cmd: Command): Outcome {
        if (!ScreenControl.enabled) {
            return Outcome.Done(
                "To work inside apps I need Accessibility access, Sir. Turn on K in the list I'm opening.",
                after = { ScreenControl.openAccessibilitySettings(ctx) },
            )
        }
        val doIt: () -> Outcome = {
            // K's panel doesn't cover the app, so the action can run straight away.
            ScreenControl.perform(ctx, cmd, 150) { msg -> KBus.session?.notify(msg) }
            Outcome.Done("")
        }
        if (ScreenControl.isDestructive(cmd)) {
            val what = (cmd as? Command.Tap)?.target ?: "do that"
            return Outcome.NeedsConfirm("Shall I $what, Sir? It may not be undoable.", doIt)
        }
        return doIt()
    }

    // ---------- Lock & unlock ----------

    private fun lock(): Outcome {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return Outcome.Done("Locking needs Android 9 or newer, Sir.")
        if (!ScreenControl.enabled) {
            return Outcome.Done(
                "To lock the phone I need Accessibility access, Sir. Turn on K in the list I'm opening.",
                after = { ScreenControl.openAccessibilitySettings(ctx) },
            )
        }
        return Outcome.Done("Locking now, Sir.", endSession = true, after = {
            ScreenControl.perform(ctx, Command.Global(GlobalAct.LOCK), 300)
        })
    }

    private fun unlock(): Outcome {
        if (!locked) return Outcome.Done("Your phone is already unlocked, Sir.")
        if (!prefs.voiceIdActive) {
            return Outcome.Done("For your safety, voice unlock needs Voice ID, Sir. Train your voice in K's settings and turn on “Only respond to my voice”.")
        }
        if (KBus.session?.voiceVerified != true) {
            return Outcome.Done("I couldn't confirm it's your voice, Sir, so I won't unlock. Say “Hey K” clearly, then “unlock my phone”.")
        }
        if (!prefs.unlockEnabled || prefs.pinEncrypted.isBlank()) {
            return Outcome.Done("Voice unlock is off, Sir. Turn it on and save your PIN in K's Security settings.")
        }
        if (!ScreenControl.enabled) {
            return Outcome.Done("To type your PIN I need Accessibility access for K, Sir.")
        }
        return Outcome.Done("Unlocking, Sir.", endSession = true, after = {
            ctx.startActivity(
                Intent(ctx, UnlockActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(UnlockActivity.EXTRA_USE_PIN, true)
            )
        })
    }

    // ---------- Device ----------

    private fun flashlight(on: Boolean): Outcome {
        val cm = ctx.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return Outcome.Done("This phone doesn't have a flashlight, Sir.")
        return try {
            cm.setTorchMode(id, on)
            Outcome.Done(if (on) "Torch on, Sir." else "Torch off, Sir.")
        } catch (e: Exception) {
            Outcome.Done("The camera is busy, Sir, so I can't use the torch right now.")
        }
    }

    private fun setAlarm(h: Int, m: Int): Outcome {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, h)
            .putExtra(AlarmClock.EXTRA_MINUTES, m)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "K alarm")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (!launch(intent, unlock = false)) return Outcome.Done("I couldn't find a clock app, Sir.")
        val hour12 = if (h % 12 == 0) 12 else h % 12
        return Outcome.Done(String.format(Locale.ENGLISH, "Alarm set for %d:%02d %s, Sir.", hour12, m, if (h < 12) "AM" else "PM"))
    }

    private fun setTimer(seconds: Int): Outcome {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "K timer")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (!launch(intent, unlock = false)) return Outcome.Done("I couldn't find a clock app, Sir.")
        return Outcome.Done("Timer set for ${humanDuration(seconds)}, Sir.")
    }

    private fun humanDuration(s: Int): String {
        val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
        return listOfNotNull(
            if (h > 0) "$h hour${if (h > 1) "s" else ""}" else null,
            if (m > 0) "$m minute${if (m > 1) "s" else ""}" else null,
            if (sec > 0) "$sec second${if (sec > 1) "s" else ""}" else null,
        ).joinToString(" ")
    }

    private fun volume(d: VolumeDir): Outcome {
        val am = ctx.getSystemService(AudioManager::class.java)
        val s = AudioManager.STREAM_MUSIC
        val ui = AudioManager.FLAG_SHOW_UI
        when (d) {
            VolumeDir.UP -> repeat(2) { am.adjustStreamVolume(s, AudioManager.ADJUST_RAISE, ui) }
            VolumeDir.DOWN -> repeat(2) { am.adjustStreamVolume(s, AudioManager.ADJUST_LOWER, ui) }
            VolumeDir.MUTE -> am.adjustStreamVolume(s, AudioManager.ADJUST_MUTE, ui)
            VolumeDir.UNMUTE -> am.adjustStreamVolume(s, AudioManager.ADJUST_UNMUTE, ui)
            VolumeDir.MAX -> am.setStreamVolume(s, am.getStreamMaxVolume(s), ui)
        }
        return Outcome.Done(
            when (d) {
                VolumeDir.UP -> "Volume up."
                VolumeDir.DOWN -> "Volume down."
                VolumeDir.MUTE -> ""
                VolumeDir.UNMUTE -> "Sound is back, Sir."
                VolumeDir.MAX -> "Volume at maximum, Sir."
            }
        )
    }

    private fun battery(): Outcome {
        val bm = ctx.getSystemService(BatteryManager::class.java)
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return Outcome.Done("Battery is at $pct percent${if (bm.isCharging) " and charging" else ""}, Sir.")
    }

    private fun panel(p: Panel): Outcome {
        val q = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val intent = when (p) {
            Panel.WIFI -> Intent(if (q) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS)
            Panel.INTERNET -> Intent(if (q) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIRELESS_SETTINGS)
            Panel.BLUETOOTH -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            Panel.SETTINGS -> Intent(Settings.ACTION_SETTINGS)
        }
        if (!launch(intent)) return Outcome.Done("I couldn't open that setting, Sir.")
        // Android doesn't let normal apps flip Wi-Fi/Bluetooth directly, so K opens the switch for you.
        return Outcome.Done(
            when (p) {
                Panel.WIFI -> "Here's your Wi-Fi switch, Sir. Android only lets you flip it yourself."
                Panel.BLUETOOTH -> "Here's Bluetooth, Sir."
                Panel.INTERNET -> "Here are your internet controls, Sir."
                Panel.SETTINGS -> "Opening settings, Sir."
            }
        )
    }

    // ---------- Web, maps, media ----------

    private fun navigate(place: String): Outcome {
        val nav = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(place)))
            .setPackage("com.google.android.apps.maps")
        if (!launch(nav) && !launch(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(place))))) {
            return Outcome.Done("I couldn't find a maps app, Sir.")
        }
        return Outcome.Done("Starting directions to $place, Sir.")
    }

    private fun webSearch(q: String): Outcome {
        val ok = launch(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q)) ||
            launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q))))
        return Outcome.Done(if (ok) "Searching for $q, Sir." else "I couldn't open a browser, Sir.")
    }

    private fun youtube(q: String): Outcome {
        val ok = launch(Intent(Intent.ACTION_SEARCH).setPackage("com.google.android.youtube").putExtra("query", q)) ||
            launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q))))
        return Outcome.Done(if (ok) "Here's $q on YouTube, Sir." else "I couldn't open YouTube, Sir.")
    }

    private fun camera(selfie: Boolean): Outcome {
        val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
        if (selfie) {
            intent.putExtra("android.intent.extras.CAMERA_FACING", 1)
                .putExtra("android.intent.extras.LENS_FACING_FRONT", 1)
                .putExtra("android.intent.extra.USE_FRONT_CAMERA", true)
        }
        if (!launch(intent)) return Outcome.Done("I couldn't open the camera, Sir.")
        return Outcome.Done(if (selfie) "Smile, Sir!" else "Opening the camera, Sir.")
    }

    companion object {
        private const val TAG = "K"
    }
}
