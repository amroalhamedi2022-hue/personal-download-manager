# HyperGet Android owner-request audit — 2026-12-10

This is an evidence register, not a completion claim. Original master plan F00–F12,
original P/N/T acceptance registers, and issue #70 C01–C23 remain authoritative.
Do not close a requirement because a UI, enum, or test file exists. This branch
is derived from 82049af; the preceding 1.0.6 release remains independently tracked.

## Exact evidence before this polish batch
- df90347 core 48413992729 and Android compile 48413992720: PASS.
- 3bd5323 release candidate 48414953022: core, Android units, internal APK,
  Android 13 FTP 5/5, Continuity 2/2, layout, HTTP pause/resume/hash, 1/4/16 HTTP
  concurrency, MP4/HLS capture, bulk files, and Edge external refresh: PASS.
  Themes navigation failed to locate Settings; release preparation was skipped.
- 82049af: Settings restored ahead of Continuity/Assembly shortcuts; full
  validation 48492712207; inspect latest result, do not assume success.

## Owner request matrix — current Android scope
| Requirement group | Evidence / current state | Remaining acceptance |
| --- | --- | --- |
| HTTP/HTTPS normal downloads, arbitrary extension, pause/resume, staged bytes, retries, integrity | Android real HTTP and SHA/range matrix passed | Physical hardware interruption, low disk, long files, proxy, speed & battery matrix |
| Update URL, signed/IP-bound URLs, browser credentials | Existing strong ETag/resource guard, Android external refresh and range integrity passed; new FTP and HTTP edit guards coded | New mixed-case and credential tests; physical FTP source change; incompatible resources intentionally refused |
| FTP/custom ports/authentication/LAN | 5 runtime tests passed, encrypted origin-bound credentials, SIZE/MDTM & resume sidecar | FTP edit and physical LAN; FTPS/SFTP not implemented as accepted features |
| Browser, Edge, capture, PiP/floating | Edge helper + external capture/refresh/PiP regression passed | Real user Chrome/Edge/site compatibility; cannot promise intercept every site |
| HLS/video, multi-link/batch packages | MP4/HLS fixture and three distinct archive parts passed | Full JDownloader package lifecycle, DASH, protected media and mirror acceptance open |
| Category/default paths | Android default Download/HyperGet and legacy path normalization coded | Migration of every old category + actual user data fixture |
| Queue, scheduler, duplicate policies, limits, host settings | Existing shared engine and settings; runtime matrix for HTTP connection count | Full command-by-command acceptance, rate-limit/queue scheduling/restore stress |
| Themes, drawer gestures, slow Liquid Progress, pause style, portrait | Prior source/screenshots/runtime layout & drag; 1.0.6 theme test failed | All five new theme application + restart, physical 120Hz, user visual review |
| Continuity .hget/.hgparts, handoff, assembly, LAN, integrity | 42→58 test on two logical stores in Android, SHA/readback, protected passport/share target passed | Actual two devices, background workers, real network handoff, shared scheduler, mesh/multi-network bandwidth, performance |
| Notification actions, audio pack | Prior unique IDs and progress action implementation; new six original tones, mute, five per-event settings, preview and event dispatch coded | Audio hardware audibility, DND, volume, queue/end-event semantics, no duplicate alerts, persistence on real devices |
| App icon | New dark adaptive/vector launcher and About branding coded | Launcher mask, monochrome, tablet appearance, actual visual approval |
| Help/Feedback/About/account ownership | Project source and issues already pointed at owner's repository; developer GitHub entry and concise app About now coded; original attribution preserved separately | Verify account URLs (only GitHub confirmed; no invented social handles), localized strings, private-repo access, update endpoint |
| Performance/low RAM/idle | Bounded chunk sizes and no new permanent sound service; existing shared animation clock | No real Xiaomi 120 Hz, CPU, battery, memory, APK delta measurement yet |
| Signed upgrade | Existing public permanent signer fingerprint in release ledger; candidate gate checks package/version/nondebug and prepares encrypted signing input | Same original signer, actual signed APK, update install with data preserved, owner acceptance |
| Windows-only tray/Explorer/native messaging | Excluded from current Android delivery by owner's earlier choice; separate Windows ledger | No Windows feature-completion claim |
| Full IDM/JDownloader 82-item and F00–F12 parity | Original master registers remain open, not replaced by this matrix | Per-control audit and acceptance on unified head; historical reference ZIP/screenshots not reverified in this pass |

## Current batch (CODED, not yet accepted)
- FTP syntax is not conflated with retained-data protection. Equivalent scheme
  capitalization/default port/escaped path accepted by identity policy; changed
  host/path/account/destination blocked for started file. Changed credential
  or link must have a fresh successful check before saving. No HTTP↔FTP
  mutation of a retained task, and no automatic destructive restart.
- Existing HTTP retained-link guard also checks changed request credentials.
- Six bounded, original synthesized alert tones, System default, Silent.
  Five settings: general, error, success, start, queue completion; persisted
  via existing datastore and Android schema defaults. No background audio
  loop or bundled external recordings.
- Dark teal/graphite adaptive vector icon; original package ID, data
  directory and signature not changed. About displays actual APK version.
- New owner links use verified project repository and GitHub owner profile.
  Unknown Telegram/social accounts not fabricated.
- Release branch 1.0.6 remains independent. This branch prepares 1.0.7
  (524295) only after the full same-SHA acceptance workflow; debug APK stays
  internal. No signed output in this commit.

## Source registers to retain
- docs/roadmaps/HYPERGET_FUNCTIONALITY_MASTER_PLAN.md
- docs/roadmaps/HYPERGET_IDM_26_SCREENSHOT_FUNCTIONAL_AUDIT_2026-11-03.md
- docs/roadmaps/HYPERGET_ANDROID_ACCEPTANCE.md
- docs/roadmaps/HYPERGET_ANDROID_1_0_2_ACCEPTANCE.md
- docs/roadmaps/HYPERGET_ANDROID_PORTRAIT_BATCH_2026-12-06.md
- GitHub issue #70 (Continuity acceptance C01–C23)

No checkbox has been closed without evidence. Library mirror synchronization
and independent review of every legacy menu/control are still open.

## Added protocol and audio UI refinements
- A valid cross-protocol replacement is explained as a protocol mismatch rather than
  malformed URL; explicit **Open as a new download** retains the original task and
  routes through the normal reviewed add flow. It does not silently convert or merge
  HTTP/FTP partial bytes.
- Optional custom audio file picker uses SAF, validates audio/duration (0.1–10s),
  persists read permission and previews with bounded MediaPlayer playback. User
  confirmation saves the choice. System ringtones and original pack remain available.
- Actual sound quality and custom provider/permission behavior still require
  Android device testing; no claim of perfection based on synthesis alone.
