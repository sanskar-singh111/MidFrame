"""Looks inside a built APK for anything that belongs to the live test, the game window test or Shizuku.

    python3 android/check_apk.py app-release.apk               must have none of it
    python3 android/check_apk.py --livetest app-livetest.apk   must have all of it
    python3 android/check_apk.py --signed app-release.apk      and is not signed with a debug key

The second form shows that the search works: the same words are found where they should be.
Needs the Android SDK build tools (ANDROID_HOME, or sdk.dir in android/local.properties).
"""
import argparse
import os
import re
import subprocess
import sys
import zipfile
from pathlib import Path


def tool(name):
    home = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not home:
        home = re.search(r"sdk\.dir=(.*)", (Path(__file__).parent / "local.properties").read_text())[1]
    found = sorted((Path(home) / "build-tools").glob(f"*/{name}"), key=lambda p: [int(n) for n in re.findall(r"\d+", p.parent.name)])
    return str(found[-1])


def run(*cmd):
    return subprocess.run(cmd, capture_output=True, text=True, check=True).stdout


ap = argparse.ArgumentParser()
ap.add_argument("apk")
ap.add_argument("--livetest", action="store_true")
ap.add_argument("--signed", action="store_true")
args = ap.parse_args()

manifest = run(tool("aapt2"), "dump", "xmltree", "--file", "AndroidManifest.xml", args.apk)
permissions = re.findall(r"uses-permission: name='([^']+)'", run(tool("aapt2"), "dump", "permissions", args.apk))
services = re.findall(r"E: service \(line=\d+\)\s+(?:A: [^\n]*\n\s+)*?A: [^\n]*:name\([^\n]*?=\"([^\"]+)\"", manifest)
with zipfile.ZipFile(args.apk) as z:
    dex = b"".join(z.read(n) for n in z.namelist() if n.endswith(".dex"))
    native = b"".join(z.read(n) for n in z.namelist() if n.endswith(".so"))
    files = z.namelist()

# What is searched, and whether it is there.
found = {
    "manifest: accessibility service": "accessibilityservice" in manifest or "BIND_ACCESSIBILITY_SERVICE" in manifest,
    "manifest: foreground service permission": any("FOREGROUND_SERVICE" in p for p in permissions),
    "manifest: screen capture service type": "foregroundServiceType" in manifest,
    "manifest: notification permission": "android.permission.POST_NOTIFICATIONS" in permissions,
    "manifest: any service": "E: service" in manifest,
    "code: accessibility service": b"Landroid/accessibilityservice/" in dex,
    "code: screen capture": b"Landroid/media/projection/" in dex,
    "code: overlay window": b"MidFrame overlay" in dex,
    "code: live test classes": re.search(rb"Lcom/midframe/app/(Live|Overlay|Picture|AllowList|FrontApp)", dex) is not None,
    "code: game window classes": re.search(rb"Lcom/midframe/(app/(Game(Window|Host|Service|Log)|StartActivity|Bridge|Touches|RefreshGuard)|shell/)", dex) is not None,
    "code: Shizuku": b"Lrikka/shizuku/" in dex or "rikka.shizuku" in manifest,
    "native: live test functions": re.search(rb"setupLive|readCode|takeCodes|LiveNative", native) is not None,
}
print(f"{Path(args.apk).name}: permissions {permissions or 'none'}, services {services or 'none'}, {len(files)} files")
bad = 0
for what, there in found.items():
    ok = there == (args.livetest and what not in ("code: game window classes", "code: Shizuku"))
    bad += not ok
    print("ok  " if ok else "FAIL", what, "is there" if there else "is not there")
if not args.livetest:
    asks = bool(permissions) or "E: uses-permission" in manifest
    bad += asks
    print("ok  " if not asks else "FAIL", "the app asks for no permission at all")
if args.signed:
    signer = run(tool("apksigner"), "verify", "--print-certs", args.apk)
    ok = "Android Debug" not in signer
    bad += not ok
    print("ok  " if ok else "FAIL", "signed with a release key")
print("all passed" if not bad else f"{bad} failed")
sys.exit(bool(bad))
