"""Disposable loopback fixture for CryptoTestRunner. Never uses real credentials."""
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, unquote

devices, keys, inbox = {}, {}, {}
files = {}
versions, backups, identities, timelines = {}, {}, {}, {}
events = []


class Handler(BaseHTTPRequestHandler):
    def respond(self, data, code=200):
        raw = data if isinstance(data, bytes) else json.dumps(data).encode()
        self.send_response(code)
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_GET(self):
        path = unquote(urlparse(self.path).path)
        device = self.headers.get("Authorization", " ").split()[-1]
        user = "@" + device.split("-")[0] + ":test"
        raw = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        if path.endswith("/upload") and "/media/" in path:
            files["test"] = raw
            return self.respond({"content_uri": "mxc://test/test"})
        if "/download/" in path:
            return self.respond(files["test"])
        body = json.loads(raw or b"{}")
        if path.endswith("/room_keys/version"):
            if self.command == "POST":
                assert "private_key" not in body and "signatures" in body["auth_data"]
                versions[user] = dict(body, version="1")
                return self.respond({"version": "1"})
            if user not in versions:
                return self.respond({"errcode": "M_NOT_FOUND"}, 404)
            return self.respond(versions[user])
        if "/room_keys/keys/" in path:
            room, sid = path.split("/room_keys/keys/", 1)[1].split("/", 1)
            box = backups.get(user, {}).get(room, {}).get("sessions", {}).get(sid)
            if box is None:
                return self.respond({"errcode": "M_NOT_FOUND"}, 404)
            return self.respond(box)
        if path.endswith("/room_keys/keys"):
            rooms = backups.setdefault(user, {})
            if self.command == "PUT":
                for rid, data in body["rooms"].items():
                    for box in data["sessions"].values():
                        assert "ciphertext" in box["session_data"] and "session_key" not in box["session_data"]
                    rooms.setdefault(rid, {"sessions": {}})["sessions"].update(data["sessions"])
                return self.respond({"count": sum(len(r["sessions"]) for r in rooms.values()), "etag": "test"})
            return self.respond({"rooms": rooms})
        if path.endswith("/keys/device_signing/upload"):
            if not body.get("auth"):
                return self.respond({"session": "test", "flows": [{"stages": ["m.login.password"]}]}, 401)
            assert body["auth"]["password"] == "fixture-password"
            identities[user] = {k: body[k] for k in ("master_key", "self_signing_key", "user_signing_key")}
            return self.respond({})
        if path.endswith("/keys/signatures/upload"):
            for uid, signed in body.items():
                for key_id, key in signed.items():
                    if key_id in devices.get(uid, {}):
                        devices[uid][key_id]["signatures"].setdefault(user, {}).update(key["signatures"][user])
                    elif uid in identities and key.get("usage") == ["master"]:
                        identities[uid]["master_key"].setdefault("signatures", {}).setdefault(user, {}).update(key["signatures"][user])
            return self.respond({"failures": {}})
        if "/state/m.room.encryption" in path:
            return self.respond({"algorithm": "m.megolm.v1.aes-sha2"})
        if "/send/" in path:
            import time
            event_id = "$verification" + str(len(events))
            event = {"type": path.split("/")[-2], "sender": user, "event_id": event_id,
                     "origin_server_ts": int(time.time() * 1000), "content": body}
            assert event["type"] == "m.room.encrypted"
            events.append(event)
            for uid in devices:
                if uid != user:
                    timelines.setdefault(uid, []).append(event)
            return self.respond({"event_id": event_id})
        if path.endswith("/keys/upload"):
            if body.get("device_keys"):
                dev = body["device_keys"]
                devices.setdefault(user, {})[dev["device_id"]] = dev
            keys.setdefault(device, {}).update(body.get("one_time_keys") or {})
            return self.respond({"one_time_key_counts": {"signed_curve25519": len(keys[device])}})
        if path.endswith("/keys/query"):
            return self.respond({"device_keys": devices, "failures": {},
                                 "master_keys": {u: i["master_key"] for u, i in identities.items()},
                                 "self_signing_keys": {u: i["self_signing_key"] for u, i in identities.items()},
                                 "user_signing_keys": {u: i["user_signing_key"] for u, i in identities.items() if u == user}})
        if path.endswith("/keys/claim"):
            claimed = {}
            for uid, ids in body["one_time_keys"].items():
                claimed[uid] = {did: dict([keys[did].popitem()]) for did in ids}
            return self.respond({"one_time_keys": claimed, "failures": {}})
        if "/sendToDevice/" in path:
            for uid, ids in body["messages"].items():
                for did, content in ids.items():
                    targets = list(devices.get(uid, {})) if did == "*" else [did]
                    for target in targets:
                        if uid == user and target == device:
                            continue
                        inbox.setdefault(target, []).append({"type": path.split("/")[-2], "sender": user, "content": content})
            return self.respond({})
        if path.endswith("/joined_members"):
            return self.respond({"joined": {uid: {} for uid in devices}})
        if path.endswith("/devices"):
            return self.respond({"devices": [{"device_id": did} for did in devices[user]]})
        if path.endswith("/sync"):
            return self.respond({"next_batch": "2", "verification_events": timelines.pop(user, []), "to_device": {"events": inbox.pop(device, [])}})
        self.send_error(404)

    do_POST = do_PUT = do_GET


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", 8189), Handler).serve_forever()
