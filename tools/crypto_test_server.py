"""Disposable loopback fixture for CryptoTestRunner. Never uses real credentials."""
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, unquote

devices, keys, inbox = {}, {}, {}
files = {}


class Handler(BaseHTTPRequestHandler):
    def respond(self, data):
        raw = data if isinstance(data, bytes) else json.dumps(data).encode()
        self.send_response(200)
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_GET(self):
        path = unquote(urlparse(self.path).path)
        user = "@" + self.headers.get("Authorization", " ").split()[-1] + ":test"
        raw = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        if path.endswith("/upload") and "/media/" in path:
            files["test"] = raw
            return self.respond({"content_uri": "mxc://test/test"})
        if "/download/" in path:
            return self.respond(files["test"])
        body = json.loads(raw or b"{}")
        if path.endswith("/keys/upload"):
            if body.get("device_keys"):
                dev = body["device_keys"]
                devices[user] = {dev["device_id"]: dev}
            keys.setdefault(user, {}).update(body.get("one_time_keys") or {})
            return self.respond({"one_time_key_counts": {"signed_curve25519": len(keys[user])}})
        if path.endswith("/keys/query"):
            return self.respond({"device_keys": devices, "failures": {}})
        if path.endswith("/keys/claim"):
            claimed = {}
            for uid, ids in body["one_time_keys"].items():
                claimed[uid] = {did: dict([keys[uid].popitem()]) for did in ids}
            return self.respond({"one_time_keys": claimed, "failures": {}})
        if "/sendToDevice/" in path:
            for uid, ids in body["messages"].items():
                for content in ids.values():
                    inbox.setdefault(uid, []).append({"type": path.split("/")[-2], "sender": user, "content": content})
            return self.respond({})
        if path.endswith("/joined_members"):
            return self.respond({"joined": {uid: {} for uid in devices}})
        if path.endswith("/sync"):
            return self.respond({"next_batch": "2", "to_device": {"events": inbox.pop(user, [])}})
        self.send_error(404)

    do_POST = do_PUT = do_GET


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", 8189), Handler).serve_forever()
