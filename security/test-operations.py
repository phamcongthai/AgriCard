"""Operational failure/automation/rate-limit tests on virtual devices only."""
import importlib.util
import json
import subprocess
import time
import uuid
from pathlib import Path

ROOT=Path(__file__).resolve().parents[1]
spec=importlib.util.spec_from_file_location("integration",ROOT/"security/test-integration.py")
test=importlib.util.module_from_spec(spec);spec.loader.exec_module(test)
checks=[]
def check(name,condition):
    if not condition:raise AssertionError(name)
    checks.append(name);print("PASS",name,flush=True)
def docker(*args):subprocess.run(["docker",*args],check=True,capture_output=True)
def main():
    api=test.api
    admin=api("/auth/login",dict(username="admin",password="AgriAdmin@2026"))["token"]
    card=next(c for c in api("/kiosk/cards") if c['full_name']=="Security Test")
    kiosk=api("/kiosk/login",dict(cardId=card['id'],pin="123456"))["token"]
    def send(action,**parameters):return api("/kiosk/devices/1/command",dict(action=action,requestId=str(uuid.uuid4()),**parameters),kiosk)
    def log(identifier):return next(x for x in api("/admin/logs",token=admin) if x['id']==identifier)
    def wait_ack(identifier):
        for _ in range(25):
            value=log(identifier)
            if value['status']!='SENT':return value
            time.sleep(1)
        raise AssertionError("ACK timeout test wait")
    check("OFF command acknowledged",wait_ack(send("OFF")['id'])['status']=='SUCCESS')
    docker("pause","agricard-security-device1-1")
    try:
        command=send("ON")
        check("Missing device ACK becomes FAILED",wait_ack(command['id'])['status']=='FAILED')
    finally:docker("unpause","agricard-security-device1-1")
    time.sleep(4)
    d=next(d for a in api("/admin/areas",token=admin) for d in a['devices'] if d['id']==1)
    check("Expired queued command does not start pump after resume",not d['state'])
    check("AUTO configuration acknowledged",wait_ack(send("AUTO",enabled=True,threshold=100,duration=2)['id'])['status']=='SUCCESS')
    time.sleep(4)
    d=next(d for a in api("/admin/areas",token=admin) for d in a['devices'] if d['id']==1)
    check("Device reports auto enabled",d['auto_enabled'])
    check("AUTO disable acknowledged",wait_ack(send("AUTO",enabled=False)['id'])['status']=='SUCCESS')
    docker("stop","agricard-security-device1-1")
    try:
        for _ in range(40):
            current=next(d for a in api("/admin/areas",token=admin) for d in a['devices'] if d['id']==1)
            if not current['online']:break
            time.sleep(1)
        check("Offline detector observes missing heartbeats",not current['online'])
        api("/kiosk/devices/1/command",dict(action="ON",requestId=str(uuid.uuid4())),kiosk,expected=409)
        check("Heartbeat expiry marks device offline and blocks command",True)
    finally:docker("start","agricard-security-device1-1")
    # No credentials: rate limiter must reject the burst before controller authentication work.
    limited=False
    for _ in range(20):
        try:api("/security/enroll",{},expected=401)
        except AssertionError as e:
            if 'got 429' not in str(e):raise
            limited=True;break
    check("Security endpoint burst rate limited",limited)
    (ROOT/"test-results/security-operations.json").write_text(json.dumps(dict(status="PASS",checks=checks),indent=2))
if __name__=="__main__":main()
