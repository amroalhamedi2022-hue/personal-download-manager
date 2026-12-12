"""Source contracts for the Android portrait/visual batch. Not device acceptance."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parents[2]
android = root / "android/app/src/main"
kotlin = android / "kotlin/com/abdownloadmanager/android"
def read(path):
    return path.read_text(encoding="utf-8")

liquid = read(kotlin / "ui/LiquidProgress.kt")
home = read(kotlin / "pages/home/HomePage.kt")
rows = read(kotlin / "pages/home/RenderDownloadItem.kt")
detail = read(kotlin / "pages/singledownload/ProgressDownloadPage.kt")
nav = read(kotlin / "pages/home/BottomNavigation.kt")
downloads = read(kotlin / "pages/home/DownloadList.kt")
actions = read(kotlin / "pages/home/AndroidDownloadActions.kt")
notify = read(kotlin / "util/ABDMServiceNotificationManager.kt")
themes = read(root / "shared/app/src/commonMain/kotlin/com/abdownloadmanager/shared/ui/theme/DefaultThemes.kt")
defaults = read(root / "shared/app/src/androidMain/kotlin/com/abdownloadmanager/shared/storage/appsettings/DefaultAppSettings.android.kt")
overview = read(kotlin / "pages/home/DownloadOverview.kt")
component = read(kotlin / "pages/home/HomeComponent.kt")
surfaces = read(kotlin / "pages/home/ClaritySurface.kt")
hub = read(kotlin / "pages/continuity/ContinuityPanel.kt")
checks = {
    "one shared clock provider on home": home.count("LiquidProgressClock(") == 1,
    "cached renderer": "drawWithCache" in liquid and "onDrawBehind" in liquid,
    "two waves": "surfaceWave" in liquid and "secondaryWave" in liquid,
    "actual progress clipping": "fillWidth = size.width * fraction" in liquid and "clipPath(fillClip)" in liquid,
    "indeterminate capsule": "if (progress == null)" in liquid and "0.32f" in liquid,
    "theme channel": "unfilledTrackColor = colors.surface" in liquid,
    "midnight liquid palette": all(c in liquid for c in ("0xFF096C92", "0xFF0D9AB1", "0xFF15BBA7", "0xFF47DFA4", "0xFF94F89F")),
    "bounded bubbles": "if (compact) 2 else 3" in liquid,
    "active row wiring": "ActiveLiquidProgress(progress, modifier, compact = false," in rows and "itemState.downloadFraction()" in rows,
    "active detail wiring": "ActiveLiquidProgress(progress, Modifier.fillMaxWidth().height(30.dp).semantics" in detail and "itemState.downloadFraction()" in detail,
    "navigation uses real menu": "RenderMenuInSinglePage(component.mainMenu" in home and "RenderMainMenu(component)" not in nav,
    "drawer constrained before measurement": "val drawerWidth = if (tabletDock) (maxWidth * .315f).coerceIn(232.dp, 288.dp)" in home and ".width(drawerWidth)" in home,
    "calm liquid animation": "LiquidCycleNanos = 12_000_000_000.0" in liquid,
    "static paused liquid": "trackPhase.sample(if (active) sharedPhase.value else null)" in liquid,
    "part liquid": "ActiveLiquidProgress(partProgress, modifier, compact = true," in detail,
    "real dashboard": "DownloadOverviewHeader(overview, tablet, filterTitle, onFilterClick, current, onStatus, onTransfer)" in downloads and "component.activeDownloadList.collectAsState()" in home and "scrollToItem(index + 1 + visibleTransfers.size)" in home,
    "visible row animation": "LiquidProgressClock(animateVisible)" in home and "layoutInfo.visibleItemsInfo.any" in home and "item?.id == row.key" in home,
    "no frame requests when disabled": "if (durationScale?.scaleFactor == 0f) return@LaunchedEffect" in liquid,
    "cached static hero": "drawWithCache" in surfaces and "withFrameNanos" not in surfaces and ".blur(" not in surfaces,
    "one history index": "remember(completed) { CompletedHistory(completed) }" in home and "history.summarize(" in home,
    "functional overview controls": "clickable { onStatus(status) }" in overview and "clickable(onClick = onTransfer)" in overview,
    "direct assembly and QR": "TransferScreen.RESUME to TransferScreen.ASSEMBLE" in hub and "if (next == TransferScreen.RECEIVE) openCamera()" in hub,
    "transfer source refresh": "LaunchedEffect(selected, store, reselect," in hub and "reselect++" in hub,
    "offline local recheck": "checkLocalParts(m.downloadId)" in hub and "result.damaged" in hub and "result.onPeers" in hub,
    "adaptive dock": "maxWidth >= 600.dp" in home and "maxWidth - dockInset >= 600.dp" in home and "drawerWidth * openFraction" in home,
    "glass drawer": "surface = GlassSurface.Drawer" in home,
    "part fraction clamped": "part.downloadFraction()" in detail and "(downloaded.toDouble() / total).coerceIn(0.0, 1.0)" in liquid,
    "part controls in release": "Res.string.hyperget_only_active_parts" in detail and "if (useIsInDebugMode())" not in detail,
    "RTL drag": "LayoutDirection.Ltr" in home and "awaitPointerEvent(PointerEventPass.Initial)" in home and "viewConfiguration.touchSlop" in home,
    "bounded layout": "widthIn(max = 920.dp)" in home and ".width(drawerWidth)" in home,
    "visible selection only": all(x in home for x in ("component.newSelection(visibleDownloads.map", "component.onRequestSelectInside(visibleDownloads)", "component.onRequestInvertSelection(visibleDownloads)")),
    "direct browser and batch": "component::openBrowser" in nav and "component::openBulkLinks" in nav,
    "selection lookup": "selectionList.toHashSet()" in downloads and "item.id in selectedIds" in downloads,
    "guarded URL edit": "checkEnable = editDownloadAction.isEnabled" in actions and "onActionPerformed = { mainItem.value?.let(onEditDownload) }" in actions
        and "onEditDownload = ::requestOwnerEdit" in component
        and 'if (hasProtectedDownloads(listOf(id))) sendEffect(Effects.OwnerOverride("Edit protected download?"' in component
        and "editDownloadDialogManager.openEditDownloadDialog(id)" in component,
    "notification private": notify.count(".setVisibility(NotificationCompat.VISIBILITY_PRIVATE)") == 3,
    "notification bounded percent": "percent?.coerceIn(0, 100)" in notify,
    "new palettes preserve legacy dark and light": all(x in themes for x in ('id = "dark"', 'id = "light"', 'id = "hyperget_dark"', 'id = "hyperget_light"')),
    "Android defaults only": 'override val theme: String get() = "hyperget_dark"' in defaults,
}

def luminance(value):
    components = [(value >> shift & 255) / 255 for shift in (16, 8, 0)]
    linear = [component / 12.92 if component <= .04045 else ((component + .055) / 1.055) ** 2.4
              for component in components]
    return sum(channel * weight for channel, weight in zip(linear, (.2126, .7152, .0722)))

optics = read(kotlin / "ui/HyperGetGlassPalette.kt")
for theme_id in ("burgundy", "sand", "sage", "slate_blue", "lilac_mist"):
    palette = re.search(r'id = "' + theme_id + r'".*?\n    \)', themes, re.S).group()
    colors = {role: int(rgb, 16) if rgb else 0xFFFFFF
              for role, rgb in re.findall(r'(\w+) = Color(?:\(0xFF([0-9A-F]{6})\)|\.White)', palette)}
    pairs = [("onBackground", "background"), ("onSurface", "surface"),
             ("onPrimary", "primary"), ("onPrimary", "primaryVariant"),
             ("onSecondary", "secondary"), ("onSecondary", "secondaryVariant"),
             *((role, "surface") for role in ("error", "success", "warning", "info"))]
    colors.setdefault("onPrimaryGradient", 0xFFFFFF)
    pairs += [("onPrimaryGradient", role) for role in ("primary", "secondary")]
    for foreground, background in pairs:
        low, high = sorted((luminance(colors[foreground]), luminance(colors[background])))
        checks[f"{theme_id} {foreground} on {background} is at least 4.5:1"] = (high + .05) / (low + .05) >= 4.5
    checks[f"{theme_id} with its own glass and liquid colors"] = f'"{theme_id}" to HyperGetGlassPalette(' in optics
ns = "{http://schemas.android.com/apk/res/android}"
manifest = ET.parse(android / "AndroidManifest.xml").getroot()
app = manifest.find("application")
checks["adaptive launcher active"] = app.attrib.get(ns + "icon") == "@mipmap/ic_launcher"
for filename in ("ic_monochrome.xml", "ic_launcher_foreground.xml", "ic_launcher_monochrome.xml"):
    ET.parse(android / "res/drawable" / filename)
checks["notification glyph size"] = ET.parse(android / "res/drawable/ic_monochrome.xml").getroot().attrib.get(ns + "width") == "24dp"
for name, passed in checks.items():
    print(("PASS" if passed else "FAIL"), name)
assert all(checks.values()), [name for name, passed in checks.items() if not passed]
print(f"{len(checks)} source contracts passed; not device/visual acceptance.")
