"""Package and restore temporary Windows installations before and after an Android build."""
import argparse
from contextlib import contextmanager
import hashlib
import json
import os
from pathlib import Path
import secrets
import shutil
import socket
import subprocess
import tempfile
from zipfile import ZipFile

from windows_start import PS, ROOT, run

APK = Path("dist/AgriCard-Employee.apk")


@contextmanager
def temporary_folder(parent, prefix):
    # Gradle intermediates can exceed MAX_PATH in the exported tree. Let Python clean up
    # using an extended path while Gradle, PostgreSQL and PowerShell receive ordinary paths.
    path = str(parent.resolve())
    extended = "\\\\?\\UNC\\" + path[2:] if path.startswith("\\\\") else "\\\\?\\" + path
    with tempfile.TemporaryDirectory(dir=extended, prefix=prefix) as folder:
        yield parent / Path(folder).name


def stop_cluster(root):
    cluster = root / "data/postgres"
    if (cluster / "postmaster.pid").exists():
        run([root / "tools/pgsql/bin/pg_ctl.exe", "-D", cluster, "-w", "-m", "fast", "stop"])


def exercise(work, postgres):
    # Prepare-Transfer and Restore use this fixed port for the native Windows cluster.
    with socket.socket() as probe:
        probe.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
        probe.bind(("0.0.0.0", 55432))

    src = work / "Windows source"
    tracked = subprocess.check_output(["git", "ls-files", "-z"], cwd=ROOT).decode().split("\0")
    for name in filter(None, tracked):
        target = src / name
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(ROOT / name, target)
    for name in ("bin", "lib", "share"):
        shutil.copytree(postgres / name, src / "tools/pgsql" / name)
    # Small stand-ins exercise the SDK and EEPROM copies without reading an installed card.
    sdk = src / "tools/SmartCard"
    for name in ("jdk-25.0.5+8", "javacard-tools-26.0", "oracle-javacard-26.0", "apache-maven-3.9.16"):
        (sdk / "tools" / name).mkdir(parents=True)
        (sdk / "tools" / name / "fixture.txt").write_text(name)
    (sdk / "config").mkdir()
    (sdk / "config/oracle-client.properties").write_text("# transfer fixture\n")
    (src / "logs").mkdir()
    data = src / "data"
    data.mkdir()
    image = secrets.token_bytes(4096)
    (data / "cards.eeprom").write_bytes(image)
    password = secrets.token_hex(24)
    (data / "config.json").write_text(json.dumps({
        "dbPassword": password, "masterKey": secrets.token_hex(32),
        "adminPassword": secrets.token_hex(16), "smartcardHome": str(sdk),
    }), encoding="utf-8")
    env = dict(os.environ, PGPASSWORD=password)
    pg = src / "tools/pgsql/bin"
    pwfile = data / "init-password"
    pwfile.write_text(password, encoding="ascii")
    try:
        run([pg / "initdb.exe", "-D", data / "postgres", "-U", "agricard", f"--pwfile={pwfile}",
             "-A", "scram-sha-256", "-E", "UTF8", "--locale=C"], env)
    finally:
        pwfile.unlink()

    psql = ["-XAt", "-v", "ON_ERROR_STOP=1", "-h", "127.0.0.1", "-p", "55432", "-U", "agricard", "-d", "agricard"]
    marker = secrets.token_hex(16)
    for with_apk in (False, True):
        if with_apk:
            subprocess.run([src / "android/gradlew.bat", ":app:assembleDebug", "--quiet", "--no-daemon"],
                           cwd=src / "android", check=True, timeout=600)
            (src / APK.parent).mkdir()
            shutil.copyfile(src / "android/app/build/outputs/apk/debug/app-debug.apk", src / APK)
        else:
            assert not (src / APK.parent).exists()

        with temporary_folder(work, "bundle-") as destination_parent:
            dest = destination_parent / "Windows transfer"
            try:
                run([pg / "pg_ctl.exe", "-D", data / "postgres", "-w", "-l", src / "logs/postgres.log",
                     "-o", "-p 55432 -h 127.0.0.1", "start"], env)
                if not with_apk:
                    run([pg / "createdb.exe", "-h", "127.0.0.1", "-p", "55432", "-U", "agricard", "agricard"], env)
                    run([pg / "psql.exe", *psql, "-f", src / "database/001-schema.sql"], env)
                    run([pg / "psql.exe", *psql, "-c", f"INSERT INTO app_users(username,password_hash,full_name,role) "
                         f"VALUES ('transfer_qa','fixture','{marker}','NV')"], env)

                run([*PS, "-File", src / "scripts/Prepare-Transfer.ps1", "-Destination", dest], env)
                assert not (data / "postgres/postmaster.pid").exists(), "Source cluster still running"
                assert (dest / "data/cards.eeprom").read_bytes() == image
                assert (dest / "data/config.json").read_bytes() == (data / "config.json").read_bytes()
                if with_apk:
                    with ZipFile(dest / APK) as apk:
                        assert {"AndroidManifest.xml", "classes.dex"} <= set(apk.namelist())
                    digest = hashlib.sha256((dest / APK).read_bytes()).hexdigest()
                    assert digest == hashlib.sha256((src / APK).read_bytes()).hexdigest()
                else:
                    assert not (dest / APK.parent).exists() and not any(dest.rglob("*.apk"))
                run([*PS, "-File", dest / "scripts/Restore-Transfer.ps1"], env)
                result = run([dest / "tools/pgsql/bin/psql.exe", *psql, "-c",
                              "SELECT full_name FROM app_users WHERE username='transfer_qa'"], env)
                assert result.stdout.strip() == marker
                print("PASS transfer with APK, SHA-256 " + digest if with_apk else "PASS transfer without dist or APK",
                      "| restored PostgreSQL row; config and EEPROM match", flush=True)
            finally:
                stop_cluster(dest)
                stop_cluster(src)


if __name__ == "__main__":
    if not __debug__:
        raise SystemExit("Run without -O to enable assertions")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--postgres-home", type=Path, default=ROOT / "tools/pgsql")
    args = parser.parse_args()
    with temporary_folder(Path(tempfile.gettempdir()), "AgriCard transfer ") as sandbox:
        exercise(sandbox, args.postgres_home.resolve())
