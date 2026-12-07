# HyperGet Android 1.0.2 — release baseline and acceptance ledger

## Immutable delivered baseline
- 1.0.1 production source: 2a7a13753fa9cc9ada1d26c530f685968a3023cc.
- Build: https://github.com/amroalhamedi2022-hue/personal-download-manager/actions/runs/47639757714
- Package: app.personaldownloadmanager; versionCode 524289.
- Delivered signed APK SHA-256: c6d26a0eaee8fdf4d14ab5b97fb60086d62fea88e05868f3339758ebcecfb840.
- Permanent production certificate SHA-256: c0aa11b1745aae5a2667dbf660f894a5c55ec15d584696c1a0a481b71d4338a2. APKSigner v2/v3 passed. Public fingerprint only; private key and passwords must never enter this repository.
- Internal Android 13 download and hash evidence: run 47637499015 (source 0ed00975fe3f13557898f3c6f5581bf8e8a2d41f, same app sources). Signed release installation on physical device is not yet verified.
- Update branch retains package and uses versionCode 524290 / 1.0.2; never use a replacement signing key.

## Owner-approved 1.0.2 release candidate
- Owner approved the actual screenshots from source `f5ed03dcc118b7974cbfbf24d0844b29d3f8a6cc` and validation run `47700148657`.
- [Release build 47702572331](https://github.com/amroalhamedi2022-hue/personal-download-manager/actions/runs/47702572331) checked out that exact source and prepared an encrypted signing input. The owner production key signed the release outside CI.
- Package `app.personaldownloadmanager` versionName `1.0.2`, versionCode `524290`. APK Signer verified v2/v3, one signer, and the same certificate as the delivered 1.0.1. ZIP alignment verified at 16 KiB. The release is nondebuggable.
- Signed APK SHA-256 `4d3a464077c689e29d97090b1c3bb6333c46b4818168821e36e9951d2ac82a1a`.
- Android 13 installed the signed 1.0.1 baseline and accepted the signed 1.0.2 APK in place through its package manager. The package reported versionCode 524290 and retained its app ID and original install time. The software emulator subsequently displayed a system-process ANR, so the download-history fixture and post-update UI inspection were incomplete. Physical-device verification remains open.

## Implementation and validation scope
- Real drawer width cap based on available dp, modal layering, explicit close control; keep RTL and existing menu actions.
- Single download dialog: real percentage and status, thicker liquid track, accessibility progress, bounded segment fractions/weights, visible segment separation, save tab selection, production filter of active versus all connections, localized Arabic/English, non-overlapping filter and rows.
- E2E: deterministic real HTTP transfer, pause, resume, nonzero range request after resume, final SHA-256; screenshots for paused/resumed state.
- Existing first-run, browser, notification identity, adaptive icon, dark/light palettes, home/landscape/phone checks retained.

## Android validation evidence

| Source | Reproducible result | Scope |
| --- | --- | --- |
| `ce976ec` / [run 47661886181](https://github.com/amroalhamedi2022-hue/personal-download-manager/actions/runs/47661886181) | Build and Android unit checks passed. Emulator failed before launch because `libpulse.so.0` was missing. | No app screenshots or device transfer result from this run. |
| `8eb0ab3` / [run 47662721593](https://github.com/amroalhamedi2022-hue/personal-download-manager/actions/runs/47662721593) | Added the missing runner dependency. Real Android 13 layout, transfer and browser checks passed. | Previous UI baseline. This run is separate from validation of the redesigned UI and from owner approval. |
| `7c41e5e` / [run 47665021561](https://github.com/amroalhamedi2022-hue/personal-download-manager/actions/runs/47665021561) | Android build and 34 unit tests passed. Actual Home, open drawer, Midnight, and Frost screenshots were captured. | The drawer rejected the close drag. This run stopped the transfer phase before it could capture the active and paused redesign. |
| `7bf3227` / [run 47666480148](https://github.com/amroalhamedi2022-hue/personal-download-manager/actions/runs/47666480148) | Captured the corrected Home and theme UI, including applied Frost. The Android fixture logged eight HTTP ranges and the app showed completion. | The close-drag check still failed. The UI driver timed out waiting for Pause during the active transfer, so active and paused captures and this run's file hash remain open. |
| `c48535c` / [run 47668161555](https://github.com/amroalhamedi2022-hue/personal-download-manager/actions/runs/47668161555) | 34 Android unit tests passed. Android 13 captured all four reference scenes, Frost, portrait and landscape tablet, phone, and both drawer drag directions. The 10 MiB fixture resumed from nonzero ranges after a pause and app force-stop. The persisted file matched SHA-256 `ec58b515e24af80c00943e73b9af7794ef39f823538317edb11998a50e9b29a4`. | The paused captures are pixel-identical. The 3:4 overlays showed differences in dialog placement, theme row heights, and lighting. The successful download used the default eight connections. |
| `a10c9bf` / [run 47694158668](https://github.com/amroalhamedi2022-hue/personal-download-manager/actions/runs/47694158668) | 34 Android unit tests, layout, and browser smoke passed. Android download settings configured 1, 4, and 16 connections. The loopback server observed those exact concurrency peaks and all three published files matched SHA-256 `fa1a9fdcc34db0bf95b804c4044c5a2e1c9a71771f3c4747e3eb7ab0de882059`. | Captured the resized active dialog. The transfer driver timed out reading the active UI hierarchy with a visible Pause button, so this run's paused and restart checks are incomplete. |
| `c890f1a` / [run 47695514483](https://github.com/amroalhamedi2022-hue/personal-download-manager/actions/runs/47695514483) | All four reference scenes were captured again. Android layout, 34 unit tests, 1/4/16 native transfers, pause, resume, and force-stop recovery passed. The 10 MiB fixture matched SHA-256 `ec58b515e24af80c00943e73b9af7794ef39f823538317edb11998a50e9b29a4`. | BrowserActivity relaunched while the emulator viewport changed and failed to request the external URL. Its in-memory component was lost on recreation. |
| `92b60e5` / [run 47697315883](https://github.com/amroalhamedi2022-hue/personal-download-manager/actions/runs/47697315883) | All device phases reported success. The external browser URL returned HTTP 200, and the tab title survived the tablet-to-phone resize. | The device screenshot showed a blank WebView below the retained title. Browser acceptance now requires a distinct heading inside the page after recreation. |
| `8e1b8b1` / [run 47697832280](https://github.com/amroalhamedi2022-hue/personal-download-manager/actions/runs/47697832280) | Captured all four updated reference scenes. The paused app viewport was pixel-identical across captures two seconds apart. Native 1/4/16 transfers, manual resume and force-stop recovery passed with matching hashes. | The first hardware-emulated drawer open drag did not settle open. The separate transfer run still captured the real opened drawer with a paused partial. |
| `18e6293` / [run 47698889601](https://github.com/amroalhamedi2022-hue/personal-download-manager/actions/runs/47698889601) | Android build, unit checks and HTTP recovery passed. The browser screenshot and its accessibility tree both show the heading inside the restored WebView after resize. | The theme interaction targeted the label instead of the clickable row on first run. The harness stopped before onboarding finished and skipped the native transfers on this revision. |
| `f5ed03d` / [run 47700148657](https://github.com/amroalhamedi2022-hue/personal-download-manager/actions/runs/47700148657) | Android 13 with Lavapipe passed all four device phases and 34 Android unit checks. Opened and closed the drawer by drag, applied Frost, and captured portrait tablet, landscape tablet, phone and all four reference scenes. Compared byte-identical paused frames two seconds apart. Verified real 1/4/16 concurrent transfers with matching hashes, nonzero resume after pause and force-stop, and a restored browser document after resize. | [Device evidence](https://github.com/amroalhamedi2022-hue/personal-download-manager/actions/runs/47700148657/artifacts/16008803951). The review overlays show remaining differences in the strength of highlights, connection-row treatment, and the dialog backdrop. The physical 120 Hz check, production update test and owner visual approval remain open. |

The shared core also passed 60 targeted JVM regressions. A loopback transport check with the production dispatcher configuration observed 1, 4 and 16 overlapping HTTP range bodies and matching SHA-256 in each case. Physical-device validation and owner review are open.

- A production-path loopback regression starts from a persisted single-connection partial. A matching replacement URL resumes at the saved offset and publishes identical bytes. A missing ETag, changed total length, changed ETag on the data response, and lost range support all preserve the staged bytes and withhold publication. The full 296-test shared core suite passed locally with these cases. Android link editing and browser credential transfer still need device coverage.

- The visual harness captures the 3:4 reference framing separately from the 5:8 target tablet layout. Use the original images for overlays. Compare the in-app regions independently of system bars, browser page content, transfer timestamps and measured speeds.
- Owner approval of the four in-app views and validation of the approved commit passed. Physical-device performance work remains open.

## Mandatory remaining acceptance (do not mark done without evidence)
1. Compare real screenshots with approved UI, portrait tablet first (Xiaomi Pad 5, 120 Hz), phone and landscape adaptive; scroll and sidebar gestures, typography, focus, RTL, reduced motion, contrast; preserve usable fallback for older devices.
2. Single-download floating window: close/minimize/reopen, speed/ETA/size, completion options, segment states and accessible controls. Compare with the approved active and paused Android references. Test actual frame pacing on physical tablet.
3. Download engine: deterministic pause/resume across process death and restart; single/multi-connection Range tests (1/4/16), hash equality, rate limits, retries, cancellation, low storage, network interruption, queues, duplicates, integrity, error messages. Preserve existing Windows identity and partial-data policy.
4. Expiring URL update: verify exact resource identity (strong ETag, size, response range); prevent retaining partial bytes for mismatched or missing validators; prove with positive and negative cases, including browser credential flow. Do not leak authorization/cookie data or silently overwrite partials.
5. Browser capture, share/clipboard/batch, link extraction and file types, notifications incl. actions, storage/access permissions, background behavior, persistence and recovery on Android. Privacy and offline functionality where applicable.
6. Release: source and tests exact SHA; assemble release only after acceptance; sign with the above fingerprint; verify APK v2/v3, package/version, nondebuggable, hash; install 1.0.1 -> 1.0.2 without clearing data and verify preserved queue/history/settings. Physical tablet test required before calling it final.
7. Windows track remains separate: preserve original verified progress design and prior safety/performance PRs; verify installer/restart/GUI and browser integration independently. Do not merge unverified experimental branches. System tray is not an Android requirement and not a priority.
8. Provide real screenshots and signed direct-download APK only; no debug delivery. Do not spend builds on every minor edit. Report failures and unverified gates explicitly.

This ledger is not an assertion that all requested functionality has been completed.

## Browser file capture and batch links follow-up

Development branch: `feature/hyperget-android-link-grabber`.

- [x] Android browser preview captures direct media, archive links, and observed HLS playlists. Android 13 verified all three in the real app and excluded the individual stream segment.
- [x] Android bulk-link intake accepts lists of up to 250 distinct URLs and uses the existing Android file selection and queue controls. Parser checks cover order, duplicates, signed queries, and input limits.
- [x] HTTP redirect regression verifies that browser credentials and referrer are omitted after a cross-origin redirect. The same-origin cookie case also passes.
- [x] [Android 13 run 47784204962](https://github.com/amroalhamedi2022-hue/personal-download-manager/actions/runs/47784204962) at `934b44369d7e363f620810348e13e4981110b756` passed all five device phases and 41 Android unit tests. The browser downloaded a real MP4 clip and an unencrypted HLS media playlist with a TS segment. The bulk dialog read four URLs from the system clipboard, deduplicated them to three, and downloaded all three archive fixtures from one selection. All five published files matched their expected SHA-256 hashes.
- [ ] Verify the new UI and supported site behavior on a physical tablet. The browser screenshot shows a transient archive metadata error. The final batch screenshot was captured before the last card refreshed, after the device file hash had matched. [Screenshots and hashes](https://github.com/amroalhamedi2022-hue/personal-download-manager/actions/runs/47784204962/artifacts/16045001053).

## New themes and HTTP partial recovery

Development branch: `feature/hyperget-android-themes-and-recovery`.

- [x] Burgundy, Sand, Sage, Slate Blue and Lilac Mist integrate with the shared theme manager, glass, progress highlights and live previews. Existing theme IDs remain valid. Source checks cover 4.5:1 contrast for principal text and control color pairs.
- [x] Android uses a staged HTTP file by default. The saved download retains its staging mode across restarts and setting changes. Checkpoints advance after the working file is flushed, and missing staging cannot inherit an unrelated final file of the same size. A replacement URL that cannot be validated leaves the saved data intact.
- [x] [Run 47875306435](https://github.com/amroalhamedi2022-hue/personal-download-manager/actions/runs/47875306435) at `d39c4f9d2da35d9458b75355fc55b07a0ec26ca2` passed 41 Android unit tests and ten loopback HTTP recovery cases. All six Android 13 device phases passed. The emulator saw `10MB.zip.dl-0.abdm.part`, then resumed from nonzero offsets after an app process stop. After the staged file moved to the final filename, the published SHA-256 matched. The same run applied all five themes, confirmed the selected theme after restart and captured [real screenshots](https://github.com/amroalhamedi2022-hue/personal-download-manager/actions/runs/47875306435/artifacts/16087005688).
- [ ] Physical Xiaomi Pad 5 review and production update validation.
