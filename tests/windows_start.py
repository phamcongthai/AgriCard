"""Integration checks for Start.cmd's Windows PowerShell launcher. See TESTING.md."""
import argparse
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import socket
import subprocess
import tempfile
from urllib.request import urlopen

ROOT = Path(__file__).resolve().parents[1]
JAR = Path("backend/target/agricard-1.0.0.jar")
PS = ["powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass"]


def run(args, env=None, check=True):
    # Windows services started by pg_ctl can inherit stdout after the launcher exits.
    # A regular file lets the caller read the launcher output without waiting for pipe EOF.
    with tempfile.TemporaryFile(mode="w+b") as output:
        result = subprocess.run(args, env=env, stdin=subprocess.DEVNULL, stdout=output,
                                stderr=subprocess.STDOUT, timeout=120)
        output.seek(0)
        result.stdout = output.read().decode(errors="replace")
    if check and result.returncode:
        raise RuntimeError(result.stdout)
    return result


def launcher(root):
    scripts = root / "scripts"
    scripts.mkdir(parents=True)
    return shutil.copy2(ROOT / "scripts/Start.ps1", scripts)


def expect_conflict(script, owner_pattern):
    result = run([*PS, "-File", script], check=False)
    message = result.stdout.lower()
    owners = message.partition("port 8180 conflict:")[2].partition(". expected")[0]
    if (result.returncode == 0 or not re.search(owner_pattern + r"\s+\(pid \d+\)", owners)
            or "agricard ready:" in message):
        raise AssertionError("Expected an ownership conflict, got: " + result.stdout)


def docker_conflict(root):
    published = run(["docker", "ps", "--format", "{{.Ports}}"]).stdout
    if ":8180->" not in published:
        raise RuntimeError("This check needs a Docker container publishing host port 8180")
    with urlopen("http://127.0.0.1:8180/api/health", timeout=3) as response:
        assert json.load(response)["status"] == "UP"
    expect_conflict(launcher(root), r"(?:com\.docker\.backend\.exe|wslrelay\.exe|docker-proxy\.exe|system)")
    assert not (root / "data").exists() and not (root / "logs").exists()
    print("PASS healthy Docker on 8180: launcher reports a conflict before Windows setup")


def windows_ready(root, pg, sdk):
    for port in (8180, 9085, 55432):
        with socket.socket() as probe:
            probe.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
            probe.bind(("0.0.0.0", port))
    if not (ROOT / JAR).is_file():
        raise RuntimeError("Package the backend JAR first (mvn -f backend/pom.xml package)")
    script = launcher(root)
    stop = shutil.copy2(ROOT / "scripts/Stop.ps1", root / "scripts")
    (root / JAR.parent).mkdir(parents=True)
    shutil.copy2(ROOT / JAR, root / JAR)
    data = root / "data"
    data.mkdir()
    (root / "tools").mkdir()
    password = secrets.token_hex(24)
    (data / "config.json").write_text(json.dumps({
        "smartcardHome": str(sdk), "dbPassword": password, "masterKey": secrets.token_hex(32),
        "adminPassword": secrets.token_hex(16),
    }), encoding="utf-8")
    # Link only the installed binaries. The cluster, logs and EEPROM are private to this test.
    link = root / "tools/pgsql"
    env = dict(os.environ, TEST_PG_BINARIES=str(pg), TEST_PG_LINK=str(link), PGPASSWORD=password,
               AGRI_DB_URL="jdbc:postgresql://127.0.0.1:55432/agricard", AGRI_PORT="8180",
               AGRI_SIMULATOR_HOST="127.0.0.1", AGRI_SIMULATOR_PORT="9085")
    run([*PS, "-Command", "$ErrorActionPreference='Stop'; New-Item -ItemType Junction "
         "-Path $env:TEST_PG_LINK -Target $env:TEST_PG_BINARIES | Out-Null"], env)
    pid_file = data / "backend.pid"
    backend_id = None
    try:
        pwfile = data / "init-password"
        pwfile.write_text(password, encoding="ascii")
        run([pg / "bin/initdb.exe", "-D", data / "postgres", "-U", "agricard",
             f"--pwfile={pwfile}", "-A", "scram-sha-256", "-E", "UTF8", "--locale=C"], env)
        pwfile.unlink()
        ctl = [pg / "bin/pg_ctl.exe", "-D", data / "postgres", "-w"]
        run([*ctl, "-l", root / "init.log", "-o", "-p 55432 -h 127.0.0.1", "start"], env)
        run([pg / "bin/createdb.exe", "-h", "127.0.0.1", "-p", "55432", "-U", "agricard", "agricard"], env)
        run([*ctl, "-m", "fast", "stop"], env)

        first = run([*PS, "-File", script], env)
        backend_id = int(pid_file.read_text().strip())
        ready = f"AgriCard ready: http://localhost:8180 (Windows backend PID {backend_id})"
        assert ready in first.stdout, first.stdout
        with urlopen("http://127.0.0.1:8180/api/health", timeout=3) as response:
            assert json.load(response)["status"] == "UP"
        print("PASS cold Windows start: repository JAR is listening and its database is healthy")

        pid_file.write_text(str(os.getpid()), encoding="ascii")
        repeat = run([*PS, "-File", script], env)
        assert ready in repeat.stdout and int(pid_file.read_text().strip()) == backend_id, repeat.stdout
        print("PASS running Windows backend: same PID is ready and stale PID file is repaired")

        other = root / "another checkout"
        other_script = launcher(other)
        (other / "data").mkdir()
        (other / "data/backend.pid").write_text(str(backend_id), encoding="ascii")
        expect_conflict(other_script, r"java\.exe")
        print("PASS another checkout: healthy Java backend rejected even with a matching PID file")
    finally:
        if backend_id:
            pid_file.write_text(str(backend_id), encoding="ascii")
        try:
            run([*PS, "-File", stop], env, check=False)
        finally:
            link.rmdir()  # remove the junction itself, never recurse into the installed binaries


if __name__ == "__main__":
    if not __debug__:
        raise SystemExit("Run without -O to enable assertions")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("case", choices=("docker", "windows"))
    parser.add_argument("--postgres-home", type=Path, default=ROOT / "tools/pgsql")
    parser.add_argument("--smartcard-home", type=Path, default=os.environ.get("SMARTCARD_HOME") or
                        (ROOT / "tools/SmartCard" if (ROOT / "tools/SmartCard").is_dir() else Path("D:/SmartCard")))
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(prefix="AgriCard start test ") as sandbox:
        if args.case == "docker":
            docker_conflict(Path(sandbox))
        else:
            windows_ready(Path(sandbox), args.postgres_home.resolve(), args.smartcard_home.resolve())
