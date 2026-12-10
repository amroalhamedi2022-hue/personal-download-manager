# HyperGet 2.0 release
Owner version sequence: 2.0, 2.1, 2.2, etc. Android package app.personaldownloadmanager remains unchanged. Version code uses existing major/minor bit encoding: 2.0 = 1048576; 2.1 = 1049088; 2.2 = 1049600. The Android Gradle version is explicit rather than inferred from unrelated upstream tags. No signer replacement.
## Integration and validation
- Final polish d84af6ab21437256d3721444ab5150c526a5cc49 passed run 48504173150.
- PR #71 f85ec603c038fbc90d3fe7f5532d23b13a0ae74a passed full desktop core/monitor run 48503968518; merged as 06ae169a9c58b199ba19b5666e6555879c71c872. Exact 18-path union verified.
- Merged run 48507446422 compiled Android, passed selected core and Android unit tests, compiled instrumentation APK; Android 13 process crashed before instrumented tests due to DownloadMonitor.stopSpeedMeter accessing downloadSpeedFlow before property initialization. Fix moves subscription init to end of class, retaining speed optimizations. Android regression and release build must pass on fixed source.
- Preserve dark adaptive icon, all final-polish and Continuity changes. UIDT and Android 15/16 work deferred. Physical tablet measurements, full >4 GiB transfer and signed update install remain unverified.
- Original certificate SHA256 c0aa11b1745aae5a2667dbf660f894a5c55ec15d584696c1a0a481b71d4338a2 verified from recovered owner archive locally. No private material in repository.
