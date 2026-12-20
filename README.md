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

## Files

- `Sources/ClaudeSTT/`: the app, plain Swift and AppKit, no dependencies
- `Resources/`: `Info.plist` and the icon; `make icon` rebuilds `AppIcon.icns` from the SVGs with headless Chrome
