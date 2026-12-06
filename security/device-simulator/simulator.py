"""Virtual actuator, not a physical ESP32. State and replay counter survive reboot."""
import json
import os
import sqlite3
import ssl
import threading
import time
import uuid
import paho.mqtt.client as mqtt
from protocol import encode, decode, validate_command

device = int(os.environ["DEVICE_ID"])
config = json.load(open("/secrets/device.json"))
area, key, kind = config["area"], config["key"], config["type"]
state_db = sqlite3.connect("/state/device.sqlite", check_same_thread=False)
state_db.execute("CREATE TABLE IF NOT EXISTS state(id INTEGER PRIMARY KEY,seq INTEGER NOT NULL,auto INTEGER NOT NULL,threshold REAL NOT NULL,duration INTEGER NOT NULL)")
state_db.execute("INSERT OR IGNORE INTO state VALUES(1,0,0,30,10)")
state_db.commit()
lock = threading.RLock()
seq, auto, threshold, duration = state_db.execute("SELECT seq,auto,threshold,duration FROM state WHERE id=1").fetchone()
state, stop_at, soil = False, 0, 43.0  # restart always leaves relay OFF
client = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2, client_id=f"device-{device}")
client.tls_set(ca_certs="/secrets/ca.crt", certfile="/secrets/client.crt", keyfile="/secrets/client.key", tls_version=ssl.PROTOCOL_TLS_CLIENT)


def event(command_id=None, accepted=True):
    payload = dict(v=1, device=device, area=area, time=int(time.time()), eventId=str(uuid.uuid4()),
                   state=state, auto=bool(auto), threshold=threshold, duration=duration)
    if kind == "PUMP":
        payload["readings"] = dict(TEMP=28.0, HUMIDITY=71.0, SOIL=round(soil, 1), LIGHT=680.0)
    if command_id is not None:
        payload.update(commandId=command_id, accepted=accepted)
    client.publish(f"agricard/v1/devices/{device}/events", encode(key, payload), qos=1, retain=False)


def connected(client, userdata, flags, reason_code, properties):
    if reason_code == 0:
        client.subscribe(f"agricard/v1/devices/{device}/commands", qos=1)


def message(client, userdata, msg):
    global seq, auto, threshold, duration, state, stop_at
    try:
        if msg.retain:
            raise ValueError("retained command")
        command = decode(key, msg.payload)
        with lock:
            validate_command(command, device, area, seq)
            if kind != "PUMP" and command["action"] in ("AUTO", "IRRIGATE"):
                raise ValueError("device capability")
            # Persist high-water mark BEFORE acting. A crash cannot reexecute an old command.
            seq = command["seq"]
            auto = command["enabled"] if command["action"] == "AUTO" else False
            threshold, duration = command["threshold"], command["duration"]
            state_db.execute("UPDATE state SET seq=?,auto=?,threshold=?,duration=? WHERE id=1", (seq, auto, threshold, duration))
            state_db.commit()
            state = command["action"] in ("ON", "IRRIGATE")
            stop_at = time.monotonic() + (duration if command["action"] == "IRRIGATE" else 300) if state and kind == "PUMP" else 0
            event(command["id"])
    except Exception:
        print("REJECT command (invalid, expired, replayed or unavailable state)", flush=True)


client.on_connect, client.on_message = connected, message
client.connect("broker", 8883, 30)
client.loop_start()
while True:
    with lock:
        if not client.is_connected():
            state = False  # conservative simulation policy, hardware owner must validate
        elif kind == "PUMP":
            soil = max(0, min(100, soil + (1.5 if state else -0.2)))
            if state and stop_at and time.monotonic() >= stop_at:
                state = False
            if auto and not state and soil < threshold:
                state, stop_at = True, time.monotonic() + duration
        if client.is_connected():
            event()
    time.sleep(3)
