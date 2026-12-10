# Voice Line

A native Android client for a self-hosted Hermes Agent. Type like a regular chat, or tap **Start voice** once to alternate between listening and spoken replies. No desktop app, account registration, relay, analytics, or browser required.

## Install and connect

1. Download `voice-line.apk` from this repository’s [Releases](../../releases) on an Android 12+ phone and sideload it. Verify the accompanying SHA-256 checksum before installing.
2. On your Hermes server, enable the **API Server** platform (`hermes gateway setup`), configure a strong `API_SERVER_KEY`, and restart your gateway. Keep the API on a trusted network behind HTTPS (for example, a private VPN with a valid HTTPS endpoint). Do not expose the raw API listener publicly. See the [Hermes API Server docs](https://hermes-agent.nousresearch.com/docs/user-guide/features/api-server).
3. In the app enter the HTTPS **API Server** URL and paste the API server key into **Password**. This is **not** the Dashboard login password unless you explicitly configured the API key to match it; use a dedicated API key. `Connect` saves the URL and arms the composer; the first message checks credentials. No URL or password is bundled.
4. Allow microphone access for voice, and notification permission (Android 13+) for background replies. If Android reports missing speech assets, install the appropriate on-device speech recognition language and an offline Android TTS voice. Text chat works without either.

## Behavior and privacy

- Voice is foreground and turn-based: the microphone stops while Hermes responds and while Android speaks, then automatically resumes. It stops if the app loses focus. No barge-in or background microphone.
- No network speech fallback: the app requests Android’s on-device recognizer and selects a non-network Android TTS voice. Voice availability depends on the Android device, its installed speech services, and the language. The app only sends **text** to the URL you supply. Hermes and the model/tools configured on that server have their own data paths.
- If you leave the app after sending a turn, a foreground Android service keeps the request going and shows a content-free reply notification when it completes. This is **not remote push**: it cannot notify for unsolicited gateway activity, or after Android force-stops the app or kills the process. No Firebase or relay.
- The password and visible conversation are held in process memory only. The URL survives restarts; credentials and local chat history do not. Hermes can retain the conversation on the server. **New chat** starts a new API conversation; it does not delete server records. This client does not attach to existing Desktop or Webapp threads.
- The client speaks only in voice mode. Outside a voice call, replies appear as text. No audio leaves the app’s own network client.

## Build

Use JDK 17, Gradle 8.9, and the Android 35 SDK. From the project root:

```sh
gradle testDebugUnitTest lintDebug assembleDebug
```

Publish a GitHub Release to build and attach a signed APK and checksum. The workflow reads a base64-encoded PKCS#12 file from `APK_KEYSTORE_B64` and its password from `APK_KEYSTORE_PASSWORD`. The keystore must contain the alias `voice-line` with the same password. Those are **APK signing secrets**, not Hermes credentials. Keep a secure backup of the signing key to support upgrades; never commit the keystore. The APK is for sideloading and is not submitted to any store.
