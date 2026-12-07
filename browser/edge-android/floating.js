(() => {
  if (globalThis.__hypergetFloatingLoaded || !globalThis.HyperGetCapture) return;
  globalThis.__hypergetFloatingLoaded = true;
  let panel;
  function close() { panel?.remove(); panel = undefined; }
  function show(anchor) {
    close();
    const link = HyperGetCapture.handoff([anchor.href]);
    if (!link) return false;
    const host = document.createElement("div");
    host.style.cssText = "position:fixed;right:12px;bottom:16px;z-index:2147483647;max-width:calc(100vw - 24px)";
    const shadow = host.attachShadow({mode:"closed"});
    const box = document.createElement("section");
    box.setAttribute("aria-label","HyperGet download options");
    box.style.cssText = "background:#17232d;color:#fff;border:1px solid #638b9d;border-radius:16px;padding:12px;font:14px system-ui;box-shadow:0 5px 18px #0005;max-width:290px;display:flex;flex-wrap:wrap;gap:8px;align-items:center";
    const name = document.createElement("strong");
    name.textContent = "Download with HyperGet";
    name.style.cssText = "flex-basis:100%;font-size:15px";
    const open = document.createElement("a");
    open.textContent = "Open HyperGet";
    open.href = link;
    open.style.cssText = "background:#b8dfe8;color:#132833;padding:9px;border-radius:10px;text-decoration:none;font-weight:600";
    const native = document.createElement("a");
    native.textContent = "Continue in Edge";
    native.href = anchor.href;
    for (const attr of ["download","target","rel","referrerpolicy"]) {
      if (anchor.hasAttribute(attr)) native.setAttribute(attr,anchor.getAttribute(attr));
    }
    native.addEventListener("click", () => { host.hidden = true; });
    const dismiss = document.createElement("button");
    dismiss.type = "button"; dismiss.textContent = "×"; dismiss.setAttribute("aria-label","Dismiss");
    dismiss.addEventListener("click",close);
    for (const b of [native,dismiss]) b.style.cssText="background:#354650;color:white;border:0;border-radius:10px;padding:9px;cursor:pointer;text-decoration:none";
    box.append(name,open,native,dismiss);
    shadow.append(box); document.documentElement.append(host); panel = host;
    return true;
  }
  // Only explicit, user-initiated links; do not intercept forms, scripts, blobs or DRM.
  document.addEventListener("click", event => {
    if (!event.isTrusted || event.defaultPrevented || event.button !== 0 ||
        event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
    const anchor = event.target instanceof Element ? event.target.closest("a[href]") : null;
    if (!anchor || anchor.hasAttribute("onclick") || anchor.hasAttribute("ping") ||
        !HyperGetCapture.likelyFile(anchor.href,anchor.hasAttribute("download"))) return;
    // Opt-in chooser for plain direct links: wait for an explicit browser/app choice.
    // Script-driven downloads, forms and other links remain untouched.
    if (show(anchor)) {
      event.preventDefault();
      event.stopImmediatePropagation();
    }
  }, true);
  chrome.runtime.onMessage.addListener(message => {
    if (message?.type === "hyperget-disable-floating") close();
  });
})();
