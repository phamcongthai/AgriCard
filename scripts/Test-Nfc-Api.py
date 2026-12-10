"""Isolated API smoke test. Simulates issuer confirmation; does not test physical RF.

Run only against a disposable database. Creates one employee and changes card state.
"""

import base64
import json
import os
import sys
import urllib.error
import urllib.request
from pathlib import Path


BASE = os.environ.get("AGRI_TEST_API", "http://127.0.0.1:18180/api").rstrip("/")
ADMIN_PASSWORD = os.environ["AGRI_TEST_ADMIN_PASSWORD"]


def call(path, data=None, token=None, method=None, expect=200):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    payload = None if data is None else json.dumps(data).encode()
    req = urllib.request.Request(BASE + path, payload, headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=15) as response:
            status = response.status
            body = json.load(response)
    except urllib.error.HTTPError as error:
        status = error.code
        body = json.load(error)
    assert status == expect, (path, status, body)
    return body


def main():
    admin = call("/auth/login", {"username": "admin", "password": ADMIN_PASSWORD})["token"]
    call("/admin/users", {"username": "testnfc", "password": "TestEmployee123!",
                          "fullName": "Nguyen Van Test"}, admin)
    employee = call("/auth/login", {"username": "testnfc",
                                    "password": "TestEmployee123!"})["token"]
    photo = Path(__file__).resolve().parents[1] / "demo/portraits/nv01.jpg"
    encoded = "data:image/jpeg;base64," + base64.b64encode(photo.read_bytes()).decode()
    request = call("/employee/requests", {"fullName": "Nguyen Van Test",
                                          "dob": "2001-02-03", "cccd": "012345678901",
                                          "photo": encoded, "pin": "123456"}, employee)
    group = call("/admin/groups", token=admin)[0]["id"]
    card = call(f"/admin/requests/{request['id']}/issue", {"groupId": group}, admin)
    record = call(f"/admin/nfc/{card['id']}/begin", {}, admin)["record"]
    assert record.startswith("AGC1.") and "Nguyen" not in record
    # This endpoint represents Android's write/read-back report, not an RF test.
    call(f"/admin/nfc/{card['id']}/complete",
         {"uid": "04AABBCCDD1122", "record": record}, admin)
    inspect = call("/admin/nfc/inspect", {"record": record}, admin)
    assert inspect["cccd"] == "012345678901"
    changed = record[:-2] + ("A" if record[-2] != "A" else "B") + record[-1]
    call("/kiosk/login", {"record": changed, "pin": "123456"}, expect=401)
    for remaining in (2, 1):
        error = call("/kiosk/login", {"record": record, "pin": "000000"}, expect=401)
        assert str(remaining) in error["error"]
    kiosk = call("/kiosk/login", {"record": record, "pin": "123456"})
    call("/kiosk/pin", {"oldPin": "123456", "newPin": "654321"}, kiosk["token"])
    call("/kiosk/login", {"record": record, "pin": "123456"}, expect=401)
    call("/kiosk/login", {"record": record, "pin": "654321"})
    for expected in (401, 401, 423):
        call("/kiosk/login", {"record": record, "pin": "000000"}, expect=expected)
    call("/kiosk/login", {"record": record, "pin": "654321"}, expect=400)
    call(f"/admin/cards/{card['id']}/status", {"status": "REVOKED"}, admin)
    call("/kiosk/login", {"record": record, "pin": "654321"}, expect=400)
    print("PASS: request, encrypted record, tamper rejection, issue, inspect, PIN change/block, revoke")


if __name__ == "__main__":
    try:
        main()
    except Exception as exc:
        print(f"FAIL: {exc}", file=sys.stderr)
        raise
