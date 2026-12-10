# HyperGet 2.2 — simplified transfer center
- Six task-oriented tiles: send map, receive map, send parts, receive parts, assemble, resume.
- Advanced controls isolated in a separate page. Existing allocation, identity, range/hash, recovery, pairing, remote control, live sync and export implementations retained.
- Direct parts QR offers are foreground-only, one-use authenticated LAN sessions; no persistent pairing required. Receiver uses camera preview or pasted ticket; for existing tasks only missing parts are requested, for new tasks the bundle is imported.
- Android network determines negotiated Wi-Fi band and throughput; no claim of forced 5 GHz, Wi-Fi Direct or verified real-device speed. Map delivery uses existing secure map/share workflow; direct QR currently covers parts, not map/source transfer.
- This change needs CI and real-device QR/cross-device acceptance. Do not deliver unverified APK.
