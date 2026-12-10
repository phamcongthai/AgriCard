"""Isolated PostgreSQL, backend and Oracle Simulator for card integration tests."""
from contextlib import contextmanager
import json
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import tempfile
from uuid import uuid4

import card_crypto_apdu as oracle

ROOT = oracle.ROOT


@contextmanager
def disposable_stack(image, port, db_mounts=()):
    project = "agricard-card-test-" + uuid4().hex[:12]
    (ROOT / "data").mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="card-test-", dir=ROOT / "data") as directory:
        work = Path(directory)
        for name in ("scripts", "bridge"):
            (work / name).mkdir()
        shutil.copytree(ROOT / "card", work / "card", ignore=shutil.ignore_patterns("build"))
        shutil.copy(ROOT / "scripts/Build-Card.ps1", work / "scripts")
        shutil.copy(ROOT / "bridge/CardWorker.java", work / "bridge")
        env = dict(os.environ, SMARTCARD_HOME=str(oracle.TOOLS),
                   ORACLE_CLIENT_PROPERTIES=oracle.scp03_config().as_posix(),
                   ORACLE_SIMULATOR_DIR=oracle.SIM.as_posix(), DB_PASSWORD=secrets.token_hex(24),
                   AGRI_MASTER_KEY=secrets.token_hex(32), ADMIN_PASSWORD="AgriAdmin@2026")
        oracle.run(["powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File",
                    work / "scripts/Build-Card.ps1"], env=env)
        backend = {"restart": "no", "ports": ["127.0.0.1::8180"],
                   "environment": {"AGRI_SIMULATOR_PORT": str(port)},
                   "volumes": [{"type": "bind", "source": (work / "card/build/cap").as_posix(),
                                "target": "/app/card/build/cap", "read_only": True}]}
        if image:
            backend["image"] = image
        volumes = [{"type": "tmpfs", "target": "/var/lib/postgresql/data"}]
        for relative, target in db_mounts:
            source = work / relative
            source.mkdir()
            volumes.append({"type": "bind", "source": source.as_posix(), "target": target, "read_only": True})
        overlay = work / "compose.json"
        overlay.write_text(json.dumps({"services": {"backend": backend, "db": {"restart": "no",
            "volumes": volumes}}}), encoding="utf-8")

        def compose(*args, **kwargs):
            result = subprocess.run(["docker", "compose", "-p", project, "-f", ROOT / "compose.yaml",
                                     "-f", ROOT / "compose.card.yaml", "-f", overlay, *args],
                                    cwd=ROOT, env=env, text=True, capture_output=True, timeout=600, **kwargs)
            if result.returncode:
                raise RuntimeError(f"Test compose {args[0]} failed: {result.stderr[-1500:]}")
            return result.stdout

        sim, log = oracle.start(work, port)

        @contextmanager
        def offline_card():
            nonlocal sim, log
            oracle.stop(sim, log)
            try:
                yield
            finally:
                sim, log = oracle.start(work, port, restore=True)

        try:
            compose("up", "-d", "--no-build" if image else "--build", "--wait", "--wait-timeout", "90", "backend")
            yield work, compose, offline_card
        finally:
            try:
                cleanup = ["down", "--timeout", "1", "--volumes"]
                if not image:
                    cleanup.extend(["--rmi", "local"])
                compose(*cleanup)
            finally:
                oracle.stop(sim, log)
