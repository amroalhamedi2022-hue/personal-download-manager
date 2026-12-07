"use strict";
const $ = id => document.getElementById(id);
const status = message => { $("status").textContent = message; };
const floatingId = "hyperget-floating-v1";
const patterns = ["http://*/*","https://*/*"];
const selected = new Set();
function refresh() {
  const a = $("send"), href = HyperGetCapture.handoff([...selected]);
  a.hidden = !href; a.style.display = href ? "block" : "none";
  if (href) a.href = href; else a.removeAttribute("href");
  const refreshLink = $("refresh"), refreshHref = HyperGetCapture.handoff([...selected], "refresh");
  refreshLink.hidden = !refreshHref; refreshLink.style.display = refreshHref ? "block" : "none";
  if (refreshHref) refreshLink.href = refreshHref; else refreshLink.removeAttribute("href");
  if (selected.size && !href) status("Too many links or total URL length too large. Select fewer.");
}
function display(items) {
  selected.clear(); $("links").replaceChildren();
  const unique = new Map();
  for (const item of items) {
    const url = HyperGetCapture.normalize(item.url);
    if (url && !unique.has(url) && unique.size < 100) unique.set(url, item.label || new URL(url).pathname);
  }
  for (const [url, title] of unique) {
    const row = document.createElement("label"), check = document.createElement("input"), name = document.createElement("span");
    check.type = "checkbox"; name.textContent = String(title).slice(0,200);
    check.addEventListener("change", () => {
      if (check.checked && selected.size >= HyperGetCapture.MAX_LINKS) {check.checked=false;return;}
      if (check.checked) selected.add(url); else selected.delete(url);
      refresh();
    });
    row.append(check,name); $("links").append(row);
  }
  status(unique.size ? unique.size + " candidate(s). Select up to 20." : "No supported file links found."); refresh();
}
$("recent").addEventListener("click", async () => {
  try {
    const items = await chrome.downloads.search({orderBy:["-startTime"],limit:30});
    display(items.filter(x => !x.incognito).map(x => ({url:x.finalUrl || x.url,label:(x.filename || "Download").split(/[\\/]/).pop()+" — "+x.state})));
    await chrome.action.setBadgeText({text:""});
  } catch { status("Edge does not expose the download list on this version."); }
});
$("scan").addEventListener("click",async () => {
  try {
    const [tab] = await chrome.tabs.query({active:true,currentWindow:true});
    if (!tab?.id) return status("No active website.");
    const [result] = await chrome.scripting.executeScript({target:{tabId:tab.id},func:() => Array.from(document.querySelectorAll("a[href]")).slice(0,5000).map(a=>({url:a.href,label:a.textContent.trim().slice(0,160),explicit:a.hasAttribute("download")}))});
    display((result?.result || []).filter(x=>HyperGetCapture.likelyFile(x.url,x.explicit)));
  } catch { status("Page access is unavailable. Open a normal website."); }
});
async function floatingEnabled() {
  try {return (await chrome.scripting.getRegisteredContentScripts({ids:[floatingId]})).length > 0;} catch {return false;}
}
async function refreshFloating() {
  $("floating").textContent = await floatingEnabled() ? "Disable direct file chooser" : "Ask before direct file downloads";
}
$("floating").addEventListener("click",async () => {
  try {
    if ($("floating").textContent.startsWith("Disable")) {
      await chrome.scripting.unregisterContentScripts({ids:[floatingId]});
      await chrome.permissions.remove({origins:patterns});
      status("Disabled for new pages. Reload open tabs to stop the existing chooser.");
    } else {
      if (!await chrome.permissions.request({origins:patterns})) return status("Website access not granted.");
      await chrome.scripting.registerContentScripts([{id:floatingId,matches:patterns,js:["capture.js","floating.js"],runAt:"document_idle",persistAcrossSessions:true}]);
      status("Enabled. Reload the current website. Direct file links will ask which downloader to use.");
    }
    await refreshFloating();
  } catch {status("This Edge build does not support persistent page offers.");}
});
refreshFloating(); refresh();
