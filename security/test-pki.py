"""Check fresh/renewed local demo PKI without touching the live environment."""
import json
import os
import subprocess
import sys
import tempfile
from pathlib import Path
from cryptography import x509
from cryptography.x509.verification import PolicyBuilder, Store

ROOT=Path(__file__).resolve().parents[1]
with tempfile.TemporaryDirectory(prefix="pki-test-",dir=ROOT/"data") as directory:
    target=Path(directory).resolve()
    assert target.parent==(ROOT/"data").resolve()
    environment=dict(os.environ,AGRI_PKI_DIR=str(target))
    def generate(*arguments):
        return subprocess.run([sys.executable,str(ROOT/"security/generate-secrets.py"),*arguments],env=environment,capture_output=True,text=True)
    first=generate();assert first.returncode==0,first.stderr
    ca=x509.load_pem_x509_certificate((target/"ca.crt").read_bytes())
    server=x509.load_pem_x509_certificate((target/"web/web.crt").read_bytes())
    PolicyBuilder().store(Store([ca])).build_server_verifier(x509.DNSName("localhost")).verify(server,[])
    assert ca.extensions.get_extension_for_class(x509.KeyUsage).value.key_cert_sign
    saved_env=(target/"security.env").read_bytes()
    saved_devices=(target/"backend/devices.json").read_bytes()
    saved_key=(target/"devices/1/client.key").read_bytes()
    assert generate().returncode!=0 # do not overwrite existing identities silently
    renewed=generate("--renew-certificates");assert renewed.returncode==0,renewed.stderr
    assert (target/"security.env").read_bytes()==saved_env
    assert (target/"backend/devices.json").read_bytes()==saved_devices
    assert (target/"devices/1/client.key").read_bytes()==saved_key
    result=dict(status="PASS",checks=["Fresh PKI passes strict X.509 server validation","Existing identities cannot be overwritten accidentally","Certificate renewal preserves database/master/device secrets and device private keys"])
    (ROOT/"test-results/security-pki.json").write_text(json.dumps(result,indent=2))
    print("PASS",*result['checks'],sep="\n")
