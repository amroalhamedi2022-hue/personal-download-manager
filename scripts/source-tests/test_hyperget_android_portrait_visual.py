"""Source contracts for the Android portrait/visual batch. Not device acceptance."""
from pathlib import Path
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
checks = {
    "one shared clock provider on home": home.count("LiquidProgressClock(") == 1,
    "cached renderer": "drawWithCache" in liquid and "onDrawBehind" in liquid,
    "two waves": "surfaceWave" in liquid and "secondaryWave" in liquid,
    "actual progress clipping": "fillWidth = size.width * fraction" in liquid and "clipPath(fillClip)" in liquid,
    "indeterminate capsule": "if (progress == null)" in liquid and "0.32f" in liquid,
    "theme channel": "unfilledTrackColor = myColors.surface" in liquid,
    "verified palette": all(c in liquid for c in ("0xFF122AEF", "0xFF143CF5", "0xFF0766FC", "0xFF0795FB", "0xFF00C5F5", "0xFF00DFEB")),
    "bounded bubbles": "if (compact) 2 else 3" in liquid,
    "active row wiring": "ActiveLiquidProgress(progress, modifier, compact = true," in rows,
    "active detail wiring": "ActiveLiquidProgress(progress, Modifier.fillMaxWidth().height(22.dp).semantics" in detail,
    "navigation uses real menu": "menu = component.mainMenu" in home and "RenderMainMenu(component)" not in nav,
    "drawer constrained before measurement": "val drawerWidth = minOf(maxWidth * (if (tabletDock) .36f else .78f), 288.dp)" in home and "Modifier.width(drawerWidth)" in home,
    "calm liquid animation": "tween(12000, easing = LinearEasing)" in liquid,
    "static paused liquid": "palette.map { lerp(it, colors.surface, 0.58f) }" in liquid,
    "part liquid": "ActiveLiquidProgress(partProgress, modifier, compact = true," in detail,
    "real dashboard": "DownloadOverviewHeader(downloadList)" in downloads and "scrollToItem(index + 1)" in home,
    "adaptive dock": "maxWidth >= 700.dp" in home and "drawerWidth * fraction" in home,
    "glass drawer": "drawerStyle = true" in home,
    "part fraction clamped": "(it / 100f).coerceIn(0f, 1f)" in detail,
    "part controls in release": "Res.string.hyperget_only_active_parts" in detail and "if (useIsInDebugMode())" not in detail,
    "RTL drag": "LayoutDirection.Ltr" in home and "detectHorizontalDragGestures" in home,
    "bounded layout": "widthIn(max = 920.dp)" in home and "widthIn(max = 720.dp)" in home,
    "selection lookup": "selectionList.toHashSet()" in downloads and "item.id in selectedIds" in downloads,
    "guarded URL edit": "checkEnable = editDownloadAction.isEnabled" in actions and "onActionPerformed = { editDownloadAction() }" in actions,
    "notification private": notify.count(".setVisibility(NotificationCompat.VISIBILITY_PRIVATE)") == 3,
    "notification bounded percent": "percent?.coerceIn(0, 100)" in notify,
    "new palettes preserve legacy dark and light": all(x in themes for x in ('id = "dark"', 'id = "light"', 'id = "hyperget_dark"', 'id = "hyperget_light"')),
    "Android defaults only": 'override val theme: String get() = "hyperget_dark"' in defaults,
}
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
