# HyperGet Integration — Android browser extension (experimental)

Isolated feature branch from validated 1.0.3 app source d39c4f9d2da35d9458b75355fc55b07a0ec26ca2. No production release, signing, Windows, transfer engine or storage changes.

## Behavior
- Popup: select recent Edge downloads or scan the active page for likely file links. Limits: 100 visible candidates, 20 selected URLs, 8192-character handoff.
- Opt-in direct-file chooser: request site access, reload the website, and select HyperGet or Edge for an ordinary direct file link. No automatic cancellation of existing browser downloads. Script-driven links may be incompatible; disable/reload for fallback.
- Android: package-scoped intent URI to hyperget://capture or hyperget://refresh. HTTP(S) only, bounded input, no automatic download start. App onboarding must be completed first.
- Refresh: select one new URL and choose an inactive HTTP partial in the app. Existing edit component imports the new credentials into its form, where retained-link validation and explicit save remain mandatory. No automatic edit, resume, reset, or partial deletion. Cookies and headers are not captured; authenticated downloads remain unsupported.
- Floating progress: native system Picture-in-Picture on supported devices. Open from the external single-download dialog or the active download notification. Reuses the existing monitor, theme colors, pause/resume receivers and download details. No SYSTEM_ALERT_WINDOW, Accessibility or separate background service. PiP is system-sized and positioned, not an arbitrary overlay; closing the window does not cancel the transfer.
- No network scanning, polling, native capture service or browsing history storage. URLs remain sensitive; no new logging. DRM, blob, POST, script-generated and session-bound downloads are not supported by direct handoff.

## Verified isolated checks
- 10/10 Node tests on exact Git blobs capture.js 935f33b2fe5d3a387dd3b0f351468ec5c05afd00 and capture.test.cjs 40561d7261f906af21085d13ae0f71c3a9ff3515.
- 24/24 Kotlin/JVM parser smoke cases on exact Git blob 5d1e42746aae506400ba1886658baa912dfa75e0, including real JS-to-parser capture and refresh round trips. This is not the full Android JUnit suite.
- Full Gradle, Android emulator and physical Edge/PiP acceptance not yet verified.

## Acceptance and release gates
1. Run the Android validation workflow on this branch and the Node test suite.
2. Install a genuinely packed CRX3 via a supported Edge developer build (Beta/Canary may be required), or publish via the official Edge store after approval. Verify Android supports the APIs and intent handoff; a ZIP is not an installed extension.
3. Verify direct file transfer, normal navigation, duplicates and fallback, batch, missing app, fresh link selection, safe versus unsafe partial identity, hash parity, and real pause/resume/restart.
4. Verify PiP on Android 13/Xiaomi Pad 5, including denied PiP, close/minimize/expand, pause/resume, RTL, all themes, completion and background lifetime; compare actual screenshots. Measure battery and RAM, not estimates.
5. Reconcile final 1.0.3 production branch and use a higher version code with the same owner signing certificate. Do not deliver debug or merge before owner review.

## Known open work
Actual Edge Android API behavior, CRX installation, authenticated downloads, full duplicate prevention, UI visual parity, Android/physical-device regression and signed delivery. No production APK or store publication from this branch yet.
