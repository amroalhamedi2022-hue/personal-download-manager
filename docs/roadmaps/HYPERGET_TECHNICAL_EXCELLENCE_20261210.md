# HyperGet technical excellence — acceptance ledger

Base: 82049af94d55527b94dd3ee07a099b9a39e35441 (1.0.6 release validation). Isolated engineering branch; no production release or signature changes. Check GitHub Actions for actual test status.

| Gate | Acceptance evidence required | Current scope |
|---|---|---|
| HTTP | RFC 9110 strong ETag, If-Range, 206 offsets, 200/416, wrong total, SHA-256 and unchanged partial on failure | Production changes and loopback tests; CI pending |
| Android 14+ | UIDT for explicit eligible user-initiated transfers, one scheduler owner per active job, required RUN_USER_INITIATED_JOBS permission and BIND_JOB_SERVICE, immediate job notification, onStopJob cancellation/checkpoint, re-entry without duplicate writes | Not implemented |
| Android 15+ | Existing service currently declares specialUse, not dataSync; audit legitimate service types; if dataSync is used, implement bounded onTimeout and stop promptly; test on API 35+ and boot restrictions | Not implemented; do not relabel specialUse as a timeout workaround |
| >4 GiB | Full 5 GiB transfer and SHA-256, physical storage capacity, pause, network loss, process death and reboot; verify nonzero ranges and durable metadata | Sparse >4 GiB tail loopback added; not a full transfer |
| Resource usage | Release build, idle 30 min and matched active workload, PSS/RSS, CPU, wake locks, battery energy (where supported), temperature, repeated runs | Raw ADB capture script; physical evidence pending |
| 120 Hz | Xiaomi Pad 5 in 120 Hz mode; release build, FrameTimeline/Perfetto or Macrobenchmark FrameTimingMetric, frame deadline miss rate and p50/p95/p99, portrait scrolling while downloading | Pending; 8.33 ms nominal frame interval, no performance claim |
| History | 1k/10k saved downloads, restart, cold load, filter/search/scroll, ongoing progress, no duplicates; preserve ordering | Indexed in-memory lookup + 10k functional test; persistent startup/UI not validated |
| Speed | Same immutable fixture, server, network, connection count, cache policy, storage, randomized order, at least 5 repetitions, report median + variability, all hashes match | Pending actual competitor installs and measurements |

## Device procedures

- Use a disposable device/emulator for forced timeout, reboot, kill, network loss and storage exhaustion; never clear owner data. Test swipe-away, process kill, explicit force-stop and reboot separately. Force-stop is an explicit OS user stop; no silent restart expectation. Resume when user relaunches.
- API 35 dataSync only: on a test device, use official compatibility flag FGS_INTRODUCE_TIME_LIMITS and device_config data_sync_fgs_timeout_duration to accelerate timeout; record original settings, restore afterwards. This test does not prove timeout behavior for the currently declared specialUse service.
- UIDT: migrate eligible explicit user actions first; queue scheduling, boot and external capture must have separately lawful lifecycle behavior. Avoid simultaneous service/job ownership and preserve Android 13 compatibility. A JobScheduler job can be stopped; durable checkpoints remain necessary.
- Profile with `python3 scripts/technical/collect_android_metrics.py --label idle --seconds 1800 --interval 30 --out evidence/idle`. Repeat for active transfer and scroll. Script does not reset counters or perform UI actions. Use before/after deltas, calibrated power measurements if available, and physical frame traces; no emulator performance comparison.
- For fair speed comparison use 1DM and ADM on same Android device; IDM on Windows with same network/server and clearly mark cross-platform hardware difference; if HyperGet Windows available, run matched Windows comparison too. No extrapolation from isolated host timing.

## Official references

- https://www.rfc-editor.org/rfc/rfc9110.html
- https://developer.android.com/develop/background-work/background-tasks/uidt
- https://developer.android.com/develop/background-work/services/fgs/timeout
- https://developer.android.com/topic/performance/benchmarking/macrobenchmark-metrics

Do not mark a gate PASS until exact source revision, environment, test logs and result are recorded.

## Verified evidence — 2026-12-10

- Full shared-core run 48495699792: 344 tests, 3 failures (timeouts on wrong offset, HTTP 200 on resume, HTTP 416). Root cause: unsafe nonzero range failures were retried by the part worker before terminal error. Fix 24f78d6b746f004d0e540bed699e92b10d8ba301 makes those failures critical. Full shared-core run [48498705936](https://github.com/amroalhamedi2022-hue/personal-download-manager/actions/runs/48498705936) completed successfully. This verifies host core regressions including the sparse 4 GiB offset and 10k memory database checks, not a complete multi-gigabyte device download.
- Revision 5fc09d442c78521cb3c0668b870bd6f5db6c8c5b adds API 35/36 functional CI, one internal debug APK shared across the two emulator jobs, a reboot proof (changed boot ID), background completion, matching SHA-256, and the existing connection-count matrix. [Run 48499304973](https://github.com/amroalhamedi2022-hue/personal-download-manager/actions/runs/48499304973) is pending completion at this checkpoint. It exercises the existing foreground service, not UIDT. No release APK generated by this gate.
- UIDT remains open: the current app uses a shared service and manual/automatic queues. A safe migration must preserve queue limits, establish a single owner for transfer execution, not assume visibility for all entry points, and keep task-manager stops respected. See official UIDT and FGS references above.
- No merge into parallel work until the Android gate is evaluated and the actual target branch is reconciled.

## Scope adjustment — owner decision

Android 15/16 and UIDT deferred. Run 48499304973 compiled the test APK successfully, but both emulator functional jobs failed. The API 35 log shows the target process was absent during layout. No modern Android compatibility claim. Disable automatic modern Android builds; keep the test harness for an explicitly requested future run. Focus on Android 13, the target tablet, core reliability and performance.

Monitor optimization: only active jobs contribute speed samples; monotonic elapsed time normalizes speed; inactive polling reduced from 500 ms to 2 s, without removing lifecycle/queue events; avoid repeated timestamp emissions when idle; use one pending-ID set per refresh. Shared core and monitor CI must pass before acceptance. Actual resource savings require target-device measurements.

Pending job registry: replace repeated linear lookup and full-list copies with a synchronized insertion-ordered ID index and lazily reused snapshot. Preserve public snapshot order and lifecycle locking. Serialize history deletion with the per-ID storage lock. Add host regressions for 10k pending jobs and 10k persisted completed records including backup restoration, deletion and reload. No on-device UI or timing acceptance implied.

## Integration checkpoint

Core and monitor CI 48501277679 succeeded at 507640945080cffa0a207a9288c1a3c347504af6. Integration starts from final-polish 45a7f81d43673d72f330406852744945e840d16e. 18 selected paths do not overlap final-polish changes; exclude the deferred modern Android workflow and changes to the existing visual E2E script. Preserve final-polish release workflow and scripts. Integration still needs regression validation; no release or physical performance acceptance claimed.
