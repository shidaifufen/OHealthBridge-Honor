#!/usr/bin/env python3
"""Check package identities, launchers and capability boundaries before signing."""

import importlib.util
from pathlib import Path
import tempfile
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("editions", ROOT / "tools/editions.py")
editions = importlib.util.module_from_spec(spec)
spec.loader.exec_module(editions)
attr = editions.attr


def manifest(tree, package, version, launcher):
    root = tree.getroot()
    assert root.attrib["package"] == package
    assert root.get(attr("versionCode")) == version
    app = root.find("application")
    activities = [node.get(attr("name")) for node in app.findall("activity")
                  if any(cat.get(attr("name")) == "android.intent.category.LAUNCHER"
                         for cat in node.findall("intent-filter/category"))]
    assert activities == [launcher], activities
    return root, app


def test_phone():
    expected = {
        "forwarding": (True, False, "ForwardingHookEntry", "EditionActivity$Forwarding"),
        "mijia": (False, True, "MijiaHookEntry", "EditionActivity"),
        "combined": (True, True, "ForwardingHookEntry$WithMijia", "EditionActivity$Combined"),
    }
    version = ET.parse(ROOT / "AndroidManifest.xml").getroot().get(attr("versionCode"))
    with tempfile.TemporaryDirectory() as tmp:
        for name, (forward, voice, entry, activity) in expected.items():
            out = Path(tmp) / name
            editions.generate("phone", name, out)
            root, app = manifest(ET.parse(out / "AndroidManifest.xml"), "dev.ohealth.bridge", version,
                                 "dev.ohealth.bridge.ui." + activity)
            providers = {node.get(attr("authorities")) for node in app.findall("provider")}
            assert ("dev.ohealth.bridge.watch.state" in providers) == forward
            assert ("dev.ohealth.bridge.watch.events" in providers) == forward
            assert ("dev.ohealth.bridge.watch.voice" in providers) == voice
            queried = {node.get(attr("name")) for node in root.findall("queries/package")}
            assert ("io.github.mangi.mijiadirect" in queried) == voice
            if voice:
                provider = next(node for node in app.findall("provider")
                                if node.get(attr("authorities")) == "dev.ohealth.bridge.watch.voice")
                assert provider.get(attr("permission")) == "dev.ohealth.bridge.permission.WATCH_VOICE"
            assert "dev.ohealth.bridge.earbuds" not in providers
            assert "dev.ohealth.bridge.health.mijia" not in providers
            assert not app.findall("receiver")
            assert not root.findall("uses-permission[@%s='android.permission.INTERNET']" % attr("name"))
            meta = out / "META-INF/xposed"
            scope = (meta / "scope.list").read_text(encoding="utf-8").splitlines()
            assert len(scope) == len(set(scope))
            assert ("com.heytap.health" in scope) == forward
            assert ("io.github.mangi.mijiadirect" in scope) == voice
            assert not {"com.hihonor.audioaccessorymanager", "com.hihonor.camera", "com.tencent.mm"}.intersection(scope)
            assert (meta / "java_init.list").read_text(encoding="utf-8").strip() == "dev.ohealth.bridge." + entry


def test_watch():
    version = ET.parse(ROOT / "watch-local/AndroidManifest.xml").getroot().get(attr("versionCode"))
    for edition, mask in editions.WATCH.items():
        voice, nav, gestures = (bool(mask & bit) for bit in (1, 2, 4))
        root, app = manifest(editions.watch(edition), "dev.ohealth.watchlocal", version,
                             ".WristGestureActivity" if edition == "gestures" else ".MainActivity")
        permissions = {node.get(attr("name")) for node in root.findall("uses-permission")}
        services = {node.get(attr("name")) for node in app.findall("service")}
        assert ("android.permission.BLUETOOTH" in permissions) == (voice or nav)
        assert ("android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE" in permissions) == (voice or nav)
        assert "android.permission.WRITE_SECURE_SETTINGS" not in permissions
        assert "android.permission.INTERNET" not in permissions
        assert "android.permission.REQUEST_INSTALL_PACKAGES" not in permissions
        assert app.find("activity[@%s='.ReceiveApkActivity']" % attr("name")) is None
        assert (".WristGestureService" in services) == gestures
        assert (app.find("activity[@%s='.WristWakeActivity']" % attr("name")) is not None) == gestures
        assert (".LocalVoiceService" in services) == voice
        assert (".CompanionCallService" in services) == voice
        assert (app.find("activity[@%s='.WeChatCallActivity']" % attr("name")) is not None) == (voice and nav)
        assert ("android.permission.MANAGE_OWN_CALLS" in permissions) == voice
        assert ("android.permission.FOREGROUND_SERVICE_PHONE_CALL" in permissions) == voice
        assert (".RelayService" in services) == (voice or nav)
        assert (app.find("provider") is not None) == (voice or nav)
        if voice or nav:
            assert app.find("provider").get(attr("permission")) == "dev.ohealth.bridge.permission.WATCH_VOICE"
        assert (app.find("activity[@%s='.PairingActivity']" % attr("name")) is not None) == (voice or nav)
        assert app.find("meta-data").get(attr("value")) == str(mask)
        assert app.get(attr("debuggable")) == "false"


if __name__ == "__main__":
    test_phone()
    test_watch()
    print("Edition manifest boundaries: all 9 variants passed")
