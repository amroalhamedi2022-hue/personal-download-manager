/* Shared pure helpers; no network or persistent browsing data. */
(function (root) {
  "use strict";
  const MAX_LINKS = 20, MAX_PAYLOAD = 8192;
  const extension = /\.(?:zip|7z|rar|tar|gz|bz2|xz|iso|apk|exe|msi|dmg|deb|rpm|pdf|epub|mp3|m4a|flac|wav|mp4|mkv|webm|mov|avi|docx?|xlsx?|pptx?|csv|torrent|bin)(?:$)/i;
  function normalize(raw) {
    if (typeof raw !== "string" || !raw || raw.length > 4096 || /[\s\x00-\x1f\x7f]/u.test(raw)) return null;
    try {
      const url = new URL(raw);
      if (!["http:", "https:"].includes(url.protocol) || !url.hostname || url.username || url.password) return null;
      return url.href;
    } catch { return null; }
  }
  function likelyFile(raw, explicit = false) {
    const url = normalize(raw);
    return !!url && (explicit || extension.test(new URL(url).pathname));
  }
  function handoff(rawLinks, mode = "capture") {
    if (!["capture", "refresh"].includes(mode)) return null;
    if (mode === "refresh" && (!Array.isArray(rawLinks) || rawLinks.length !== 1)) return null;
    if (!Array.isArray(rawLinks) || !rawLinks.length || rawLinks.length > MAX_LINKS) return null;
    const links = rawLinks.map(normalize);
    if (links.some(x => !x)) return null;
    const query = [...new Set(links)].map(x => "url=" + encodeURIComponent(x)).join("&");
    if (("hyperget://" + mode + "?" + query).length > MAX_PAYLOAD) return null;
    return "intent://" + mode + "?" + query + "#Intent;scheme=hyperget;package=app.personaldownloadmanager;end";
  }
  root.HyperGetCapture = {normalize, likelyFile, handoff, MAX_LINKS};
  if (typeof module !== "undefined") module.exports = root.HyperGetCapture;
})(globalThis);
