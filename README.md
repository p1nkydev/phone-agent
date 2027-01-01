# Personal Agent 0.20.0

Personal Agent is an Android app with a Ukrainian interface for home controls,
monthly utility bills and voice-assisted SIM calls. Set up each feature separately.
Only voice calls require an OpenAI API key and Android Wireless debugging.

## Install or update

1. On Android 13 or later, open [Android debug build](https://github.com/p1nkydev/phone-agent/actions/workflows/android.yml) and select a successful run on `main`.
2. Sign in to GitHub, download **phone-agent-lab-debug** from **Artifacts**, unzip it and install the APK.
3. Open **Дім** for home features. For calls, follow [Phone Agent](#phone-agent).

Signed builds from `main` can update an existing installation with the same
application ID and certificate. Pull request builds run tests without publishing an APK.

The chart icon opens cleaning history, heating comfort or the six-month bill
summary. The lights tab has no usage tracking or statistics. Tap anywhere on
a bill card to expand or collapse it. Its payment checkbox works separately.

## Дім · Smart Life

In Smart Life, go to **Профіль → Налаштування → Обліковий запис і безпека**
and copy **User Code**. Enter it in Personal Agent’s Smart Life settings,
select **Створити QR-код**, then scan and approve the request in Smart Life.
The request appears as **Home Assistant** and grants account access.
Personal Agent stores the session on the phone.

### Lighting

Adjust the brightness by room. The card tint follows the slider as you drag. If a wall switch
cuts power, turn it back on and refresh the device list. If commands fail on
Wi-Fi, try **Smart Life через мобільну мережу**. This uses mobile data for
Tuya requests even while Wi-Fi is connected. Refresh after an unconfirmed
command before sending another one.

### Underfloor heating

Check room temperature, humidity where available, and the thermostat target.
For manual adjustments, put the thermostat in manual mode and unlock it.
Home is the default. Tap **Я йду** to preview a 2 °C reduction from the
daytime targets for selected rooms. Confirm to pause their night schedule.
Use **Я вдома** to restore the saved daytime targets and resume scheduling.
Applying an away scene stops forecast control. Enable it again after returning. The forecast uses Open-Meteo for Ivano-Frankivsk.
Room area, heating response time, supply temperature and up to 14 days of
local observations help estimate how each room responds.

### Ніч і провітрювання

1. Open **Дім → Тепла підлога → Нічний режим** and enable the daily schedule.
2. Choose the rooms, start and end times in Kyiv time, and one reduction of
   1–5 °C for all selected rooms. The initial settings are 22:00–07:00 and 1 °C.
3. Tap **Зберегти розклад**. To disable the schedule, switch it off and save again.

**Враховувати інерцію** is on by default. Set bedtime and wake time, then
review the estimated cooling and heating start times for each room. The app
uses separate heating and cooling estimates, recent samples, supply temperature
and a fresh forecast when available. With sparse history it uses room settings
and fallback rates. Each lead is capped at four hours and half of the preceding
period. Turn compensation off to switch targets at the scheduled times.

For example, a 2 °C reduction changes a bedroom target from 25 °C to 23 °C.
The actual room temperature changes gradually. Forecast adjustments skip rooms
while the app holds their night targets. At the end of the schedule or after
disabling it, the app restores the previous target if the thermostat still
reports the night value. A manual change takes precedence.

The schedule starts disabled. Android checks it roughly every 15 minutes
with an internet connection. Power saving or loss of connectivity can delay
both the evening change and morning restoration.

### Ventilation

In heating settings, enable **Провітрювання** for each desired room. Personal
Agent monitors temperatures through Smart Life instead of using window_check.
A foreground service with an ongoing notification samples roughly once per
minute. This uses data and battery. Android sleep and cloud delays can cause
missed readings. A 1 °C drop within five minutes triggers a temporary target
about 3 °C below the reading, bounded by 16 °C and thermostat limits.
The app attempts to restore the previous target after 15 minutes or when
disabled, provided the room still has the temporary target. A second Android
worker backs up restoration. Loss of connectivity, force-stop, unpairing or a
locked thermostat can delay or prevent it. Check the thermostat directly if
the app cannot restore it. A cooldown guards against repeated triggers.

## Дім · Комунальні послуги

Add a service, enter its tariff and meter readings, and copy the calculated
amount into your banking app. Previous readings are kept locally. After paying,
mark the service as paid to update the monthly total and see when all bills
are covered. Payment status is entered manually. Removing a service preserves
earlier history.

## Дім · Roborock S5 Max

Open Дім, request an email code and sign in to Roborock. Use the refresh
control to check the current battery and room list. Select named rooms,
power and 1–3 passes. Choosing a new power changes the robot's setting.
For wet cleaning, check mop detection, choose water flow and configure rinse
pauses. Allow notifications for rinse reminders. Cleaning history is available in the app.
To refresh names after editing rooms, disconnect and reconnect Roborock.

The optional ChatGPT switch requires pairing with the private bridge (0.4.0+).
The Android service polls every 12 seconds while enabled, independently
of the call receiver. No OpenAI key or ADB is required for home controls.
Device sleep, network loss or Android process termination may interrupt
delivery. Re-enable after reboot. Commands expire before claim after 45s.
If confirmation is lost, refresh state before trying another action.

Roborock uses an unofficial cloud protocol. Only one S5 Max in the account
is supported. Robot credentials remain encrypted with Android Keystore on
the phone. The private bridge receives room names, selections and status.
Protocol reference and synthetic test fixture: python-roborock 7.41.0.
Test on a real robot before relying on remote control.

## Phone Agent

Android companion for a private ChatGPT bridge and SIM calls using the embedded
local ADB runtime. No separate Shizuku app, desktop or root is needed.
The embedded runtime, actual two-way telephone audio and automatic port detection
require physical-device validation on each supported Android version.

### Call setup

Choose a model, preview a supported voice, edit the greeting and speaking style,
and set the maximum call duration in seconds. The limit includes dialing and
ringing. Carrier and API charges may apply.

1. Install the signed debug artifact from the Android debug build workflow. Existing
   installations using the same signing certificate can update in place.
2. Open **Налаштування → Підключення** and pair the private ChatGPT Bridge,
   then enter your own OpenAI API key. The bridge endpoint is still specific to its
   owner; sharing the APK does not grant anyone access to that private Site.
3. Open **Доступ до телефону**. Enable Developer options and Wireless debugging
   on Wi-Fi. Open Android's pairing-code dialog and enter only the six digits
   into the Phone Agent notification; the app discovers the pairing port and
   then tries to launch the local phone runtime. Manual port entry remains
   available when discovery fails. Pairing and system approval are still
   explicit user actions. Discovery only accepts addresses belonging to this
   device.
4. In **Діагностика**, run all checks and share the sanitized text report if
   anything fails. Checks do not dial, capture audio, consume a call command, or
   start paid inference. The API model check is metadata only; actual voice and
   audio routing need a separate confirmed test call with a consenting peer.
5. On Home, connect the receiver. If already paired, Phone Agent tries to
   start its runtime automatically (including after reboot when Wireless
   debugging is available). It waits up to 20 minutes for one call, then
   stops after delivering the result. The independent shell watchdog still bounds
   the call and verifies hangup.

## Architecture and development

- `:domain` (plain Kotlin/JVM): profile, model selection, ports, call use case,
  conversation completion, DTMF, PCM and unit tests.
- `:data`: encrypted preferences and local history, private bridge HTTPS client,
  OpenAI metadata check, bounded redacted event journal.
- `:telephony`: UID-checked shell Binder/AIDL, Android Telecom, audio routing,
  verified call lifecycle and Android adapter. Original Binder descriptor and
  transaction IDs retained.
- `:voice`: Realtime and Live voice engines, shared WebSocket configuration.
- `:shell-runtime`: local-only ADB pairing/bootstrap and Binder handoff.
- `:diagnostics`: read-only self-test orchestration and export.
- `:app`: Koin composition root, ViewModel/StateFlow, Compose screens and
  foreground receiver. UI cannot issue privileged native operations directly
  except explicit runtime setup/stop.

No secrets, numbers, task prompts, raw audio or transcripts are intentionally
included in diagnostic reports. Up to 50 call result summaries are stored in
encrypted app-local history and may contain personal information; clear history
from Settings. The diagnostic journal is bounded to 250 events and contains
fixed status codes and redacted exception stack frames.

### Build and test

Build using JDK 17, Android SDK 35, Gradle wrapper:

```sh
./gradlew :domain:test :data:testDebugUnitTest :telephony:testDebugUnitTest :voice:testDebugUnitTest :shell-runtime:testDebugUnitTest :diagnostics:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug
```

The connection screen shows saved integrations without displaying their
credential fields. Settings navigate back after successful writes; failures
keep the current form open. The embedded runtime depends on device firmware and Wireless debugging availability.

## Persistent debug signing (v0.4.2 onward)

Main-branch APKs use one persistent debug signing certificate. GitHub Actions
restores the keystore from the encrypted repository secret `PHONE_AGENT_DEBUG_KEYSTORE_BASE64`,
verifies the APK certificate, and removes the restored file. PR builds compile and
test without publishing an installable APK.

One-time setup (on a trusted computer with JDK 17 and GitHub CLI):

```sh
gh auth login
bash scripts/setup-debug-signing.sh
```

The setup script creates a private local PKCS12 keystore and stores it in the
repository secret; it refuses to overwrite an existing secret. Retain a secure
backup of the file it reports. The standard debug keystore password is **not**
a security boundary; the private key must remain private. Never commit it.
Existing APKs signed with a previous ephemeral CI key require one final reinstall.
Subsequent main APKs can be upgraded in place as long as the signing key and
application ID remain unchanged. For local builds with the same certificate, set
`PHONE_AGENT_DEBUG_KEYSTORE` to the absolute path to the retained keystore.

<details>
<summary>Call timing and audio diagnostics</summary>

The voice transport starts connecting during ringing. Realtime also configures
the session then; Live starts its model session only after verified ACTIVE.
No telephone PCM is read or written and no voice response is requested before
the call and audio routes are verified. Unanswered/cancelled calls close the
warmed connection.

The bridge task can start with `[DIRECT] ` for a known human (skip the menu
classifier) or `[IVR] ` for an expected automated menu. The marker is removed
from the spoken task. Unmarked tasks use automatic detection. Realtime AUTO
uses a 500 ms initial VAD silence and restores the usual 1800 ms after the
opening or DTMF; Live retains its provider-controlled turn detection.
Silent automatic detection waits 1500 ms instead of 3200 ms, but an explicit
IVR call retains 3200 ms and post-key transfers retain 12 s. The local voice
test uses DIRECT. The diagnostic journal includes `answer_to_first_pcm_ms`
(measured from Telecom's verified ACTIVE state to the first accepted uplink
write, not the exact time speech becomes audible on the peer's phone).

</details>

<details>
<summary>Historical release notes and experimental setup through 0.5.8</summary>

The following sections describe previous builds and their historical POC steps,
not the current setup instructions.

## Phone Agent Lab (v0.1)

**An experimental, offline Android diagnostic tool, not yet an AI phone agent.**
The goal of this first version is to establish whether a stock Pixel 9 Pro (Android 17)
can read SIM-call downlink audio and inject generated PCM into the uplink using an
ADB-backed Shizuku UserService. No root, bootloader unlock, custom dialer, API key,
cloud backend or additional host is required for this experiment.

There is no device validation yet. System audio interception is vendor/OS-dependent;
a passing permission check, successful AudioRecord initialization, or AudioTrack.write
alone does not establish successful two-way audio. A real second participant must
confirm the test.

## Build

Requirements:

- Android Studio supporting AGP 8.9.2 (or command-line Android development tools)
- JDK 17 (Gradle JDK and Java toolchain)
- Android SDK Platform 35 and Build Tools 35.0.0
- Network access to download Gradle, Android/Google Maven and Maven Central dependencies

The repository includes the official Gradle 8.11.1 wrapper. The wrapper JAR and
distribution checksum were checked against [Gradle release checksums](https://gradle.org/release-checksums/).
The app uses Kotlin 2.1.10, Compose BOM 2025.03.00, Activity Compose 1.10.1, and
Shizuku API/provider 13.1.5. minSdk 33; compileSdk/targetSdk 35. Running on a newer
Android OS does not require compiling against that OS. The hidden APIs may have
changed by Android 17; that is exactly what this experiment checks.

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On Windows use `gradlew.bat`. Alternatively open the repository in Android Studio,
sync Gradle and run the app on the phone. On GitHub, the **Android debug build**
workflow runs the tests and produces a debug APK artifact when Actions and connector
permissions allow it. Do not assume that a newly pushed workflow has passed until
its run is green. There is no release key or production signing.

## Setup on the phone

1. Install Shizuku from its [official project](https://shizuku.rikka.app/) and start
   it with wireless debugging in Developer Options ([guide](https://shizuku.rikka.app/guide/setup/)).
   Shizuku must show that it is running. The app requires shell UID 2000, not root.
   Android normally requires starting Shizuku again after a reboot.
2. Install the debug APK. Open **Phone Agent Lab**, tap **Connect / grant access**,
   and approve the specific Shizuku permission. Never approve an unknown APK.
3. Tap **Refresh diagnostics**. Check UID 2000, permissions, `AudioManager.mode`,
   `isPstnCallAudioInterceptable`, and any TELEPHONY input/output devices.
   Outside a normal answered call, `MODE_NORMAL` is expected.
4. Use your normal Phone app to start an ordinary cellular SIM call with a
   consenting person (have a second person listen on their own phone).
   Do not test with an unsuspecting business or emergency/premium number.
   The experiment does not attempt to call any number automatically.
5. Once the call is answered, return to Phone Agent Lab, refresh diagnostics again,
   and confirm that the mode is **IN_CALL**. Check the consent box.
6. First select **Call redirection / shell identity**, 8 kHz, and tap
   **Read downlink meter (12 s)**. Keep locally silent, ask the other person to
   speak (then stay silent), and check whether RMS/peak and non-silent frame counts
   change with their speech. Repeat with the local microphone muted via normal
   Phone UI to distinguish actual downlink PCM from acoustic microphone pickup.
   Restore mute state afterwards. Try 16 kHz if initialization fails.
7. Separately tap **Send 0.6 s test tone**. The other person should hear a brief
   low/high two-note signal. A local sound or sample count is NOT enough:
   ensure the remote person actually hears the signal. Repeat with the local mic
   muted in the normal Phone UI to rule out a locally played sound leaking into
   the mic. Muting can also disable legitimate injected audio on some devices,
   so report both muted and unmuted results.
8. Test the other route options separately if useful. Tap **Copy diagnostic text**
   then report the output, route, sample rate, actual remote behavior, and whether
   the meter followed the peer's voice. No raw audio is logged or copied.
9. Tap **Stop now** or uncheck consent to cancel. End the ordinary call yourself.
   Disconnect the UserService when finished.

### Route choices

| Route | Downlink | Uplink |
|---|---|---|
| Call redirection / shell identity | AOSP VOICE_DOWNLINK capture preset plus PSTN call redirection, explicit shell attribution | USAGE_CALL_ASSISTANT plus PSTN call redirection, explicit shell attribution |
| AudioManager platform helpers | Hidden SystemApi helper getCallDownlinkExtractionAudioRecord | Hidden SystemApi helper getCallUplinkInjectionAudioTrack |
| Direct telephony route | VOICE_DOWNLINK source, preferred TELEPHONY input and verified routed device | Voice communication track, preferred TELEPHONY output and verified routed device before non-silent PCM |

The direct mode does not silently fall back to the microphone, speaker or a
different peripheral: samples from an unverified input route are discarded, and
no tone will be sent unless the output route is explicitly TELEPHONY. The call
redirection APIs may not report a conventional routed device; they can also be
rejected by the installed framework. The UI deliberately labels every option as
a hypothesis, not a guaranteed working route.

The screen reports shell permission grants (not grants to the normal application).
A permissions denial is NOT fixed by granting arbitrary app permissions or root
access; report it as a device restriction. The helper path is included to compare
it against the explicitly attributed builder path (the helper may reject the
UserService's attribution).

### Troubleshooting

- **Not in call:** the normal phone call may still be ringing, disconnected, VoIP
  or an unsupported route. The app requires both MODE_IN_CALL and Telecom's
  ongoing-call flag.
- **UID is not 2000:** restart Shizuku in wireless-debugging mode. Do not root the
  phone to try this lab.
- **isPstnCallAudioInterceptable is false:** system call redirection may be
  unsupported; try the direct route only if TELEPHONY devices are exposed.
- **NoSuchMethodException / SecurityException / unsupported build:** hidden APIs
  or permissions may differ on the firmware; send the diagnostic text.
- **No PCM / always zero:** try the alternate rate, then another route. If the
  route sounds local instead of remote, report the failure. Do not increase the
  tone volume or attempt repeated automatic tests.
- **Audio seems affected:** tap Stop, leave the app, end the test call if necessary,
  disconnect and revoke Shizuku access. The lab never changes system audio mode,
  default phone roles, volume, global routing, or AppOps settings.
- After testing, revoke Shizuku access if you do not need it.

## Architecture and scope

- The Compose UI connects through the Shizuku permission flow to a separate,
  shell-UID UserService. Binder requests explicitly authorize each bounded probe.
- The service restricts calling UID, requires an answered normal call and polls
  its state. A test stops on cancellation, caller process death, call ending,
  app leaving the foreground, or its deadline (12 seconds for metering, 3 seconds
  for a 0.6-second tone). Android/HAL operations themselves may take additional
  time to return; no always-on background tests are supported by this version.
- Downlink data is reduced in memory to normalized RMS/peak and frame counters;
  raw buffers are cleared. The output signal is synthesized at a modest amplitude.
  No call recording, transcript, contact data, phone number, internet permission,
  audio upload, external API, background call recording or automatic dialing.
- There is no Realtime model, task queue, call management, or ChatGPT plugin yet.
  Do not use this for actual calls until hardware support is established. Those
  modules depend on the first two experiments succeeding.
- No assumption is made that the tests continue while the screen is locked;
  the screen must remain visible. A future foreground-service and call-control
  test will be a separate step.

## Technical references

- [Shizuku API/UserService (context, Binder, reserved destroy transaction)](https://github.com/RikkaApps/Shizuku-API)
- [AOSP AudioManager: system PSTN interception and uplink/downlink APIs](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/media/java/android/media/AudioManager.java)
- [AOSP Shell permission declarations](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/packages/Shell/AndroidManifest.xml)
- [AudioRecord.Builder](https://developer.android.com/reference/android/media/AudioRecord.Builder)
- [AudioTrack.Builder](https://developer.android.com/reference/android/media/AudioTrack.Builder)
- [AGP 8.9 compatibility](https://developer.android.com/build/releases/agp-8-9-0-release-notes)
- [Independent call redirection/Shizuku technical report (other test devices)](https://blog.sparktour.me/en/posts/2026/10/10/android-shizuku-cellular-sip-gateway/)


## 0.2.0 — ChatGPT bridge connectivity test

This version preserves the manual SIM audio probes and adds a separate **ChatGPT Bridge / pairing test** screen. No API costs, automatic dialing, or audio capture occur in bridge mode. Pair using the private Site link opened from the app, approve the pairing in your browser, copy the encrypted pairing envelope (not a raw credential), and paste it into the app. Start the 20-minute foreground receiver, lock the phone and ask the ChatGPT Phone Agent Bridge plugin to send a test ping. The result includes whether Android reported the screen locked. The receiver uses HTTPS, a revocable device credential, encrypted Android Keystore storage and a visible Stop notification. Re-pairing revokes prior device credentials. If Doze delays the request, repeat after configuring unrestricted battery for this personal test. No background reliability has been confirmed until tested on the actual phone.


## 0.3.0 — one experimental AI call per armed session

The manual audio diagnostics and existing Bridge pairing remain available. The
private Bridge passes only your explicitly confirmed task and the permitted
Ukrainian E.164 number to the phone; the app performs a one-shot server claim
before any dialing. There is no retry/redial after a lost claim response.
The device runs a bounded Shizuku call-control service and a separate foreground
polling receiver. It is **not** a production dialer; the full path on Android 17
requires real device testing.

1. Start Shizuku in ADB (wireless debugging) mode and approve access. If using
   dual SIM, select your normal default SIM for outgoing calls.
2. Install the APK/update and open **ChatGPT Bridge**. Pair as in 0.2.0 if
   necessary. Create a dedicated, restricted OpenAI API project key with API
   billing enabled and paste it into the password field; never paste the key
   into ChatGPT or GitHub. The key is encrypted by Android Keystore and only sent
   to api.openai.com over TLS. Remove it with **Forget OpenAI key**.
3. Tick **Arm one explicitly requested Ukrainian SIM call** and tap **Arm one
   AI call (20 min)**. Wait for the receiver's **Call readiness: ready**. The
   notification and Bridge screen can stop the session. A ping-only session is
   still free, does not dial, and requires no key or Shizuku.
4. Ask ChatGPT Phone Agent Bridge to call a consenting test participant on a
   normal Ukrainian number. Confirm the exact number and task. A call requires
   one fresh local arming, a server claim, and no existing/concurrent call. The
   receiver remains online for pings after disarming; stop and re-arm for another
   call. The 120-second cap includes dialing and ringing.
5. The app's Shizuku UserService requires a verifiable sole outgoing SIM call in
   Telecom, then opens the direct TELEPHONY downlink and uplink together at
   8 kHz. If the active call ID, route, permissions, default SIM, or audio
   access cannot be checked, it aborts. If hangup ownership is uncertain, use
   the normal Phone app to inspect/end the call yourself. No hidden fallback
   to the local microphone or speaker.
6. Once active audio is verified the phone connects directly to OpenAI's
   `gpt-realtime-2.1` WebSocket endpoint (Quality; default), or
   `gpt-realtime-2.1-mini` (Economy); carrier fees and API charges apply.
   The generated AI disclosure is played before any peer PCM is sent; the
   assistant asks permission to continue. It should stop on refusal. Only
   in-memory mono PCM (8/24 kHz conversion) is streamed to OpenAI, with no
   recording or transcript saved locally or sent to the Bridge. API data
   handling is subject to your API account's settings and OpenAI policies.
   The Bridge receives a short task result or a failure reason; it never
   receives the OpenAI key or audio.
7. Use a consenting second phone first. Verify that both parties hear one
   another, the AI identifies itself, responds appropriately, and the call
   ends. The first complete test is required before any real business calls.

Revoke Shizuku access and remove the API key if no longer needed. Device
vendor/OS-specific behavior remains unverified, including simultaneous
TELEPHONY audio, shell dialing/endCall, and exact Telecom state text on Pixel
Android 17. Polling uses a bounded 20-minute foreground wakelock for now;
Firebase and passive push delivery are deferred.

## 0.3.1 — shell attribution fix and simplified UI

The Phone Agent launch screen is now the bridge controls; manual audio probes
are still accessible from Diagnostics. Configuration stays on-device. The
dedicated call service now uses the same explicitly constructed TelecomManager
with shell attribution as the previously verified probe service, instead of
obtaining it through the delegated ContextWrapper system-service lookup.
Preflight reports the failing stage and exception details locally, so an
unexpected device permission or default-SIM failure can be identified without
starting a call. Prior pairing and credential storage are unchanged.

## 0.3.2 — device-side emergency classification

The test call reached the phone but was blocked before dialing by the shell
emergency classification. The normal Phone Agent app UID now calls Android's
TelephonyManager.isEmergencyNumber for both exact E.164 and corresponding
domestic number before permitting the authenticated shell service to dial. A
positive emergency result or a failure to verify in the app still blocks the
call. A positive shell classification also blocks it. The shell service checks
the narrow E.164 allowlist independently. Full diagnostic codes are displayed
with call results for easier device testing.

## 0.3.3 — robust Telecom state verification

The test reached Telecom dialing after the non-emergency check but the live
state parser was unable to establish an answered call. This version improves
parsing of the live call section, retries short initial dump failures within
the bounded dialing window, and reports redacted diagnostic stages. Audio
and hangup still require verified call ownership; never assume an answered
call from OFFHOOK alone or automatically retry an unanswered/unknown call.

## 0.3.4 — model selection and conversation completion

The on-device settings offer **Quality** (full GPT-Realtime-2.1, default) or
**Economy** (GPT-Realtime-2.1 mini). Stop the receiver before switching models;
the selected value is retained across restarts and applies to the next armed
session. The existing API key and pairing stay unchanged. Both models use
metered API billing.

Consent, task question playback, and a later distinct VAD speech item now
form separate local completion gates. The assistant must provide concrete
answer evidence and a task-specific summary; error/refusal/timeout remain
unsuccessful. The short result is a model paraphrase, not a verified
transcript. The device does not retain the raw audio.

## 0.3.5 — assistant profile and call duration

Open **Асистент** in the Android setup card to choose a name, a built-in
Realtime voice (Marin or Cedar), preferred conversational style, optional
opening phrase, and whether a separate permission question is required.
The AI and online-processing disclosure is always spoken. Skip the
repeated question only for people who already agreed to AI-assisted calls;
refusal still stops the conversation. Both modes require an actual
task-specific answer before reporting completion.

The maximum call duration is configurable between 30 and 600 seconds;
the default is 120 seconds and includes dialing/ringing. The phone
snapshots the settings when arming the receiver and passes the chosen
limit to the bridge, which validates it and tracks the corresponding
completion deadline. An older bridge can still impose its original
120-second ceiling. Shizuku's UserService revision is bumped to 8.

## 0.3.6 — owner-authored complete introduction

The **Повний текст привітання** field is now the entire opening, not extra words
after a fixed disclaimer. It may use the optional `{name}` placeholder. No boilerplate is
automatically appended. The permission question has its own editable text
when enabled. For previously agreeing contacts with that mode disabled, the
model delivers the user-written introduction and the first task question
in a single spoken turn. Existing optional openings migrate without loss;
the model is instructed to speak the exact text, although generated audio can
still vary and must be verified by a real call.

## 0.3.7 — unrestricted greeting text
The greeting is stored verbatim with no keyword, length, or transcript
content checks and can be empty. Technical checks for successful audio
playback and independent task-result safeguards remain.
The initial sample remains a transparent AI greeting. No forced phrases or
extra disclaimers are added; the assistant answers honestly if asked what it
is. The optional permission question is separately editable and applies only
when enabled.

## 0.3.8 — visible model selector and owner-defined call timeout

The model selector is visible even when connection settings are collapsed.
The maximum call duration is any positive whole number of seconds (Android
Int range), including dialing/ringing. The default remains 120 seconds;
the app no longer clamps to 600 seconds. The receiver waits at most 20
minutes for the command, but a claimed call is not cut short by that wait
window. The Shizuku watchdog uses the selected duration. Realtime provider
session limits and normal task completion may still end the call sooner;
the API currently limits one Realtime session to 60 minutes. No session
rollover is implemented. The bridge accepts the new values while retaining
compatibility with earlier versions.

## 0.3.9 — restore four-model selection and direct call duration

Restored the voice-model work from branch `fix/patient-turn-taking-v036`:
GPT-Live-1.1 (experimental, separate full-duplex API), GPT-Realtime-2.1,
GPT-Realtime-2.1 mini and GPT-Realtime-1.5. Live uses the current documented
GPT-6-Luna Responses delegation backend for task results and tool handling.
No automatic paid-model fallback. The owner's complete greeting and optional
separate permission question remain editable; intro transcript keyword checks
from the older branch are not restored.

The main screen has a dedicated call card with all four models and an
editable maximum number of seconds. Any positive Android Int value is
saved immediately and used for the next armed call. No 1/2/5-minute presets.
The 20-minute idle command wait and provider session limits are separate.
Live requires on-device testing with a key that has the necessary model access.

## 0.4.0 — experimental embedded local shell runtime

The new `:shell-runtime` module uses LibADB Android's Wireless Debugging
pairing and a fixed localhost-only bootstrap. The app's existing
`AgentCallService` is started as UID 2000 using `app_process`. An exported
provider accepts only shell UID 2000 with a random one-time, expiring
nonce, the expected Binder descriptor and an idle local launch. There is
no generic shell-command API or network-accessible command endpoint.
The Android Keystore encrypts the ADB RSA private key at rest. ADB disconnects
after launch; shell lifetime is bound to the companion app process.
No automatic boot start or bypass of Android pairing is implemented.
The existing Shizuku route remains an explicit fallback for testing, chosen
only if no embedded Binder is available when the receiver is armed.

To test on the primary Android user:
1. In Phone Agent, open **Вбудований shell → Налаштувати**. Enable Android
   Developer options / Wireless debugging, then use **Сполучити через
   сповіщення**. In the Android pairing dialog enter its port and 6-digit
   code separated by a space in the notification reply. Manual fields
   are also available (e.g., with split-screen). Do not send pairing codes
   to ChatGPT or the private bridge.
2. Return to Wireless debugging's main page and enter the different
   connection port in Phone Agent. Tap **Запустити shell**.
3. After UID 2000 is shown, tap **Перевірити телефонний доступ**. If
   preflight is ready, stop/uninstall external Shizuku for the test and
   arm one call. The receiver identifies its selected backend; no
   backend switching during a call. Disable Wireless debugging after
   successful handoff if the shell remains alive.
4. After reboot repeat the launch (normally not the system pairing);
   the connection port can change. Stop the embedded shell explicitly
   from its card. Device-side Android 17 validation is required.

Realtime also restores the old patient turn-taking branch: 1800 ms
server VAD silence, 350 ms post-commit grace, no new response while a
speech item is pending, and a separate spoken farewell after the
verified outcome tool. The call deadline still bounds both conversation
and farewell. User-authored greeting and arbitrary positive call duration
remain unchanged. See shell-runtime/THIRD_PARTY.md for dependencies.


## Resilient call results (0.5.3)

Realtime saves a bounded in-memory factual checkpoint before responding to a
new task reply. Live delegates the equivalent checkpoint during the conversation.
If the network, audio buffer, or call fails before the final result, the phone
returns the last checkpoint as an explicitly partial summary, not a successful
completion. A verified final result survives a failed farewell. No raw call
audio or transcripts are persisted by this change. Checkpoints cannot recover
information the model never processed, or results from older app versions.

## Independent hangup (0.5.4)

Both voice transports have a separate `hang_up` function for explicit stop
requests, refusal, or inability to continue. It preserves the factual partial
result without marking an unfinished task successful. The call runner always
stops the owned SIM call after the voice worker returns. Live also recognizes
a narrow set of direct spoken stop commands as a local fallback and bounds
farewell playback to 4.5 seconds; it does not wait for another backend answer.

## Natural Ukrainian speech (0.5.6)

Both voice transports now share a short, truthful AI introduction and natural conversational delivery instructions. The default style has a subtle Carpathian/Hutsul flavor. Legacy stock opening/style values migrate to the new defaults, while custom preferences remain editable. Consent, refusals and task verification are unchanged.

## 0.5.7 — GPT-Live opening stability

The full configured speech style, custom greeting and task remain in startup
context. In-call phase instructions are fixed and short to stay within Live's
500-token append limit. A correlated `invalid_value` rejection of a current
phase instruction permits one retry in the same session; stale instructions
are not replayed. Audio, tools, dialing and other side effects are never retried
by this handler. Diagnostics include the sanitized API parameter and recovery
count; uncorrelated or persistent failures still end safely.

## 0.5.8 — calmer first-person voice and reduced spoken waiting

The default introduction uses the selected AI name and a brief truthful AI
identification without naming the owner. Existing stock introductions and
style presets migrate; genuinely custom text is preserved. Both transports
use concise, calm speech with guidance on Ukrainian lexical stress. Live
requests fewer progress delegations, delays automatic acknowledgements and
uses a silent context update to suppress waiting phrases where supported.

</details>
