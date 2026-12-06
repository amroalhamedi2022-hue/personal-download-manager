# HyperGet Android — portrait visual batch (2026-12-06)

Base: c83b689b5756a9416e996fdd1d30986dfb841ccb, PR #67; Windows PRs and main unchanged.

## Coded; compile and runtime gate pending
- Windows liquid renderer selectively ported from 97556dd, original six-stop palette, cached paths/brushes, double waves, bounded bubbles, real progress clipping and unknown-length capsule. Active home rows use a shared screen clock, active detail window retains existing layout. Non-downloading status rendering is retained.
- Start-side animated menu uses existing real menu actions; RTL direction; bounded portrait layout, narrower toolbar and improved selection lookup. Translucency is not true backdrop blur.
- Midnight/Frost theme choices with Android-specific new-profile defaults; existing saved theme IDs preserved. Existing users can explicitly select new theme.
- Adaptive launcher uses darker navy and Windows-inspired arrow/ring/tray; simplified monochrome notification glyph, private lock-screen visibility, branded accent and bounded progress.
- Explicit localized Update URL / Edit in direct selection menu. Keeps existing active-download guard; pause first. Corrected unreachable no-resume icon. No claim of cross-resource identity-safe resume or auto-pause.
- Existing download window and storage preserved; no package identifier or signer change.

## Evidence required
- Exact SHA Android compile, unit tests and internal emulator smoke. Internal debug only, not a delivery.
- 1600x2560 portrait and 2560x1600 landscape emulator layout screenshots (simulated display, not Xiaomi hardware). Human pixel review including RTL, long strings, real active transfers and drawer gestures.
- Actual Xiaomi Pad 5 120 Hz frame timing, battery, RAM, network, background/HyperOS behavior and notification actions. Phone compact layout.
- Real URL replacement using same/different ETag and size, signed URL expiry, cancellation races, retained bytes and final SHA256. Do not enable unsafe auto-pause.
- Integrate reviewed compatible core safety fixes (#65), then package/collector wiring (#68), and performance baseline (#66) on Android independently.
- Release: use original signing certificate; exact package/versionCode/certificate and SHA256, test update preserving existing downloads and settings. No debug APK for owner, no publication/merge or release claim before evidence.
- Windows tray/Explorer/native messaging are not Android acceptance requirements; Windows-specific functionality remains separately tracked.
