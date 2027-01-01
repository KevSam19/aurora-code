# Aurora Code

Aurora Code is a beautifully customised, privacy-hardened fork of the opencode Android agent: the real opencode AI agent running on your phone, free and open source.

## Highlights

- **Every model opencode supports**, including the free ones.
- **Control my device** kept intact: let the AI see the screen, take screenshots, tap, swipe, type, open apps and inspect the phone through Android accessibility.
- **Personalise everything**: light / dark / system theme, Material You or a large palette of seed colours, 8 Material styles, pure black OLED mode, aurora animated background, chat wallpapers with blur and brightness, gradient message bubbles, 5 font families and text size from 85% to 130%.
- **Fluid motion**: smooth app entrance reveal, sliding screen transitions, animated welcome screen with prompt chips, animated message bubbles and a slow drifting aurora backdrop (all can be toggled off).
- **IP changer** with auto-rotate when a free limit is hit.
- **Termux, root, ADB (Shizuku) and device control.**
- **Voice typing, Material You, chat folders, skills and MCP.**

## Security improvements

- API keys (Gemini, Groq, external server password) are encrypted at rest with Android Keystore AES-GCM and migrate transparently from old plaintext preferences.
- Local MCP server authenticates before reading a request body, caps body size and uses constant-time token comparison.
- Cleartext HTTP is disabled except for loopback (localhost / 127.0.0.1 / ::1); external opencode servers require HTTPS.
- FileProvider paths restricted to the app's private files and cache.
- Safer external URL validation, ADB pairing package allowlist, tar extraction and import size limits, atomic preference writes.
- No unprompted all-files permission request on startup.

## Build

```
./build.sh
```

Needs JDK 17, Android SDK 36 and Python 3. The APK lands in `out/Aurora-Code-<version>.apk`. Add your release keystore or let the script create a local one.

## Credits

Fork of [MargyCode](https://git.narez.xyz/narezany/MargyCode) and based on [AndroidCode](https://github.com/androidcode-app/androidcode), with ideas from [OpenCode Infinite](https://gitlab.com/jekooo/opencode-infinite). Runs [opencode](https://opencode.ai).

MIT licence. Original AndroidCode made by Ahmed :3 · [TikTok](https://www.tiktok.com/@a.0.ae).
