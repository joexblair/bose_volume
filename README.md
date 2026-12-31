# Bose Volume

An Android home-screen widget that controls the volume of a **Bose Music** smart speaker or
soundbar (Home Speaker 300/500, Portable Smart Speaker, Smart Soundbar 300/600/700/900/Ultra,
Music Amplifier, …) directly over your Wi‑Fi. You don't have to open the Bose app.

```
╭──────────────────────────────────────────────────────╮
│  (−)   34   (+)  (🔊)  ( Music ) ( Voice )           │
│       ━━━━──                                         │
╰──────────────────────────────────────────────────────╯
```

* **−/+** step the volume (default 3, configurable)
* **speaker icon** toggles mute
* **number** refreshes
* **profile buttons** switch between two saved sets of sound settings; the last one applied is
  highlighted

### Audio profiles

The settings screen has two profiles, laid out like the Audio page of the Bose Music app:
**Center Channel**, **Bass** and **Treble** steppers (in the speaker's own range and step) and a
**Dialogue Mode** switch. **Copy from speaker** fills a profile with what the speaker has now;
**Apply now** sends it. The name (up to 8 letters) is the label on the widget.

Applying a profile only sends values that differ from what the speaker has. A control the
speaker model doesn't have is skipped. The highlight shows the last profile applied *from this
app*; if you change the sound in the Bose app afterwards, the highlight won't know.

## Install

Download the latest APK (no GitHub sign-in needed):
**https://github.com/joexblair/bose_volume/releases/latest/download/bose-volume.apk**

Every push rebuilds it and installs over the previous version. You can also build it yourself
with Android Studio / `./gradlew :app:assembleDebug`. Then:

1. Open **Bose Volume** and **Sign in** with the Bose account your speaker is set up with.
2. **Find speakers on Wi‑Fi** and pick yours, or type its IP address.
3. Long-press the home screen → Widgets → **Bose Volume**.

## How it works (the reverse-engineered protocol)

The protocol details come from the open-source reverse-engineering of the Bose Music app in
[`pybose`](https://pypi.org/project/pybose/), which was done by sniffing the official app's
traffic. They are re-implemented in Kotlin in [`core/`](core/src/main/kotlin/com/joexblair/bosevolume/core).

**1. Discovery.** Speakers advertise `_bose-passport._tcp` over mDNS. The TXT record `GUID` is
the device id.

**2. Account token.** The speaker only obeys requests that carry a Bose *control token* (a JWT)
issued to an account that owns it. Getting one takes two steps:

| Step | Request |
|---|---|
| Sign-in | Azure AD B2C OAuth2 code + PKCE at `myboseid.bose.com/boseprodb2c.onmicrosoft.com`, policy `B2C_1A_MBI_SUSI`, the Bose Music app's client id `e284648d-…` and redirect `bosemusic://auth/callback` |
| Exchange | `POST https://id.api.bose.io/id-jwt-core/idps/aad/B2C_1A_MBI_SUSI/token` with `{"grant_type":"id_token","id_token":…}` and header `X-ApiKey` |

The app shows Bose's real sign-in page in a WebView and catches the `bosemusic://` redirect, so
your password never passes through this app's code. It stores the B2C refresh token, and when
the control token expires it gets a new one without asking you.

Renewing the token takes two round-trips to Bose's servers. If that happened on a tap, the first
tap after a quiet spell would be slow. To avoid that, a **token heartbeat** (WorkManager, every
~15 minutes, only while signed in and online) renews the token whenever it has less than 25
minutes left, so taps go straight to the speaker. Android may delay the heartbeat while the phone
is in deep sleep (Doze), so the very first tap after a long idle can still need a renewal.

**3. Local control.** `wss://<speaker-ip>:8082/?product=…` with WebSocket sub-protocol `eco2`
(the speaker uses a self-signed certificate). Messages look like this:

```json
{"header": {"device": "<GUID>", "method": "PUT", "msgtype": "REQUEST", "reqID": 2,
            "resource": "/audio/volume", "status": 200, "token": "<control token>", "version": 1},
 "body": {"value": 35}}
```

Sound settings: `GET /audio/center|bass|treble` returns `{"value", "properties": {"min",
"max", "step"}}`, and `POST` with `{"value": n}` sets it. `/audio/mode` holds Dialogue Mode; its
`properties.supportedValues` lists the mode names, and the app picks the one containing "DIALOG".

`GET /audio/volume` returns `{"value", "min", "max", "muted", "properties": {"maxLimit", …}}`.
`PUT` with `{"value": n}` or `{"muted": true}` changes it. The response comes back with the same
`reqID` and `msgtype: "RESPONSE"`.

## Project layout

* `core/`: plain Kotlin/JVM library for auth, the speaker client and the volume controller. It
  has tests against a fake TLS WebSocket speaker and a fake Bose login server
  (`./gradlew -p core test`). It needs no Android SDK.
* `app/`: Android app with the setup screen, sign-in WebView, mDNS discovery and the
  `AppWidgetProvider`.

## Caveats

* This is an unofficial protocol and Bose may change it. It needs an internet connection only
  for signing in and refreshing the token; volume commands themselves stay on the LAN.
* Certificate checks are turned off **only** for the connection to the speaker, because it uses
  a self-signed certificate. Bose cloud calls use normal TLS.
* Tokens are stored in the app's private SharedPreferences.
* Not for SoundTouch-era speakers (they use a different HTTP API on port 8090) or for Bluetooth
  headphones.
