"""Same envelope as Java DeviceEnvelope: HMAC over exact ASCII base64 payload."""
import base64
import hashlib
import hmac
import json
import math
import time


def encode(key, payload):
    encoded = base64.b64encode(json.dumps(payload, separators=(",", ":")).encode()).decode()
    return json.dumps({"payload": encoded, "mac": hmac.new(bytes.fromhex(key), encoded.encode("ascii"), hashlib.sha256).hexdigest()}).encode()


def decode(key, data):
    if len(data) > 16000:
        raise ValueError("oversized")
    envelope = json.loads(data)
    payload = envelope["payload"]
    expected = hmac.new(bytes.fromhex(key), payload.encode("ascii"), hashlib.sha256).hexdigest()
    if not hmac.compare_digest(expected, envelope["mac"]):
        raise ValueError("invalid MAC")
    return json.loads(base64.b64decode(payload, validate=True))


def validate_command(command, device, area, last_seq, now=None):
    now = int(time.time()) if now is None else now
    if command.get("v") != 1 or type(command.get("device")) is not int or type(command.get("area")) is not int or command.get("device") != device or command.get("area") != area:
        raise ValueError("wrong identity/version")
    if type(command.get("seq")) is not int or command["seq"] <= last_seq:
        raise ValueError("replay/order")
    if type(command.get("expires")) is not int or not now < command["expires"] <= now + 30:
        raise ValueError("expired/clock")
    if command.get("action") not in ("ON", "OFF", "AUTO", "IRRIGATE"):
        raise ValueError("action")
    if type(command.get("duration")) is not int or not 1 <= command["duration"] <= 300:
        raise ValueError("duration")
    if type(command.get("threshold")) not in (int, float) or not math.isfinite(command["threshold"]) or not 0 <= command["threshold"] <= 100:
        raise ValueError("parameters")
    if type(command.get("enabled")) is not bool:
        raise ValueError("enabled")
