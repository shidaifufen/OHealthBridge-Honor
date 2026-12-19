#!/usr/bin/env python3
"""Generate manifest and LSPosed entry points for same-signature editions."""

import argparse
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
ANDROID = "http://schemas.android.com/apk/res/android"
ET.register_namespace("android", ANDROID)

PHONE = {
    "forwarding": (True, False, "ForwardingHookEntry", "EditionActivity$Forwarding", "荣耀转发"),
    "mijia": (False, True, "MijiaHookEntry", "EditionActivity", "米家适配"),
    "combined": (True, True, "ForwardingHookEntry$WithMijia", "EditionActivity$Combined", "荣耀转发与米家"),
}
WATCH = {
    "gestures": 4,
    "voice": 1,
    "navigation": 2,
    "navigation-gestures": 6,
    "voice-gestures": 5,
    "voice-navigation": 3,
}
FORWARDING_SCOPE = ("com.heytap.health", "com.android.systemui", "com.autonavi.minimap",
                    "com.baidu.BaiduMap", "com.hihonor.controlcenter")
MIJIA_SCOPE = ("com.hihonor.magicvoice", "com.hihonor.controlcenter", "io.github.mangi.mijiadirect")


def attr(name):
    return f"{{{ANDROID}}}{name}"


def launcher(application, component):
    activity = ET.SubElement(application, "activity", {attr("name"): component, attr("exported"): "true"})
    intent = ET.SubElement(activity, "intent-filter")
    ET.SubElement(intent, "action", {attr("name"): "android.intent.action.MAIN"})
    ET.SubElement(intent, "category", {attr("name"): "android.intent.category.LAUNCHER"})


def retain(parent, names):
    for child in list(parent):
        if child.get(attr("name")) not in names:
            parent.remove(child)


def phone(edition, out):
    forward, mijia, entry, activity, label = PHONE[edition]
    tree = ET.parse(ROOT / "AndroidManifest.xml")
    manifest = tree.getroot()
    app = manifest.find("application")
    app.set(attr("label"), label)
    app.set(attr("name"), "dev.ohealth.bridge.ui.EditionApp")
    components = {"io.github.libxposed.service.XposedProvider", "dev.ohealth.bridge.ui.CameraSettingsProvider"}
    queries = set()
    if forward:
        components.update(("dev.ohealth.bridge.watchcard.WatchStateProvider",
                           "dev.ohealth.bridge.mijia.WatchEventProvider"))
        queries.update(("com.heytap.health", "dev.ohealth.watchlocal"))
    if mijia:
        components.add("dev.ohealth.bridge.mijia.WatchVoiceProvider")
        queries.update(("io.github.mangi.mijiadirect", "dev.ohealth.watchlocal"))
    retain(app, components)
    retain(manifest.find("queries"), queries)
    for node in list(manifest.findall("uses-permission")):
        if node.get(attr("name")) != "dev.ohealth.bridge.permission.WATCH_VOICE":
            manifest.remove(node)
    launcher(app, "dev.ohealth.bridge.ui." + activity)
    meta = out / "META-INF/xposed"
    meta.mkdir(parents=True, exist_ok=True)
    scope = dict.fromkeys((FORWARDING_SCOPE if forward else ()) + (MIJIA_SCOPE if mijia else ()))
    (meta / "scope.list").write_text("\n".join(scope) + "\n", encoding="utf-8")
    (meta / "java_init.list").write_text("dev.ohealth.bridge." + entry + "\n", encoding="utf-8")
    return tree


def watch(edition, provisioning=False):
    mask = WATCH[edition]
    voice, nav, gestures = (bool(mask & feature) for feature in (1, 2, 4))
    tree = ET.parse(ROOT / "watch-local/AndroidManifest.xml")
    manifest = tree.getroot()
    app = manifest.find("application")
    app.set(attr("debuggable"), "true" if provisioning else "false")
    app.set(attr("label"), {
        "gestures": "手腕手势", "voice": "米家语音桥", "navigation": "导航提醒",
        "navigation-gestures": "导航提醒与手势", "voice-gestures": "米家语音与手势",
        "voice-navigation": "米家语音与导航",
    }[edition])
    components, permissions = set(), set()
    if voice or nav:
        components.update((".MainActivity", ".PairingActivity", ".BootReceiver", ".RelayService"))
        permissions.update(("BLUETOOTH", "BLUETOOTH_ADMIN", "BLUETOOTH_CONNECT", "FOREGROUND_SERVICE",
                            "POST_NOTIFICATIONS", "RECEIVE_BOOT_COMPLETED", "WAKE_LOCK"))
    if voice:
        components.update((".ResultActivity", ".LocalVoiceService", ".CompanionCallService"))
    if nav or voice:
        components.add(".WatchRelayProvider")
    if nav and voice:
        components.add(".WeChatCallActivity")
    if gestures:
        permissions.add("WAKE_LOCK")
        components.update((".WristGestureActivity", ".WristWakeActivity", ".WristBindingPickerActivity",
                           ".WristGestureDetailActivity", ".WristGestureTuningActivity", ".WristGestureService"))
    if voice:
        permissions.update(("MANAGE_OWN_CALLS", "FOREGROUND_SERVICE_PHONE_CALL"))
    if voice or nav:
        permissions.add("FOREGROUND_SERVICE_CONNECTED_DEVICE")
    if nav or gestures:
        permissions.add("VIBRATE")
    retain(app, components)
    queries = manifest.find("queries")
    for child in list(queries):
        name = child.get(attr("name"))
        if (name == "dev.ohealth.bridge" and (voice or nav)
                or name == "io.github.mangi.mijiadirect" and voice
                or child.tag == "intent" and gestures):
            continue
        queries.remove(child)
    for node in list(manifest.findall("uses-permission")):
        name = node.get(attr("name"))
        if (name == "dev.ohealth.bridge.permission.WATCH_VOICE" and (voice or nav)
                or name.removeprefix("android.permission.") in permissions):
            continue
        manifest.remove(node)
    if not (voice or nav):
        app.remove(next(child for child in app if child.get(attr("name")) == ".WristGestureActivity"))
        launcher(app, ".WristGestureActivity")
    ET.SubElement(app, "meta-data", {attr("name"): "dev.ohealth.watchlocal.FEATURES", attr("value"): str(mask)})
    return tree


def generate(target, edition, out, provisioning=False):
    out.mkdir(parents=True, exist_ok=True)
    tree = phone(edition, out) if target == "phone" else watch(edition, provisioning)
    ET.indent(tree)
    tree.write(out / "AndroidManifest.xml", encoding="utf-8", xml_declaration=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("target", choices=("phone", "watch"))
    parser.add_argument("edition")
    parser.add_argument("out", type=Path)
    parser.add_argument("--provisioning", action="store_true")
    args = parser.parse_args()
    if args.edition not in (PHONE if args.target == "phone" else WATCH):
        parser.error("unsupported edition")
    if args.provisioning and (args.target != "watch" or args.edition == "gestures"):
        parser.error("Bluetooth provisioning applies to relay-capable companions only")
    generate(args.target, args.edition, args.out, args.provisioning)


if __name__ == "__main__":
    main()
