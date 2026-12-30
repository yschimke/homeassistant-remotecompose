#!/usr/bin/env python3
"""Stands in for `rcli stream`: a frame is the document's text with its values, and a click on it is a tap."""
import base64
import json
import sys

values, document, rows, ticks = {}, None, 24, 0


def send(**message):
    print(json.dumps(message), flush=True)


def frame():
    if document is not None:
        shown = " ".join(f"{k.removeprefix('USER:')}={v}" for k, v in sorted(values.items()) if "tick" not in k)
        shown += f" tick {ticks}" if document == "Clock" else ""
        send(type="frame", wire=f"\x1b[1;1H{document} [{shown}]\x1b[K", columns=80, rows=rows, needsRepaint=document == "Clock")


print("Debug message from a document", flush=True)
for line in sys.stdin:
    message = json.loads(line)
    kind = message["type"]
    if kind == "shutdown":
        break
    if kind == "resize":
        rows = message["rows"]
    elif kind == "set_variable":
        ticks += "tick" in message["name"]
        if message.get("clear"):
            values.pop(message["name"], None)
        else:
            values[message["name"]] = next(message[k] for k in ("stringValue", "intValue", "floatValue") if k in message)
    elif kind == "load_document":
        document = base64.b64decode(message["dataBase64"]).decode()
    elif kind == "mouse_event" and message["kind"] == "up":
        action = {"type": "ee.schimke.ha.rc.components.HaAction.Toggle", "entityId": "light.s0"}
        send(type="host_action", name="ha", value=json.dumps(action), valueType="string")
    frame()
