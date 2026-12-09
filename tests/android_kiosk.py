"""Run the native kiosk UI against a disposable database, backend and Oracle EEPROM."""
import argparse
import base64
import json
import os
from pathlib import Path
import re
import subprocess
from urllib.request import Request, urlopen

from card_test_stack import ROOT, disposable_stack


def run(device, image, capture=False):
    if not re.fullmatch(r"emulator-\d+", device):
        raise ValueError("Specify an Android emulator serial")
    sdk = Path(os.environ.get("ANDROID_HOME", Path(os.environ["LOCALAPPDATA"]) / "Android/Sdk"))
    adb = [str(sdk / "platform-tools/adb.exe"), "-s", device]
    outputs = ROOT / "android/kiosk/build/outputs/apk"
    for apk in (outputs / "debug/kiosk-debug.apk", outputs / "androidTest/debug/kiosk-debug-androidTest.apk"):
        subprocess.run([*adb, "install", "-r", "-g", apk], check=True, timeout=90)
    subprocess.run([*adb, "shell", "input", "keyevent", "KEYCODE_WAKEUP"], check=True, timeout=10)
    subprocess.run([*adb, "shell", "wm", "dismiss-keyguard"], check=True, timeout=10)

    with disposable_stack(image, port=19089) as (_, compose, _):
        address = compose("port", "backend", "8180").strip()

        def post(path, body, token=None):
            headers = {"Content-Type": "application/json"}
            if token:
                headers["Authorization"] = "Bearer " + token
            request = Request(f"http://{address}/api/{path}", data=json.dumps(body).encode(), headers=headers)
            with urlopen(request, timeout=60) as response:
                return json.load(response)

        def login(user, password):
            return post("auth/login", {"username": user, "password": password})["token"]

        employee = login("nv01", "NhanVien@2026")
        admin = login("admin", "AgriAdmin@2026")
        photo = base64.b64encode((ROOT / "demo/portraits/nv01.jpg").read_bytes()).decode()
        request = post("employee/requests", {"fullName": "Kiosk Test", "dob": "2000-01-01",
                       "cccd": "000000000001", "photo": "data:image/jpeg;base64," + photo, "pin": "001234"}, employee)
        card = post(f"admin/requests/{request['id']}/issue", {"groupId": 1}, admin)
        port = address.rsplit(":", 1)[1]
        cmd = [*adb, "shell", "am", "instrument", "-w", "-r",
               "-e", "fixtureServer", f"http://10.0.2.2:{port}", "-e", "fixtureCard", card["serial"],
               "-e", "capture", str(capture).lower(),
               "vn.agricard.kiosk.test/androidx.test.runner.AndroidJUnitRunner"]
        result = subprocess.check_output(cmd, text=True, encoding="utf-8", errors="replace", timeout=360)
        if not re.search(r"^OK \([1-9]\d* tests?\)\s*$", result, re.MULTILINE):
            raise RuntimeError(result)
        outcome = compose("exec", "-T", "db", "psql", "-XAtq", "-U", "agricard", "-c",
                          """SELECT count(DISTINCT l.action), bool_and(NOT d.state AND d.threshold=33)
                             FROM action_logs l JOIN devices d ON d.id=l.device_id
                             WHERE l.action IN ('ON','OFF','AUTO','IRRIGATE','IRRIGATION_END') AND l.status='SUCCESS'""").strip()
        if outcome != "5|t":
            raise RuntimeError("Missing auto settings, timer acknowledgement, expiry or final OFF state: " + outcome)
        print("PASS: native kiosk UI, matching ON/OFF/AUTO/IRRIGATE receipts, timed pump OFF, Oracle PIN change and re-login, permissions, logout and idle expiry")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--device", required=True)
    parser.add_argument("--backend-image", default=None)
    parser.add_argument("--capture", action="store_true", help="Save kiosk screenshots on the emulator")
    args = parser.parse_args()
    run(args.device, args.backend_image, args.capture)
