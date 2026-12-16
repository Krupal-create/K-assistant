# K — personal voice assistant (Android, Kotlin)

**New in v2:** your logo, Jarvis-style full-screen listening sphere, Voice ID (wakes only for your voice),
face lock on opening, Jarvis-like British voice with greeting, and follow-up conversation with the AI.

Say **"Hey K"** (or tap the tile/icon), speak a command, and K does it on your phone —
but only the things you've allowed in K's own permission switches.

## How it works

```
 "Hey K"  ──►  WakeWordService (Vosk, offline, always-on)
                    │ frees the mic, opens…
                    ▼
            AssistantActivity (sheet over any app / lock screen)
                    │ Google speech-to-text (en-IN)
                    ▼
            CommandParser  ── offline rules (fast, free)
                    │ not understood?
                    ▼
            GroqBrain  ── AI picks an action (only if "AI fallback" is ON)
                    │
                    ▼
            ActionExecutor ── checks YOUR switches → asks "yes or no?" for calls/SMS → acts → speaks
```

| File | What it does |
|---|---|
| `MainActivity.kt` | Setup checklist, "Hey K" switch, per-action permission switches, Groq key |
| `AssistantActivity.kt` + `AssistantSheet.kt` | The listening sheet: listen → understand → confirm → act → reply |
| `WakeWordService.kt` | Foreground service that listens for "Hey K" offline |
| `VoskModels.kt` | Downloads the ~36 MB Indian-English wake-word model on first use |
| `CommandParser.kt` | Offline rules (calls, SMS, WhatsApp, apps, alarms, timers, torch, volume, maps, search, YouTube, camera, Wi-Fi/BT panels, time/date/battery) |
| `GroqBrain.kt` | AI fallback (Groq, JSON mode) |
| `ActionExecutor.kt` | Runs the action, enforcing your switches |
| `Capability.kt` | The list of switchable abilities + saved settings |
| `KTileService.kt` | Quick Settings "Talk to K" tile |

## Run it

1. Open the `K` folder in **Android Studio** (Ladybug or newer). Let Gradle sync. Accept any suggested AGP/Gradle upgrade.
2. Plug in your phone (USB debugging on) → **Run**.
3. In K:
   - **Allow** microphone & notifications
   - **Download** the wake-word model (Wi-Fi)
   - **Display over other apps** → allow (so "Hey K" can pop up anywhere)
   - **No battery restrictions** → allow (so Android doesn't kill the listener)
   - Turn on **Listen for "Hey K"**
   - Turn each action on/off under **What K is allowed to do**. Turning one on asks for the Android permission it needs.
   - (Optional) paste a free key from console.groq.com/keys for the AI fallback.
4. Add the tile: pull down Quick Settings → edit (pencil) → drag **Talk to K** in.

## Things Android doesn't allow (and what K does instead)

- **Toggling Wi-Fi / Bluetooth / mobile data directly**: blocked for normal apps since Android 10. K opens the quick panel with the switch.
- **Sending WhatsApp silently**: K opens the chat with your message typed; you tap send.
- **Starting the mic listener after reboot** on Android 14+: open K once after a restart.
- **Unlocking**: if the phone is locked and the action opens an app, K asks you to unlock first. Calls, alarms and timers work while locked.

## Tuning "Hey K"

"K" is a very short word, so you may get some false triggers. In `WakeWordService.kt`:
- `GRAMMAR` lists the phrases the detector is allowed to hear. Removing `"hey k"` and keeping `"hey kay"` makes it stricter.
- For a pro-grade detector, swap Vosk for Picovoice Porcupine with a custom "Hey K" keyword. It needs a free access key.

## Adding a new command

1. Add a case to `Command` (and its `capability`).
2. Add a rule in `CommandParser.parse`.
3. Handle it in `ActionExecutor.execute`.
4. Add it to the AI prompt in `GroqBrain.SYSTEM_PROMPT`.
