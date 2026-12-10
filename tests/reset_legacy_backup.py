"""Check the reset backup at DELETE time and use the surviving v2 card after restart."""
import argparse
import base64
from hashlib import sha256
import json
import os
import shutil
import subprocess
from urllib.request import Request, urlopen

import card_crypto_apdu as oracle
from card_test_stack import ROOT, disposable_stack

PORT = 19089
LEGACY_COMMIT = "889913ddbd48a89d257d41ee233de2a2afd60bfb"
PS = ["powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass"]
CARD_ROWS = """
    SELECT c.crypto_version, c.status, r.status, md5(row(c.*,r.*)::text)
    FROM cards c JOIN card_requests r ON r.id=c.request_id ORDER BY c.crypto_version
"""


def install_v1(work, aid, profile, jpeg):
    # Build the original main applet and worker with the current Simulator's SCP03 settings.
    legacy = work / "legacy"
    for name in ("card/applet.conf", "card/src/vn/agricard/card/EmployeeApplet.java", "bridge/CardWorker.java"):
        path = legacy / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(subprocess.check_output(["git", "show", f"{LEGACY_COMMIT}:{name}"], cwd=ROOT))
    (legacy / "scripts").mkdir()
    shutil.copy(ROOT / "scripts/Build-Card.ps1", legacy / "scripts")
    (legacy / "config").mkdir()
    shutil.copy(oracle.scp03_config(), legacy / "config/oracle-client.properties")
    oracle.run([*PS, "-File", legacy / "scripts/Build-Card.ps1"], env=dict(os.environ, SMARTCARD_HOME=str(oracle.TOOLS)))
    result = oracle.worker(legacy, PORT, "PROVISION", aid, profile.encode("ascii").hex(), jpeg.hex())
    assert result[1:] == [profile.encode("ascii").hex(), jpeg.hex()]


def exercise(work, compose, offline_card):
    def sql(statement, database="agricard"):
        return compose("exec", "-T", "db", "psql", "-XAtq", "-v", "ON_ERROR_STOP=1",
                       "-U", "agricard", "-d", database, "-f", "-", input=statement).strip()

    def api(path, token=None, body=None):
        headers = {"Content-Type": "application/json"}
        if token:
            headers["Authorization"] = "Bearer " + token
        req = Request(f"http://{address}/api/{path}", headers=headers,
                      data=None if body is None else json.dumps(body).encode())
        with urlopen(req, timeout=60) as response:
            return json.load(response)

    def login(user, password):
        return api("auth/login", body={"username": user, "password": password})["token"]

    address = compose("port", "backend", "8180").strip()
    assert sql("SELECT count(*) FROM cards") == "0"
    admin = login("admin", "AgriAdmin@2026")
    jpeg = (ROOT / "demo/portraits/nv01.jpg").read_bytes()
    photo = "data:image/jpeg;base64," + base64.b64encode(jpeg).decode()
    form = dict(fullName="Legacy Test", dob="2000-01-01", cccd="000000000002", photo=photo, pin="123456")
    legacy_user = login("nv02", "NhanVien@2026")
    legacy_id = int(api("employee/requests", legacy_user, form)["id"])
    uid = int(api("me", legacy_user)["id"])
    aid = "F0414752490102030405"
    legacy_profile = f"TEST-V1|{uid}|Legacy Test|2000-01-01|000000000002"
    install_v1(work, aid, legacy_profile, jpeg)
    sql(f"""INSERT INTO cards(user_id,request_id,serial,aid,status,profile_ascii,photo,pin_cipher)
            SELECT user_id,id,'TEST-V1','{aid}','ACTIVE','{legacy_profile}',photo,pin_cipher
            FROM card_requests WHERE id={legacy_id};
            UPDATE card_requests SET status='ISSUED' WHERE id={legacy_id};""")
    form.update(fullName="Modern Test", cccd="000000000001")
    request = api("employee/requests", login("nv01", "NhanVien@2026"), form)
    issued = api(f"admin/requests/{request['id']}/issue", admin, {"groupId": 1})
    modern = f"admin/cards/{issued['id']}"
    before_read = api(modern + "/read", admin, {})
    before = sql(CARD_ROWS).splitlines()
    assert len(before) == 2 and before[0].startswith("1|ACTIVE|ISSUED|") and before[1].startswith("2|ACTIVE|ISSUED|")
    print("PASS mixed EEPROM: legacy CAP provision/readback and v2 API issuance", flush=True)

    compose("stop", "backend")
    db = compose("ps", "-q", "db").strip()
    backups = work / "backups"
    image = work / "test.eeprom"

    def reset(source, *, all_cards=False):
        return subprocess.run([*PS, "-Command", """
          $ErrorActionPreference='Stop'
          . ./scripts/LegacyCardBackup.ps1
          Invoke-LegacyCardDataReset -DbContainer $env:RESET_TEST_DB -Eeprom $env:RESET_TEST_IMAGE -BackupRoot $env:RESET_TEST_BACKUPS -AllCards:($env:RESET_TEST_ALL -eq '1')
        """], cwd=ROOT, env=dict(os.environ, RESET_TEST_DB=db, RESET_TEST_IMAGE=str(source),
                                RESET_TEST_BACKUPS=str(backups), RESET_TEST_ALL=str(int(all_cards))),
                              capture_output=True, text=True, timeout=90)

    with offline_card():
        digest = sha256(image.read_bytes()).hexdigest()
        missing = reset(work / "missing.eeprom")
        assert missing.returncode != 0 and "Missing EEPROM" in missing.stderr, missing.stderr
        assert sql(CARD_ROWS).splitlines() == before
        assert all(folder.suffix == ".partial" for folder in backups.iterdir())
        print("PASS missing EEPROM stops reset with both card/request rows intact", flush=True)

        # The DB observes the real host backup directory through a read-only bind mount.
        sql(f"""CREATE TABLE reset_observations (backup text);
            CREATE FUNCTION require_backup() RETURNS trigger LANGUAGE plpgsql AS $$
            DECLARE dir text;
            BEGIN
              SELECT '/reset-evidence/' || name INTO STRICT dir
                FROM pg_ls_dir('/reset-evidence') AS d(name) WHERE name NOT LIKE '%.partial'
                ORDER BY name DESC LIMIT 1;
              IF pg_read_binary_file(dir || '/database.dump',0,5) <> convert_to('PGDMP','UTF8')
                 OR encode(sha256(pg_read_binary_file(dir || '/legacy-cards.eeprom')),'hex') <> '{digest}'
              THEN RAISE EXCEPTION 'Backup incomplete at DELETE'; END IF;
              INSERT INTO reset_observations VALUES (dir);
              RETURN OLD;
            END $$;
            CREATE TRIGGER require_backup BEFORE DELETE ON cards FOR EACH ROW EXECUTE FUNCTION require_backup();""")
        result = reset(image)
        assert result.returncode == 0, result.stderr
        [observed] = sql("SELECT backup FROM reset_observations").splitlines()
        archived = backups / observed.rsplit("/", 1)[1] / "legacy-cards.eeprom"
        assert sha256(archived.read_bytes()).hexdigest() == sha256(image.read_bytes()).hexdigest() == digest
        compose("exec", "-T", "db", "createdb", "-U", "agricard", "restored")
        compose("exec", "-T", "db", "pg_restore", "--exit-on-error", "-U", "agricard", "-d", "restored",
                observed + "/database.dump")
        assert sql(CARD_ROWS, "restored").splitlines() == before
        assert sql(CARD_ROWS) == before[1]
        assert sql(f"SELECT status FROM card_requests WHERE id={legacy_id}") == "REVOKED"
        print("PASS both backups present before DELETE; dump restores both cards; mixed EEPROM byte-identical", flush=True)

    compose("start", "--wait", "--wait-timeout", "90", "backend")
    address = compose("port", "backend", "8180").strip()
    admin = login("admin", "AgriAdmin@2026")
    read = api(modern + "/read", admin, {})
    assert read == before_read and read["photo"] == photo
    assert api(modern + "/crypto", admin, {})["rsaVerified"] is True
    kiosk = api("kiosk/login", body={"cardId": issued["id"], "pin": "123456"})
    assert kiosk["serial"] == issued["serial"] and api("kiosk/areas", kiosk["token"])
    print("PASS restarted v2 ACTIVE/ISSUED: same APDU profile/JPEG, verified RSA, kiosk PIN and areas", flush=True)

    # Check the existing full-reset behavior on a separate copy of this disposable image.
    compose("stop", "backend")
    with offline_card():
        full_image = work / "full-reset.eeprom"
        shutil.copyfile(image, full_image)
        existing = set(backups.iterdir())
        sql("DROP TRIGGER require_backup ON cards")
        result = reset(full_image, all_cards=True)
        assert result.returncode == 0, result.stderr
        [full_backup] = set(backups.iterdir()) - existing
        assert (full_backup / "legacy-cards.eeprom").read_bytes() == image.read_bytes()
        assert not full_image.exists() and sql("SELECT count(*) FROM cards") == "0"
        print("PASS explicit full reset archives the EEPROM and removes its working copy", flush=True)


if __name__ == "__main__":
    if not __debug__:
        raise SystemExit("Run without -O to enable assertions")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--image", help="use an existing current backend image")
    with disposable_stack(parser.parse_args().image, PORT, [("backups", "/reset-evidence")]) as stack:
        exercise(*stack)
