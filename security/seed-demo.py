"""Provision the eight existing AI-photo fixtures into the separate security card environment."""
import base64
import json
import ssl
import urllib.request
from pathlib import Path

root=Path(__file__).resolve().parents[1]
tls=ssl.create_default_context(cafile=str(root/"data/security/ca.crt"))
def api(path,body=None,token=""):
    headers={"Content-Type":"application/json"}
    if token:headers["Authorization"]="Bearer "+token
    request=urllib.request.Request("https://localhost:8443/api"+path,None if body is None else json.dumps(body).encode(),headers)
    with urllib.request.urlopen(request,context=tls,timeout=70) as response:return json.load(response)
admin=api("/auth/login",dict(username="admin",password="AgriAdmin@2026"))["token"]
report=[]
for person in json.loads((root/"demo/employees.json").read_text(encoding="utf-8-sig")):
    token=api("/auth/login",dict(username=person["username"],password="NhanVien@2026"))["token"]
    overview=api("/employee/overview",token=token)
    cards=[c for c in overview["cards"] if c['status'] in ('ACTIVE','LOCKED','PIN_BLOCKED')]
    photo="data:image/jpeg;base64,"+base64.b64encode((root/person["photo"]).read_bytes()).decode()
    if not cards:
        pending=[r for r in overview['requests'] if r['status'] in ('PENDING','FAILED')]
        request=pending[0] if pending else api("/employee/requests",dict(fullName=person['fullName'],dob=person['dob'],cccd=person['cccd'],photo=photo,pin="123456"),token)
        api(f"/admin/requests/{request['id']}/issue",dict(groupId=person['groupId']),admin)
        cards=[c for c in api("/employee/overview",token=token)['cards'] if c['status']=='ACTIVE']
    card=cards[0]
    if card['status']!='ACTIVE':raise RuntimeError("Blocked/locked card preserved; contact admin")
    read=api(f"/admin/cards/{card['id']}/read",{},admin)
    assert read['photo']==photo
    proof=api("/kiosk/login",dict(cardId=card['id'],pin="123456"))
    api("/auth/logout",{},proof['token'])
    report.append(dict(username=person['username'],status="PASS",checks=["JPEG APDU readback","PIN + card cryptographic proof"]))
    print("PASS",person['username'],"JPEG + cryptographic card proof",flush=True)
(root/"test-results/security-demo-cards.json").write_text(json.dumps(report,indent=2),encoding="utf-8")
