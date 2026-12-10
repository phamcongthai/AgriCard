"""Oracle APDU tests on two disposable simulators with separate EEPROMs."""
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import re
import shutil
import socket
import subprocess
import tempfile
import time

ROOT = Path(__file__).resolve().parents[1]
if os.environ.get("SMARTCARD_HOME"):
    TOOLS = Path(os.environ["SMARTCARD_HOME"]).resolve()
elif Path("D:/SmartCard/tools/oracle-javacard-26.0/runtime/bin/jcsw.exe").is_file():
    TOOLS = Path("D:/SmartCard")
else:
    TOOLS = ROOT / "tools/SmartCard"
JAVA = TOOLS / "tools/jdk-25.0.5+8/bin/java.exe"
SIM = TOOLS / "tools/oracle-javacard-26.0"
MODULES = os.pathsep.join(str(SIM / f"client/{p}") for p in ("AMService", "COMService"))
JARS = os.pathsep.join(str(SIM / f"client/{p}") for p in ("AMService/amservice.jar", "COMService/socketprovider.jar"))
RESULTS = []

def passed(name):
    RESULTS.append({"name": name, "status": "PASS"})
    print("PASS", name, flush=True)

def run(command, **kwargs):
    p = subprocess.run([str(x) for x in command], capture_output=True, text=True, timeout=120, **kwargs)
    if p.returncode:
        raise RuntimeError(f"Command failed: {command[0]}\n{p.stderr[-1500:]}")
    return p.stdout

def worker(work, port, operation, aid, extra="", photo="", public=""):
    env = dict(os.environ, AGRI_SIMULATOR_HOST="127.0.0.1", AGRI_SIMULATOR_PORT=str(port))
    output = run([JAVA, "--module-path", MODULES, "--add-modules", "ALL-MODULE-PATH",
                  "-cp", work / "bridge/build", "CardWorker", work, work],
                 input=f"{operation};{aid};313233343536;{extra};{photo};{public}\n", env=env)
    lines = [x for x in output.splitlines() if x.startswith(("OK|", "SW|", "ERROR|"))]
    if not lines or not lines[-1].startswith("OK|"):
        tail = (work / f"sim-{port}.log").read_text(errors="replace")[-1800:]
        raise AssertionError(f"Worker did not confirm success: {operation} {aid}; {lines[-1:]}; {tail}")
    return lines[-1].split("|")

def start(work, port, restore=False):
    # Bind check before launch; never connect a test to somebody else's listener.
    with socket.socket() as s:
        s.bind(("127.0.0.1", port))
    log = open(work / f"sim-{port}.log", "ab")
    cmd = [str(SIM / "runtime/bin/jcsw.exe"), f"-p={port}", f"-o={work / 'test.eeprom'}"]
    if restore: cmd.append(f"-i={work / 'test.eeprom'}")
    p = subprocess.Popen(cmd, stdout=log, stderr=log, creationflags=subprocess.CREATE_NO_WINDOW)
    for _ in range(100):
        if p.poll() is not None: raise RuntimeError("Test simulator exited")
        try:
            with socket.create_connection(("127.0.0.1", port), timeout=.2): return p, log
        except OSError: time.sleep(.1)
    p.terminate(); p.wait(); log.close(); raise RuntimeError("Test simulator timeout")

def stop(p, log):
    p.terminate(); p.wait(timeout=15); log.close()

def scp03_config():
    # Use the same resolver as Windows Setup and Docker-Card. Return only its path.
    path = run(["powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-Command",
                "[Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)\n"
                "& ./scripts/Get-CardClientConfig.ps1 -SmartCardHome $env:SMARTCARD_HOME"],
               cwd=ROOT, env=dict(os.environ, SMARTCARD_HOME=str(TOOLS)), encoding="utf-8")
    return Path(path.strip())

def make_gcm_fixture(work):
    source = work / "card/src/vn/agricard/card/EmployeeApplet.java"
    # Only the three synthetic profiles in CardCryptoProbe append 1, 2 or 3 bytes at 400.
    # Damage the stored records after that write. The read/decrypt code and APDUs stay identical.
    faults = """
    if (type == 0x30 && offset == 400) {
      switch (n) {
        case 1: info[12] ^= 1; break;
        case 2: info[212] ^= 1; break;
        case 3:
          Util.arrayCopyNonAtomic(info, (short) 0, record, (short) 0, RECORD);
          Util.arrayCopyNonAtomic(info, RECORD, info, (short) 0, RECORD);
          Util.arrayCopyNonAtomic(record, (short) 0, info, RECORD, RECORD);
          break;
      }
    }"""
    text, count = re.subn(r"\bJCSystem\s*\.\s*commitTransaction\s*\(\s*\)\s*;",
                          lambda match: match.group() + faults, source.read_text(encoding="utf-8"))
    if count != 1:
        raise ValueError(f"Expected one record write commit in EmployeeApplet, found {count}")
    source.write_text(text, encoding="utf-8")

def suite(tamper, port, client_config):
    with tempfile.TemporaryDirectory(prefix="card-crypto-", dir=ROOT / "data") as folder:
        work = Path(folder)
        (work / "config").mkdir()
        shutil.copyfile(client_config, work / "config/oracle-client.properties")
        (work / "scripts").mkdir()
        shutil.copy(ROOT / "scripts/Build-Card.ps1", work / "scripts")
        shutil.copytree(ROOT / "card", work / "card", ignore=shutil.ignore_patterns("build"))
        (work / "bridge").mkdir()
        shutil.copy(ROOT / "bridge/CardWorker.java", work / "bridge")
        if tamper:
            make_gcm_fixture(work)
        run(["powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", work / "scripts/Build-Card.ps1"], env=dict(os.environ, SMARTCARD_HOME=str(TOOLS)))
        run([JAVA.with_name("javac.exe"), "-cp", JARS + os.pathsep + str(work / "bridge/build"),
             "-d", work / "bridge/build", ROOT / "bridge/CardCryptoProbe.java"])
        p, log = start(work, port)
        try:
            aid = "F04147524903AA0001"
            profile = b"APDU_TEST_EMPLOYEE|2000-01-01|000000000001"
            image = bytes(range(256)) * 3
            first = worker(work, port, "PROVISION", aid, profile.hex(), image.hex())
            assert bytes.fromhex(first[1]) == profile and bytes.fromhex(first[2]) == image
            passed(f"{'fixture' if tamper else 'production'} CAP actual provisioning/readback")
            raw = worker(work, port, "INSPECT", aid, public=first[3])
            assert len(bytes.fromhex(raw[3])) == 228
            assert profile not in bytes.fromhex(raw[3]) and image[:32] not in bytes.fromhex(raw[4])
            passed("actual persistent encrypted profile/photo records")
            if not tamper:
                other = worker(work, port, "PROVISION", "F04147524903AA0002", profile.hex(), image.hex())
                enrolled_keys = {first[3], other[3]}
                assert len(enrolled_keys) == 2
                passed("each applet instance has its own RSA key pair")
                for i in range(3, 17):
                    extra = worker(work, port, "PROVISION", f"F04147524903AA{i:04X}", profile.hex(), image.hex())
                    assert extra[3] not in enrolled_keys
                    enrolled_keys.add(extra[3])
                check = worker(work, port, "INSPECT", aid, public=first[3])
                assert check[1:3] == first[1:3]
                passed("16 employees provisioned with separate keys; shared crypto engines preserve first card")
                stop(p, log); p, log = start(work, port, restore=True)
                restored = worker(work, port, "INSPECT", aid, public=first[3])
                assert restored[1:3] == first[1:3] and restored[3:5] == raw[3:5]
                passed("EEPROM restart preserves ciphertext, AES key, RSA identity and plaintext readback")
            output = run([JAVA, "--module-path", MODULES, "--add-modules", "ALL-MODULE-PATH",
                          "-cp", work / "bridge/build", "CardCryptoProbe", port, aid] + (["tamper-fixture"] if tamper else []))
            for line in output.splitlines():
                if line.startswith("PASS "): passed(("fixture: " if tamper else "production: ") + line[5:])
        finally:
            stop(p, log)

if __name__ == "__main__":
    if not __debug__:
        raise SystemExit("Run without -O so the APDU assertions are enabled")
    (ROOT / "data").mkdir(exist_ok=True)
    config = scp03_config()
    suite(False, 19086, config)
    production_count = len(RESULTS)
    suite(True, 19087, config)
    fixture_count = len(RESULTS) - production_count
    if (production_count, fixture_count) != (25, 24):
        raise AssertionError(f"Incomplete APDU coverage: production={production_count}, fixture={fixture_count}")
    report = {"completedAt": datetime.now(timezone.utc).isoformat(), "production": production_count,
              "fixture": fixture_count, "checks": RESULTS, "total": len(RESULTS)}
    output = ROOT / "test-results/card-crypto-apdu.json"
    output.parent.mkdir(exist_ok=True)
    output.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(f"PASS {len(RESULTS)} APDU checks ({production_count} production, {fixture_count} fixture)")
