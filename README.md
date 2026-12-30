# claude-stt

Speech to text anywhere on macOS, the way Claude Code's voice dictation works in VS Code: hold a shortcut, talk, watch the words stream in beside a little bubble, let go and the text is pasted where you were typing. It does nothing else.

Transcription comes from [claude-proxy](https://github.com/aeroxy/claude-proxy)'s voice socket, so the proxy has to be running with a `[claude_oauth]` table.

## Build and run

```sh
make install
```

Needs the Xcode command line tools, nothing else. It builds `build/claude-stt.app`, replaces `/Applications/claude-stt.app` with it and launches it; run it again after pulling changes. `make run` launches the build without installing. It asks for as little as it can:

- **Microphone**, to hear you.
- **Input Monitoring**, to notice your shortcut in any app. It only watches: it can't block, change or type anything.
- **Auto-paste** is optional: choose **Turn On Auto-Paste…** in the menu to let it press ⌘V for you. That's the wide permission (on macOS 27.3, System & App Protection Override), so limit it to the apps you dictate into if macOS offers to. Without it the text goes to your clipboard and you press ⌘V.

Each build is signed with a requirement that names only the bundle ID, so the grants survive rebuilds.

## Use

| | |
| --- | --- |
| Hold **Mouse Button 4** | Dictate while held; release to paste (or copy) |
| Double-tap **⌥** | Hands-free: dictate until you tap ⌥ again or click the bubble |
| **Esc** | Cancel, nothing is pasted |
| Click the bubble | Start or finish hands-free |
| Drag the bubble | Move it; it stays there |
| Right-click the bubble | The same menu as the menu bar icon |

Since it only watches, a shortcut still does its usual job too: Mouse Button 4 also goes Back, and Esc also reaches the app you're in. Pick a button with no job of its own.

To change a shortcut, choose **Hold to Talk…** or **Hands-free…** in the menu, then press the key or mouse button you want. It can be any key, modifier or mouse button except the left and right buttons, and both can be the same key: hold it to talk, double-tap it for hands-free. **Show Bubble** hides the bubble; it then appears only while you dictate.

**Microphone** picks the input. **System Default** follows macOS, which switches to Bluetooth headphones when they connect; pick the built-in mic instead to keep using it, which also leaves the headphones' playback in full quality. If the chosen mic isn't connected, the system default is used until it's back.

## Where claude-proxy runs

By default claude-stt connects to `ws://127.0.0.1:7777`. To use another port or another machine, choose **claude-proxy…** in the menu and enter its address:

- `ws://127.0.0.1:7778` for another port on this Mac
- `ws://192.168.1.20:7777` for a machine on your network; macOS asks once to allow local network access
- `wss://stt.example.com` behind a reverse proxy with TLS; a path prefix such as `wss://example.com/claude-proxy` works too

`http://` and `https://` are read as `ws://` and `wss://`. Plain `ws://` is unencrypted, so use `wss://` for anything beyond your own machine or network. claude-proxy answers with your Claude login, so keep it reachable only by you, for example over a VPN. The reverse proxy has to pass WebSocket upgrades through to claude-proxy's `/claude_code/speech_to_text/voice_stream`.

## Dictate from your phone

The Android app in `android/` is a second microphone. Set to **Transcribe**, tap its button, talk to the phone, tap again, and the text goes where you're typing on the Mac, as if you had clicked the bubble. Audio goes straight from the phone to the Mac over your network, with no server between them.

1. Install the APK from the latest **Build APK** run under this repository's Actions tab. GitHub builds it whenever `android/` changes.
2. On the Mac, choose **Phone…** in the menu and turn it on. It shows a QR code.
3. In the app, tap **Scan QR code**. It remembers the Mac and connects whenever it's open.

- Turn on auto-paste, or you'll have to press ⌘V on the Mac each time.
- The app has to stay on screen while you talk, in either mode. If it closes or the connection drops while you dictate, the Mac finishes with what it has heard.
- The Mac listens on TCP port 7780 only while **Phone…** is on. Everything is encrypted with a key made from the code inside the QR code, and without it nothing gets in. Whoever has the code can type on your Mac; turning **Phone…** off and on again replaces it.
- The app doesn't look for the Mac, so scan again if the Mac's address changes.
- Office and guest Wi-Fi often keep devices from reaching each other. Use the phone's hotspot instead, or a USB cable: run `adb reverse tcp:7780 tcp:7780` and type `127.0.0.1` as the address in the app, with the code from below the QR code.

The workflow signs the APK with a key from two repository secrets, so a new one installs over the last: `SIGNING_KEYSTORE_BASE64` (a PKCS12 keystore whose key has the alias `claudestt`) and `SIGNING_KEYSTORE_PASSWORD`.

### As a microphone for other apps

Switch the app to **Microphone** and tap the button: the Mac plays what the phone hears into [BlackHole](https://github.com/ExistentialAudio/BlackHole), a free virtual audio device, and makes that the Mac's default input until you tap again. Apps that use the default hear the phone right away; in an app with its own microphone setting, pick **BlackHole 2ch** there. Chrome has one too, at `chrome://settings/content/microphone`, and hears nothing from BlackHole while the phone is off, unless **Mix in** is sending it a mic. Nothing is transcribed. Install BlackHole once with `brew install --cask blackhole-2ch`, then restart the Mac.

**Mix in**, in the menu bar, sends one of the Mac's mics into BlackHole too, with or without the phone (macOS 14.2 or later). It's for apps that keep their own choice of microphone: set one to **BlackHole 2ch** once, then pick the mic here, or **System Default** to follow the Mac's. The mic is opened only while an app is recording from BlackHole (one that plays into BlackHole while recording another mic counts too), and a Bluetooth one drops its speaker to call quality meanwhile. With the phone off, where claude-stt's own dictation would record BlackHole, it records that mic directly. **System Default** needs the Mac's default input on a real mic: it sends nothing while the default is BlackHole. With the phone on too, you're heard through both, which sounds doubled if both can hear you (under **System Default**, only through the phone, as long as it stays the default).

## Dictate into the phone itself

From Android 13 on, the app can also put the bot over your other apps. It shows up while you're in a text box: tap it and talk, and your words appear where the cursor is while you speak. Tap it again when you're done, and the last corrections are made. The bubble doesn't go through the Mac app: it talks to [claude-proxy](https://github.com/aeroxy/claude-proxy)'s voice socket directly, wherever the phone can reach that.

In the app, choose **Set up the bubble** on the screen for connecting to the Mac. It wants:

- **The address** of the voice socket, all of it. claude-proxy's own path is `/claude_code/speech_to_text/voice_stream`, but a gateway can put it anywhere.
- **A key**, if something there asks for one. It's sent as `Authorization: Bearer <key>`.
- The microphone, and to be turned on in Android's accessibility settings. Android calls that a restricted setting for an app that isn't from a store: open **App info**, tap ⋮, then **Allow restricted settings**.

claude-proxy only listens on its own machine and lets in anyone who gets there, so what the phone reaches is usually something in front of it:

- **On the internet**, a gateway with HTTPS that asks for a key, passes WebSockets through and opens nothing but the voice socket: `https://stt.example.com/voice`, say.
- **Over USB**, claude-proxy by itself. Run `adb reverse tcp:7777 tcp:7777` on its machine and use `http://127.0.0.1:7777/claude_code/speech_to_text/voice_stream`, without a key. Every app on the phone can use all of claude-proxy meanwhile, until `adb reverse --remove tcp:7777`.
- **On a network you trust**, plain `http://` works too. Others there can hear what you say and read the key.

Good to know:

- It needs the accessibility permission because nothing less may float over other apps, type into them and use the microphone meanwhile. Android's warning is the same for every app with that permission. This one only hears when a text box becomes active, in which app and of what kind. It can't see the screen, and in the text box it only checks that the words it wrote are still before the cursor, so that it never corrects anything else.
- Drag the bot to move it. Hold it to throw a dictation away.
- It stays away from passwords.
- If you move the cursor, send the message or go to another text box while you talk, it stops writing there. The words go on beside the bot, and the whole text to the clipboard. In a browser's address bar and the like, the text comes in one piece at the end.
- Some phones stop apps in the background, and the bot with them. Allow autostart for claude-stt and take it off battery saving.

## Files

- `Sources/ClaudeSTT/`: the app, plain Swift and AppKit, no dependencies
- `android/`: the Android app, Kotlin with Compose and Material 3; `PhoneServer` in `Phone.swift` describes how it talks to the Mac
- `Resources/`: `Info.plist` and the icon; `make icon` rebuilds `AppIcon.icns` from the SVGs with headless Chrome
