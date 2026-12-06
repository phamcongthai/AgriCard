"""Live broker ACL/TLS and actuator replay tests, only against local security demo."""
import base64
import json
import socket
import ssl
import subprocess
import sys
import threading
import time
import uuid
from pathlib import Path
import paho.mqtt.client as mqtt

ROOT=Path(__file__).resolve().parents[1]
sys.path.insert(0,str(ROOT/"security/device-simulator"))
from protocol import encode,decode

checks=[]
def check(name,condition):
    if not condition:raise AssertionError(name)
    checks.append(name);print("PASS",name,flush=True)
def connect(identity,received):
    base=ROOT/"data/security"/("backend" if identity=="backend" else f"devices/{identity}")
    client=mqtt.Client(mqtt.CallbackAPIVersion.VERSION2,client_id="test-"+str(uuid.uuid4()),protocol=mqtt.MQTTv5)
    client.tls_set(str(base/"ca.crt"),str(base/"client.crt"),str(base/"client.key"))
    ready=threading.Event()
    client.on_connect=lambda c,u,f,r,p: ready.set() if r==0 else None
    client.on_message=lambda c,u,m: received.append((m.topic,m.payload))
    client.connect("localhost",8883);client.loop_start()
    if not ready.wait(10):raise AssertionError("mTLS connection failed")
    return client
def scalar(sql):
    return int(subprocess.check_output(["docker","exec","agricard-security-db-1","psql","-U","agricard","-qtAc",sql],text=True).strip())
def main():
    events=[];backend=connect("backend",events);backend.subscribe("agricard/v1/devices/+/events",1)
    probe_messages=[];probe=connect("1",probe_messages)
    reasons=[];subscribed=threading.Event()
    probe.on_subscribe=lambda c,u,mid,codes,p: (reasons.extend(codes),subscribed.set())
    probe.subscribe("agricard/v1/devices/2/commands",1)
    subscribed.wait(5)
    # Mosquitto can accept a subscription filter and silently enforce ACL on delivery.
    backend.publish("agricard/v1/devices/2/commands",b'{"invalid":"acl probe"}',1).wait_for_publish()
    time.sleep(2)
    check("Device 1 cannot read device 2 commands",not probe_messages)
    wronghost=ssl.create_default_context(cafile=str(ROOT/"data/security/ca.crt"))
    base=ROOT/"data/security/backend";wronghost.load_cert_chain(str(base/"client.crt"),str(base/"client.key"))
    try:
        with socket.create_connection(("localhost",8883),timeout=3) as sock:
            wronghost.wrap_socket(sock,server_hostname="attacker.invalid")
    except ssl.SSLCertVerificationError:check("MQTT broker hostname mismatch rejected",True)
    else:raise AssertionError("Hostname mismatch accepted")
    no_cert=ssl.create_default_context(cafile=str(ROOT/"data/security/ca.crt"))
    rejected=False
    try:
        with socket.create_connection(("localhost",8883),timeout=3) as sock:
            with no_cert.wrap_socket(sock,server_hostname="localhost") as tls:
                tls.sendall(b'\x10\x0c\x00\x04MQTT\x04\x02\x00\x3c\x00\x00')
                rejected=not tls.recv(100)
    except (ssl.SSLError,ConnectionError):rejected=True
    check("MQTT client without certificate rejected",rejected)
    key=json.loads((ROOT/"data/security/devices/1/device.json").read_text())["key"]
    seq=scalar("UPDATE mqtt_sequences SET seq=seq+1 WHERE device_id=1 RETURNING seq")
    payload=dict(v=1,id="0",seq=seq,device=1,area=1,action="OFF",duration=10,threshold=30,enabled=False,expires=int(time.time())+15)
    wire=encode(key,payload)
    backend.publish("agricard/v1/devices/1/commands",wire,1).wait_for_publish();time.sleep(2)
    ack=lambda:sum(1 for topic,data in events if topic.endswith('/1/events') and decode(key,data).get('commandId')=='0')
    count=ack();check("Device accepts fresh authenticated command",count==1)
    backend.publish("agricard/v1/devices/1/commands",wire,1).wait_for_publish();time.sleep(2)
    check("Captured MQTT command replay does not execute again",ack()==count)
    changed=json.loads(wire);changed['mac']='00'*32
    backend.publish("agricard/v1/devices/1/commands",json.dumps(changed).encode(),1).wait_for_publish();time.sleep(1)
    check("Tampered MQTT MAC rejected",ack()==count)
    subprocess.run(["docker","restart","agricard-security-device1-1"],check=True,capture_output=True)
    time.sleep(5)
    payload['expires']=int(time.time())+15
    backend.publish("agricard/v1/devices/1/commands",encode(key,payload),1).wait_for_publish();time.sleep(2)
    check("Persisted replay counter survives device restart",ack()==count)
    payload['seq']+=1;payload['expires']=int(time.time())-1
    backend.publish("agricard/v1/devices/1/commands",encode(key,payload),1).wait_for_publish();time.sleep(1)
    check("Expired authenticated MQTT command rejected",ack()==count)
    backend.disconnect();probe.disconnect();backend.loop_stop();probe.loop_stop()
    (ROOT/"test-results/security-mqtt.json").write_text(json.dumps(dict(status="PASS",checks=checks),indent=2))
if __name__=="__main__":main()
