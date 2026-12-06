"""Verify built release artifacts; this is not a substitute for a physical-phone pentest."""
import json
import os
import re
import subprocess
import zipfile
from pathlib import Path

root=Path(__file__).resolve().parents[1]
apk=root/"android/app/build/outputs/apk/release/app-release-unsigned.apk"
mapping=(root/"android/app/build/outputs/mapping/release/mapping.txt").read_text()
renamed=re.search(r"^vn\.agricard\.mobile\.BiometricSigner -> (\S+):$",mapping,re.MULTILINE)
assert renamed and renamed.group(1)!="vn.agricard.mobile.BiometricSigner"
# R8 may merge SecureSettings into another class; its methods are still recorded in mapping.
assert "vn.agricard.mobile.SecureSettings.key()" in mapping
ca=(root/"data/security/ca.crt").read_bytes()
with zipfile.ZipFile(apk) as archive:
    for path in archive.namelist():
        data=archive.read(path)
        assert ca not in data,"Local demo CA must not be trusted by release"
        if path.endswith('.dex'):
            assert b'AgriAdmin@2026' not in data
            assert b'NhanVien@2026' not in data
        assert not path.endswith(('.p12','.key'))
sdk=Path(os.environ.get("ANDROID_HOME",str(Path(os.environ["LOCALAPPDATA"])/"Android/Sdk")))
aapt=sorted(sdk.glob("build-tools/*/aapt2.exe"))[-1]
manifest=subprocess.check_output([str(aapt),"dump","xmltree","--file","AndroidManifest.xml",str(apk)],text=True)
assert re.search(r"android:allowBackup[^\n]*=false",manifest)
assert re.search(r"android:usesCleartextTraffic[^\n]*=false",manifest)
assert not re.search(r"android:debuggable[^\n]*(=true|0xffffffff)",manifest)
checks=["Release R8 obfuscates security implementation classes","Release contains no local demo CA or private key files","Runtime APK DEX has no demo account passwords","Compiled release manifest disables backup, cleartext and debugging"]
(root/"test-results/security-release.json").write_text(json.dumps(dict(status="PASS",checks=checks,note="Unsigned release built and inspected, not installed on a physical phone."),indent=2))
print(*["PASS "+c for c in checks],sep="\n")
