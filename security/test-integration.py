"""Real HTTPS/API/MQTT/Oracle integration. Uses isolated security stack and demo fixtures only."""
import base64
import json
import ssl
import subprocess
import time
import urllib.request
import urllib.error
import uuid
from pathlib import Path
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives import hashes, serialization

ROOT=Path(__file__).resolve().parents[1]
BASE="https://localhost:8443/api"
TLS=ssl.create_default_context(cafile=str(ROOT/"data/security/ca.crt"))
results=[]
def check(name,condition):
    if not condition: raise AssertionError(name)
    results.append(name); print("PASS",name,flush=True)
def api(path,body=None,token="",method=None,expected=200):
    headers={"Content-Type":"application/json"}
    if token: headers["Authorization"]="Bearer "+token
    request=urllib.request.Request(BASE+path,None if body is None else json.dumps(body).encode(),headers,method=method)
    try:
        with urllib.request.urlopen(request,context=TLS,timeout=70) as response:
            status=response.status; data=json.load(response)
    except urllib.error.HTTPError as error:
        status=error.code;raw=error.read().decode()
        try:data=json.loads(raw)
        except ValueError:data={"error":raw[:150]}
    if status!=expected: raise AssertionError(f"{path}: expected {expected}, got {status}: {data}")
    return data
def sign(private,payload):
    return base64.b64encode(private.sign(payload.encode(),ec.ECDSA(hashes.SHA256()))).decode()
def command(token,private,body,expected=200):
    body=dict(body,deviceId=1,requestId=str(uuid.uuid4()))
    challenge=api("/security/challenge",body,token)
    body.update(challengeId=challenge["challengeId"],signature=sign(private,challenge["payload"]))
    response=api("/employee/devices/1/command",body,token,expected=expected)
    return body,response

def main():
    check("HTTPS trusted local CA",api("/health")["status"]=="UP")
    try: urllib.request.urlopen(BASE+"/health",timeout=5)
    except urllib.error.URLError: check("Unknown CA rejected by default trust store",True)
    else: raise AssertionError("Demo CA unexpectedly trusted globally")
    admin=api("/auth/login",dict(username="admin",password="AgriAdmin@2026"))["token"]
    suffix=str(int(time.time()))[-8:];username="sec_"+suffix;password="Security@2026"
    user=api("/admin/users",dict(username=username,password=password,fullName="Security Test"),admin)
    # Lookup avoids relying on whether create endpoint returns id or a status object.
    uid=next(u["id"] for u in api("/admin/users",token=admin) if u["username"]==username)
    api(f"/admin/users/{uid}",dict(active=True,groupId=1),admin,method="PUT")
    token=api("/auth/login",dict(username=username,password=password))["token"]
    key=ec.generate_private_key(ec.SECP256R1())
    public=base64.b64encode(key.public_key().public_bytes(serialization.Encoding.DER,serialization.PublicFormat.SubjectPublicKeyInfo)).decode()
    enrollment=dict(password="wrong",publicKey=public,signature=sign(key,f"AGRICARD-ENROLL-1|{uid}"))
    api("/security/enroll",enrollment,token,expected=401);check("Enrollment requires password confirmation",True)
    enrollment["password"]=password;api("/security/enroll",enrollment,token)
    check("EC public-key enrollment and proof of possession",True)
    api("/security/challenge",dict(deviceId=5,action="ON"),token,expected=403)
    check("Server rejects area outside permission group",True)
    api("/employee/devices/1/command",dict(action="ON",requestId=str(uuid.uuid4())),token,expected=403)
    check("Login token alone cannot control actuator",True)
    body,response=command(token,key,dict(action="ON"))
    for _ in range(20):
        log=next(x for x in api("/admin/logs",token=admin) if x["id"]==response["id"])
        if log["status"]!="SENT":break
        time.sleep(1)
    check("Signed Android-style command gets authenticated MQTT ACK",log["status"]=="SUCCESS")
    _,timed=command(token,key,dict(action="IRRIGATE",duration=2))
    time.sleep(5)
    timed_log=next(x for x in api("/admin/logs",token=admin) if x['id']==timed['id'])
    pump=next(d for a in api("/admin/areas",token=admin) for d in a['devices'] if d['id']==1)
    check("Authenticated timed irrigation acknowledged and stops automatically",timed_log['status']=='SUCCESS' and not pump['state'])
    api("/employee/devices/1/command",body,token,expected=403)
    check("Reusing consumed biometric challenge rejected",True)
    fresh=dict(action="OFF",deviceId=1,requestId=str(uuid.uuid4()))
    challenge=api("/security/challenge",fresh,token)
    fresh.update(challengeId=challenge["challengeId"],signature=sign(key,challenge["payload"]),action="ON")
    api("/employee/devices/1/command",fresh,token,expected=403)
    check("Changing action after signature rejected",True)
    subprocess.run(["docker","exec","agricard-security-db-1","psql","-U","agricard","-c",
        "UPDATE security_challenges SET expires_at=now()-interval '1 second' WHERE id='"+challenge["challengeId"]+"'"],check=True,capture_output=True)
    fresh["action"]="OFF";api("/employee/devices/1/command",fresh,token,expected=403)
    check("Expired challenge rejected",True)
    # Real card issue, readback and challenge-response on Oracle Simulator.
    photo="data:image/jpeg;base64,"+base64.b64encode((ROOT/"demo/portraits/nv01.jpg").read_bytes()).decode()
    request=api("/employee/requests",dict(fullName="Security Test",dob="2000-01-01",cccd="8765"+suffix,photo=photo,pin="123456"),token)
    card=api(f"/admin/requests/{request['id']}/issue",dict(groupId=1),admin)
    read=api(f"/admin/cards/{card['id']}/read",{},admin)
    check("JPEG readback from secure Oracle applet",read["photo"]==photo)
    api("/kiosk/login",dict(cardId=card["id"],pin="999999"),expected=401)
    kiosk=api("/kiosk/login",dict(cardId=card["id"],pin="123456"))
    check("Virtual card PIN plus random cryptographic challenge succeeds",bool(kiosk["token"]))
    b=dict(action="OFF",requestId=str(uuid.uuid4()))
    api("/kiosk/devices/1/command",b,kiosk["token"])
    api("/kiosk/devices/1/command",b,kiosk["token"],expected=409)
    check("Kiosk duplicate command nonce rejected",True)
    api("/kiosk/login",dict(cardId=card["id"],pin="999999"),expected=401)
    api("/kiosk/login",dict(cardId=card["id"],pin="999999"),expected=401)
    api("/kiosk/login",dict(cardId=card["id"],pin="999999"),expected=423)
    check("Secure applet blocks PIN on third consecutive failure",True)
    api("/kiosk/areas",token=kiosk["token"],expected=401)
    check("PIN-blocked card invalidates existing kiosk session",True)
    api("/auth/logout",{},token)
    api("/employee/overview",token=token,expected=401)
    check("Logged-out session rejected",True)
    output=ROOT/"test-results/security-integration.json"
    output.write_text(json.dumps(dict(status="PASS",time=time.strftime("%Y-%m-%dT%H:%M:%SZ",time.gmtime()),checks=results,
        note="Software EC key in API tests is NOT a biometric test; see Android instrumentation separately."),indent=2),encoding="utf-8")

if __name__=="__main__":main()
