# HyperGet Integration — Android browser extension (experimental)

This isolated MV3 implementation targets Edge for Android with the HyperGet Android app installed. Source baseline d39c4f9d2da35d9458b75355fc55b07a0ec26ca2 (validated 1.0.3 application sources). No release branch, signing, theme, transfer engine, storage or Windows files changed by this feature.

## Behavior
- Popup: select and send recent Edge downloads or scan the active webpage for likely file links. Limits: 100 displayed candidates, 20 selected URLs and 8192-character handoff.
- Optional direct-file chooser: request website access explicitly, then reload the page. Ordinary direct file anchor clicks show a lightweight in-page panel before navigation; select HyperGet or Edge. Disable and reload any incompatible page. Site-defined JavaScript handlers can make a link incompatible.
- Browser-created download event sets a badge only; never cancel an existing native download. Review before sending again to avoid duplicates.
- Android: package-scoped intent URI targets the existing AddDownloadActivity using the hyperget://capture scheme. HTTP(S) links are validated, deduplicated and sent to the existing single/multi confirmation UI. No automatic download start.
- No cookie/password/header transfer, browsing history storage, polling, Accessibility, overlay permission, background Android capture service or external server. Signed query URLs remain sensitive; no logging.
- No DRM circumvention. Blob, POST, JavaScript-generated and session-bound downloads are not supported by this direct handoff. The native engine retains existing integrity and URL replacement behavior; refreshing from Edge is not yet wired.
- The direct chooser is an in-page capture UI, not a native floating progress window. Existing app progress UI is unchanged.

## Testing and release gates
1. Run node --test capture.test.cjs and Android app unit checks. Isolated source-identical Node and Kotlin/JVM smoke checks passed locally (9 JS cases, 19 Kotlin cases including handoff round-trip); the checked-in JUnit suite and full Gradle build remain unrun.
2. Install the experimental extension on an Edge Android version supporting custom extensions (store publication or supported developer installation). Do not assume desktop extension APIs or intent navigation work in every Edge version. Install the APK from this branch with matching package and owner signing certificate; no production APK is supplied by this branch yet.
3. Test user-gesture intent handoff, missing-app fallback, ordinary link navigation, direct downloads, redirects, recent-download badge, batch, expired URL replacement, site compatibility, Arabic/English UI, physical tablet and phone layouts.
4. Verify that Edge starts no transfer on successfully intercepted plain links; ensure no silent cancellation, duplicate download or data loss on all fallback paths.
5. Implement optional native progress overlay/minimize/reopen using existing progress UI and no idle service; measure physical Android 13 idle RAM, CPU and battery, active transfer frame pacing, and permissions.
6. Rebase/merge only after verifying the final 1.0.3 release and approval; use a monotonic version code and same owner signing certificate. Run existing UI, pause/resume, restart, range integrity and theme regressions. Do not build on every small change.

## Status
Source-only experimental batch. Browser API availability, device handoff, native progress overlay, refresh from external browser, real download regression and signing remain release blockers.
