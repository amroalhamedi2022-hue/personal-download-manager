/* Event-driven: no timers, page scanning or native background process. */
importScripts("capture.js");
if (chrome.downloads?.onCreated && chrome.action?.setBadgeText) {
  chrome.downloads.onCreated.addListener(async item => {
    if (item.incognito || !HyperGetCapture.normalize(item.finalUrl || item.url)) return;
    // Never cancel a native download without a confirmed native receipt.
    try { await chrome.action.setBadgeText({text:"NEW"}); } catch { /* Unsupported browser API. */ }
  });
}
