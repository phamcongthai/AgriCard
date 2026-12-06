"""Generate LOCAL demo PKI and per-device secrets. Never commits private material."""
import datetime as dt
import ipaddress
import json
import os
import secrets
import sys
from pathlib import Path
from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.hazmat.primitives.serialization import pkcs12
from cryptography.x509.oid import NameOID, ExtendedKeyUsageOID

root = Path(__file__).resolve().parents[1]
out = Path(os.environ.get("AGRI_PKI_DIR", str(root / "data" / "security")))
renew = "--renew-certificates" in sys.argv
if (out / "security.env").exists() and not renew:
    raise SystemExit("Existing security environment preserved. Do not regenerate PKI/keys over existing data.")
out.mkdir(parents=True, exist_ok=True)
now = dt.datetime.now(dt.timezone.utc)
def key():
    return rsa.generate_private_key(public_exponent=65537, key_size=2048)
def name(cn):
    return x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, cn)])
existing_env = dict(line.split("=",1) for line in (out/"security.env").read_text().splitlines()) if renew else {}
password = existing_env["AGRI_TLS_PASSWORD"] if renew else secrets.token_hex(24)
ca_key = serialization.load_pem_private_key((out/"offline-ca.key").read_bytes(),password.encode()) if renew else key()
ca = (x509.CertificateBuilder().subject_name(name("AgriCard local demo CA")).issuer_name(name("AgriCard local demo CA"))
      .public_key(ca_key.public_key()).serial_number(x509.random_serial_number())
      .not_valid_before(now-dt.timedelta(minutes=5)).not_valid_after(now+dt.timedelta(days=365))
      .add_extension(x509.BasicConstraints(ca=True,path_length=0),True)
      .add_extension(x509.SubjectKeyIdentifier.from_public_key(ca_key.public_key()),False)
      .add_extension(x509.AuthorityKeyIdentifier.from_issuer_public_key(ca_key.public_key()),False)
      .add_extension(x509.KeyUsage(False,False,False,False,False,True,True,False,False),True)
      .sign(ca_key,hashes.SHA256()))
def write(path, content):
    path.parent.mkdir(parents=True,exist_ok=True)
    path.write_bytes(content)
def issue(cn, target, server=False, hosts=()):
    private = serialization.load_pem_private_key(target.with_suffix(".key").read_bytes(),None) if renew else key()
    builder=(x509.CertificateBuilder().subject_name(name(cn)).issuer_name(ca.subject)
             .public_key(private.public_key()).serial_number(x509.random_serial_number())
             .not_valid_before(now-dt.timedelta(minutes=5)).not_valid_after(now+dt.timedelta(days=180))
             .add_extension(x509.BasicConstraints(ca=False,path_length=None),True)
             .add_extension(x509.SubjectKeyIdentifier.from_public_key(private.public_key()),False)
             .add_extension(x509.AuthorityKeyIdentifier.from_issuer_public_key(ca_key.public_key()),False)
             .add_extension(x509.KeyUsage(True,False,server,False,False,False,False,False,False),True)
             .add_extension(x509.ExtendedKeyUsage([ExtendedKeyUsageOID.SERVER_AUTH if server else ExtendedKeyUsageOID.CLIENT_AUTH]),False))
    if hosts:
        sans=[]
        for host in hosts:
            try: sans.append(x509.IPAddress(ipaddress.ip_address(host)))
            except ValueError: sans.append(x509.DNSName(host))
        builder=builder.add_extension(x509.SubjectAlternativeName(sans),False)
    cert=builder.sign(ca_key,hashes.SHA256())
    write(target.with_suffix(".crt"),cert.public_bytes(serialization.Encoding.PEM))
    write(target.with_suffix(".key"),private.private_bytes(serialization.Encoding.PEM,serialization.PrivateFormat.PKCS8,serialization.NoEncryption()))
    write(target.parent/"ca.crt",ca.public_bytes(serialization.Encoding.PEM))
    return private,cert
issue("broker",out/"broker"/"broker",True,["broker","localhost","127.0.0.1"])
issue("localhost",out/"web"/"web",True,["localhost","127.0.0.1","10.0.2.2"])
bk,bc=issue("backend",out/"backend"/"client")
write(out/"backend"/"client.p12",pkcs12.serialize_key_and_certificates(b"backend",bk,bc,[ca],serialization.BestAvailableEncryption(password.encode())))
write(out/"backend"/"trust.p12",pkcs12.serialize_key_and_certificates(None,None,None,[ca],serialization.BestAvailableEncryption(password.encode())))
devices={}
for did in range(1,7):
    data=json.loads((out/"devices"/str(did)/"device.json").read_text()) if renew else dict(key=secrets.token_hex(32),area=(did+1)//2,type="PUMP" if did%2 else "LIGHT")
    devices[str(did)]=data
    issue(str(did),out/"devices"/str(did)/"client")
    write(out/"devices"/str(did)/"device.json",json.dumps(data).encode())
write(out/"backend"/"devices.json",json.dumps(devices).encode())
write(out/"ca.crt",ca.public_bytes(serialization.Encoding.PEM))
# CA key is only needed to enroll real devices / renew certificates, never mounted in a service.
write(out/"offline-ca.key",ca_key.private_bytes(serialization.Encoding.PEM,serialization.PrivateFormat.PKCS8,serialization.BestAvailableEncryption(password.encode())))
if not renew:
    write(out/"security.env",("DB_PASSWORD="+secrets.token_hex(24)+"\nAGRI_MASTER_KEY="+secrets.token_hex(32)
        +"\nAGRI_TLS_PASSWORD="+password+"\n").encode())
print("Generated local demo PKI and six separate device identities under data/security. No real hardware configured.")
