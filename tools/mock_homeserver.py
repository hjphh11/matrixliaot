#!/usr/bin/env python3
"""本地测试用 Matrix homeserver（只为长亭 Android 端到端走查，不追求规范完整）。

启动：python mock_homeserver.py [port]
模拟器内访问：http://10.0.2.2:8008
账号：haojiu / changting123
"""
import json
import os
import struct
import sys
import threading
import time
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs, unquote
import urllib.request

SERVER = "10.0.2.2"
BASE = f"http://{SERVER}:8008"
LEGACY = False
SELF = f"@haojiu:{SERVER}"
TOKEN = "mock_access_token"
REFRESH = "mock_refresh_token"
LOCK = threading.RLock()
# 可选：模拟真实网络延迟（秒）。用于验证「推送先到、同步后到」时由推送直出通知且不重复提醒
SYNC_DELAY = float(os.environ.get("MOCK_SYNC_DELAY", "0") or 0)


def make_png(w, h, c0, c1):
    rows = []
    for y in range(h):
        t = y / max(h - 1, 1)
        rgb = bytes(int(c0[i] + (c1[i] - c0[i]) * t) for i in range(3))
        rows.append(b"\x00" + rgb * w)
    raw = b"".join(rows)

    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b"")


MEDIA = {
    "avatar_lobby": (make_png(96, 96, (63, 182, 201), (7, 193, 96)), "image/png"),
    "pic_station": (make_png(320, 240, (246, 166, 35), (232, 106, 92)), "image/png"),
}
MEDIA_COUNTER = [0]
EVENT_COUNTER = [int(time.time() * 1000) % 1000000 * 100]
SYNC_REPLIES = {}  # A canceled long poll must not consume the response for its cursor.
PENDING = []          # 下一轮 sync 要下发的 join 房间
PUSHERS = []          # /pushers/set 注册的推送器（app_id / pushkey / data.url=Matrix 推送网关）


def ev(event_id, etype, sender, content, ts, state_key=None, unsigned=None):
    e = {"event_id": event_id, "type": etype, "sender": sender, "content": content, "origin_server_ts": ts}
    if state_key is not None:
        e["state_key"] = state_key
        e["unsigned"] = {"prev_content": {}, "replaces_state": "$prev"}
    if unsigned is not None:
        e["unsigned"] = unsigned
    return e


def member(user, name, membership="join", ts=0):
    return ev(f"$m_{user}_{membership}", "m.room.member", user, {"membership": membership, "displayname": name}, ts, state_key=user)


def deliver_push(room_id, evt, with_content=True):
    """模拟 Synapse 把事件 POST 给 pusher 的 Matrix 推送网关（如 ntfy 的 /_matrix/push/v1/notify）。

    网关会把这份 Matrix Push 格式 JSON 原样转发到 pushkey 对应的 UnifiedPush 端点主题，
    由设备上的分发器（ntfy App）投递给客户端 —— 客户端进程不在也能被唤醒。
    """
    with LOCK:
        pushers = [json.loads(json.dumps(p)) for p in PUSHERS]
    if not pushers:
        return
    now_s = int(time.time())
    for p in pushers:
        gateway = (p.get("data") or {}).get("url")
        if not gateway:
            continue
        notif = {
            "event_id": evt.get("event_id"),
            "room_id": room_id,
            "type": evt.get("type"),
            "sender": evt.get("sender"),
            "counts": {"unread": 1, "missed_calls": 0},
            "devices": [{
                "app_id": p.get("app_id", "ink.qingwu.changting"),
                "pushkey": p.get("pushkey", ""),
                "pushkey_ts": now_s,
                "data": p.get("data") or {},
                "tweaks": {"highlight": False},
            }],
        }
        if with_content:
            notif["content"] = evt.get("content")
        body = json.dumps({"notification": notif}).encode("utf-8")
        try:
            req = urllib.request.Request(gateway, data=body, headers={"Content-Type": "application/json"}, method="POST")
            with urllib.request.urlopen(req, timeout=20) as resp:
                status = resp.status
                text = resp.read().decode("utf-8", "replace")[:160]
            sys.stderr.write(f"[mock] push -> {gateway} status={status} resp={text}\n")
        except Exception as e:  # noqa
            sys.stderr.write(f"[mock] push -> {gateway} failed: {e}\n")


def build_initial_sync():
    now = int(time.time() * 1000)
    minute = 60_000
    hour = 60 * minute
    day = 24 * hour

    lobby_state = [
        ev("$lobby_create", "m.room.create", SELF, {"creator": "@qingwu:" + SERVER, "room_version": "10"}, now - 30 * day, state_key=""),
        ev("$lobby_name", "m.room.name", "@qingwu:" + SERVER, {"name": "长亭大厅"}, now - 30 * day, state_key=""),
        ev("$lobby_topic", "m.room.topic", "@qingwu:" + SERVER, {"topic": "清吾 · 长亭的公共大厅，通过 Matrix 与其他站点互联"}, now - 29 * day, state_key=""),
        ev("$lobby_alias", "m.room.canonical_alias", "@qingwu:" + SERVER, {"alias": f"#changting:{SERVER}"}, now - 29 * day, state_key=""),
        ev("$lobby_avatar", "m.room.avatar", "@qingwu:" + SERVER, {"url": f"mxc://{SERVER}/avatar_lobby"}, now - 29 * day, state_key=""),
        member(f"@qingwu:{SERVER}", "清吾", "join", now - 30 * day),
        member(f"@lin:{SERVER}", "听雨", "join", now - 20 * day),
        member(SELF, "九", "join", now - 10 * day),
    ]
    lobby_timeline = [
        ev("$lobby_m1", "m.room.message", f"@qingwu:{SERVER}",
           {"msgtype": "m.text", "body": "欢迎来到长亭大厅，这里通过 Matrix 和其他站点互联。"}, now - 3 * hour),
        ev("$lobby_m2", "m.room.message", f"@lin:{SERVER}",
           {"msgtype": "m.text", "body": "今天新服务器跑得挺稳。"}, now - 2 * hour),
        ev("$lobby_m3", "m.room.message", SELF,
           {"msgtype": "m.text", "body": "大家好，我是九。"}, now - 110 * minute),
        ev("$lobby_m4", "m.room.message", f"@lin:{SERVER}",
           {"msgtype": "m.image", "body": "station.png", "filename": "station.png",
            "url": f"mxc://{SERVER}/pic_station",
            "info": {"mimetype": "image/png", "w": 320, "h": 240, "size": 4321}}, now - 50 * minute),
        ev("$lobby_m5", "m.room.message", f"@qingwu:{SERVER}",
           {"msgtype": "m.text", "body": "晚点我发一下新的表情包。"}, now - 40 * minute),
        ev("$lobby_react1", "m.reaction", f"@lin:{SERVER}",
           {"m.relates_to": {"rel_type": "m.annotation", "event_id": "$lobby_m5", "key": "👍"}}, now - 35 * minute),
        ev("$quote_text", "m.room.message", SELF,
           {"msgtype": "m.text", "body": f"> <@qingwu:{SERVER}> 晚点我发一下新的表情包。\n\n好，等你发来。",
            "m.relates_to": {"m.in_reply_to": {"event_id": "$lobby_m5"}}}, now - 34 * minute),
        ev("$quote_photo", "m.room.message", f"@qingwu:{SERVER}",
           {"msgtype": "m.text", "body": f"> <@lin:{SERVER}> sent an image.\n\n这张图片的颜色不错。",
            "m.relates_to": {"m.in_reply_to": {"event_id": "$lobby_m4"}}}, now - 33 * minute),
    ]

    if os.environ.get("MOCK_EMOJI_QA"):
        from pathlib import Path
        image = Path(__file__).resolve().parents[1] / "app/src/main/res/drawable-nodpi/qq_caigou.png"
        MEDIA["qa_sticker"] = (image.read_bytes(), "image/png")
        for i, name in enumerate("安白陈董方高韩江李马宁欧彭任孙王徐杨赵"):
            lobby_state.append(member(f"@qa{i}:{SERVER}", name + "同学", "join", now - day))
        for i, content in enumerate([
            {"msgtype": "m.text", "body": "难道新加坡IP热度这么高了吗:qq_caigou:"},
            {"msgtype": "m.text", "body": "Matrix :test_dog: 你好\n保留 :unknown:",
             "format": "org.matrix.custom.html",
             "formatted_body": f'Matrix <img data-mx-emoticon src="mxc://{SERVER}/qa_sticker" alt=":test_dog:"> 你好<br>保留 :unknown:'},
            {"body": "测试表情", "url": f"mxc://{SERVER}/qa_sticker",
             "info": {"mimetype": "image/png", "w": 128, "h": 128}},
        ]):
            lobby_timeline.append(ev(f"$qa_{i}", "m.sticker" if i == 2 else "m.room.message",
                                     f"@lin:{SERVER}", content, now - (3 - i) * minute))

    # Optional older timeline for verifying local paging across the 300-event boundary.
    history_count = min(3000, max(0, int(os.environ.get("MOCK_HISTORY_COUNT", "0"))))
    lobby_timeline[:0] = [
        ev(f"$archive_{i}", "m.room.message", f"@lin:{SERVER}",
           {"msgtype": "m.text", "body": f"本机历史记录 {i + 1}"}, now - 4 * hour + i * 1000)
        for i in range(history_count)
    ]

    dm_state = [
        ev("$dm_create", "m.room.create", f"@lin:{SERVER}", {"creator": f"@lin:{SERVER}", "room_version": "10", "is_direct": True}, now - 2 * day, state_key=""),
        member(f"@lin:{SERVER}", "听雨", "join", now - 2 * day),
        member(SELF, "九", "join", now - 2 * day),
    ]
    dm_timeline = [
        ev("$dm_m1", "m.room.message", f"@lin:{SERVER}", {"msgtype": "m.text", "body": "私聊测试：晚上好"}, now - day),
        ev("$dm_m2", "m.room.message", SELF, {"msgtype": "m.text", "body": "晚上好，听雨。"}, now - day + minute),
    ]

    invite_state = {
        "events": [
            ev("$invite_create", "m.room.create", f"@qingwu:{SERVER}", {"creator": f"@qingwu:{SERVER}", "room_version": "10"}, now - hour, state_key=""),
            ev("$invite_name", "m.room.name", f"@qingwu:{SERVER}", {"name": "前端小分队"}, now - hour, state_key=""),
            ev("$invite_topic", "m.room.topic", f"@qingwu:{SERVER}", {"topic": "聊聊页面和动效，以及长亭的安卓端。"}, now - hour, state_key=""),
            member(f"@qingwu:{SERVER}", "清吾", "join", now - hour),
            ev("$invite_self", "m.room.member", f"@qingwu:{SERVER}", {"membership": "invite", "displayname": "九"}, now - 10 * minute, state_key=SELF),
        ]
    }

    return {
        "next_batch": "s1",
        "account_data": {"events": [{"type": "m.direct", "content": {f"@lin:{SERVER}": [f"!dm:{SERVER}"]}}]},
        "rooms": {
            "join": {
                f"!lobby:{SERVER}": {
                    "state": {"events": lobby_state},
                    "timeline": {"events": lobby_timeline, "limited": True, "prev_batch": "p0"},
                    "ephemeral": {"events": []},
                    "summary": {"m.joined_member_count": 3, "m.heroes": [f"@lin:{SERVER}", f"@qingwu:{SERVER}"]},
                    "unread_notifications": {"notification_count": 2, "highlight_count": 0},
                },
                f"!dm:{SERVER}": {
                    "state": {"events": dm_state},
                    "timeline": {"events": dm_timeline, "limited": True, "prev_batch": "p0"},
                    "ephemeral": {"events": []},
                    "summary": {"m.joined_member_count": 2, "m.heroes": [f"@lin:{SERVER}"]},
                    "unread_notifications": {"notification_count": 1, "highlight_count": 0},
                },
            },
            "invite": {f"!invite:{SERVER}": {"invite_state": invite_state}},
        },
    }


INITIAL = build_initial_sync()
LOBBY = INITIAL["rooms"]["join"][f"!lobby:{SERVER}"]
PROFILE = {"displayname": "九"}
ARCHIVE = [
    ev(f"$older_{i}", "m.room.message", f"@lin:{SERVER}",
       {"msgtype": "m.text", "body": f"服务器历史消息 {i + 1}"},
       int(time.time() * 1000) - 86400000 + i * 60000)
    for i in range(15)
]


def publish_room(room_id, payload):
    with LOCK:
        INITIAL["rooms"]["invite"].pop(room_id, None)
        INITIAL["rooms"]["join"][room_id] = payload
        PENDING.append((room_id, payload))


def initial_events(room_id):
    return INITIAL["rooms"]["join"][room_id]["timeline"]["events"]


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        sys.stderr.write("[mock] %s %s\n" % (self.command, self.path))

    # ---------------------------------------------------------------- helpers
    def _send(self, code, obj, ctype="application/json"):
        if isinstance(obj, (dict, list)):
            data = json.dumps(obj).encode("utf-8")
        elif isinstance(obj, str):
            data = obj.encode("utf-8")
        else:
            data = obj
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Access-Control-Allow-Origin", "*")
        self.end_headers()
        self.wfile.write(data)

    def _json(self, code, obj):
        self._send(code, obj)

    def _err(self, code, errcode, error):
        self._json(code, {"errcode": errcode, "error": error})

    def _body(self):
        n = int(self.headers.get("Content-Length") or 0)
        if n <= 0:
            return b""
        return self.rfile.read(n)

    def _json_body(self):
        raw = self._body()
        try:
            return json.loads(raw.decode("utf-8") or "{}")
        except Exception:
            return {}

    def _authed(self):
        if self.headers.get("Authorization") != f"Bearer {TOKEN}":
            self._err(401, "M_UNKNOWN_TOKEN", "Invalid access token")
            return False
        return True

    # ---------------------------------------------------------------- GET
    def do_GET(self):
        self._dispatch("GET")

    def do_POST(self):
        self._dispatch("POST")

    def do_PUT(self):
        self._dispatch("PUT")

    def do_OPTIONS(self):
        self.send_response(204)
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Headers", "*")
        self.send_header("Access-Control-Allow-Methods", "GET,POST,PUT,DELETE,OPTIONS")
        self.send_header("Content-Length", "0")
        self.end_headers()

    def _dispatch(self, method):
        parsed = urlparse(self.path)
        path = unquote(parsed.path)
        if LEGACY and path.startswith("/_matrix/client/r0/"):
            path = "/_matrix/client/v3/" + path[len("/_matrix/client/r0/"):]
        q = parse_qs(parsed.query)
        try:
            self._route(method, path, q)
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            pass
        except Exception as e:  # noqa
            import traceback
            traceback.print_exc()
            try:
                self._err(500, "M_UNKNOWN", str(e))
            except Exception:
                pass

    def _route(self, method, path, q):
        # ---------- 发现
        if path == "/.well-known/matrix/client" and method == "GET":
            return self._json(200, {"m.homeserver": {"base_url": BASE}})
        if path == "/_matrix/client/versions" and method == "GET":
            if LEGACY:
                return self._json(200, {"versions": ["r0.0.1", "r0.5.0", "r0.6.0", "r0.6.1"],
                                        "unstable_features": {"org.matrix.e2e_cross_signing": True}})
            versions = ["r0.0.1", "r0.6.1"] + [f"v1.{i}" for i in range(1, 18)]
            return self._json(200, {"versions": versions, "unstable_features": {
                "org.matrix.simplified_msc3575": True, "org.matrix.e2e_cross_signing": True}})
        if path == "/_matrix/federation/v1/version" and method == "GET":
            return self._json(200, {"server": {"name": "MockSynapse", "version": "1.0-mock"}})
        # Basic UI fixtures. Full crypto round trips use crypto_test_server.py.
        if path == "/_matrix/client/v3/devices":
            return self._json(200, {"devices": [{"device_id": "MOCKDEVICE", "display_name": "Pixel 10"}]})
        if path == "/_matrix/client/v3/keys/upload":
            self._json_body()
            return self._json(200, {"one_time_key_counts": {"signed_curve25519": 50}})
        if path == "/_matrix/client/v3/keys/query":
            self._json_body()
            return self._json(200, {"device_keys": {}, "failures": {}})
        if path == "/_matrix/client/v3/room_keys/version" and method == "GET":
            return self._err(404, "M_NOT_FOUND", "No backup")
        if path == "/_matrix/client/v3/login" and method == "GET":
            return self._json(200, {"flows": [{"type": "m.login.password"}]})

        # ---------- 媒体下载（用 mxc 里的 server 段后两段）
        if any(k in path for k in ("/_matrix/client/v1/media/download/", "/_matrix/client/v1/media/thumbnail/",
                                   "/_matrix/media/v3/download/", "/_matrix/media/v3/thumbnail/")):
            parts = path.split("/")
            media_id = parts[-1]
            if media_id in MEDIA:
                data, ctype = MEDIA[media_id]
                return self._send(200, data, ctype)
            return self._err(404, "M_NOT_FOUND", "Media not found")

        # ---------- 登录
        if path == "/_matrix/client/v3/login" and method == "POST":
            b = self._json_body()
            ident = b.get("identifier") or {}
            user = (ident.get("user") or "").lower()
            pw = b.get("password") or ""
            local = user.lstrip("@").split(":")[0]
            if local in ("haojiu", "九") and pw == "changting123":
                return self._json(200, {"user_id": SELF, "access_token": TOKEN, "refresh_token": REFRESH,
                                        "device_id": "MOCKDEVICE", "expires_in_ms": 3600_000,
                                        "home_server": SERVER, "well_known": {"m.homeserver": {"base_url": BASE}}})
            return self._err(403, "M_FORBIDDEN", "Invalid password")
        if path == "/_matrix/client/v3/refresh" and method == "POST":
            return self._json(200, {"access_token": TOKEN, "refresh_token": REFRESH, "expires_in_ms": 3600_000})
        if path == "/_matrix/client/v3/logout" and method == "POST":
            return self._json(200, {})

        # ---------- 同步
        if path == "/_matrix/client/v3/sync" and method == "GET":
            if not self._authed():
                return
            since = (q.get("since") or [None])[0]
            timeout_ms = int((q.get("timeout") or ["0"])[0] or 0)
            if since is None:
                with LOCK:
                    SYNC_REPLIES.clear()
                    snapshot = json.loads(json.dumps(INITIAL))
                return self._json(200, snapshot)
            if since == "s1" and f"!lobby:{SERVER}" in INITIAL["rooms"]["join"]:
                # 先来一个「正在输入」
                return self._json(200, {
                    "next_batch": "s2",
                    "rooms": {"join": {f"!lobby:{SERVER}": {
                        "ephemeral": {"events": [{"type": "m.typing", "content": {"user_ids": [f"@lin:{SERVER}"]}}]}}}}})
            if since == "s2" and f"!lobby:{SERVER}" in INITIAL["rooms"]["join"]:
                time.sleep(1.2)
                with LOCK:
                    EVENT_COUNTER[0] += 1
                    evt = ev("$live_s2", "m.room.message", f"@lin:{SERVER}",
                             {"msgtype": "m.text", "body": "在线吗？刚发的那张图看到了吗？"}, int(time.time() * 1000))
                return self._json(200, {
                    "next_batch": "s3",
                    "rooms": {"join": {f"!lobby:{SERVER}": {
                        "timeline": {"events": [evt], "limited": False},
                        "ephemeral": {"events": [{"type": "m.typing", "content": {"user_ids": []}}]},
                        "unread_notifications": {"notification_count": 0, "highlight_count": 0}}}}})
            # 后续：有 pending 房间就下发，否则长轮询等待。
            # 每 50ms 检查一次 PENDING，注入后约 50ms 内就能下发（旧版是 sleep 2s 再返回，最多白等 2s）。
            def take_pending():
                with LOCK:
                    if since in SYNC_REPLIES:
                        return SYNC_REPLIES[since]
                    if not PENDING:
                        return None, None
                    rooms_ = {}
                    for rid, payload in PENDING:
                        if rid in rooms_ and "timeline" in payload and "timeline" in rooms_[rid]:
                            rooms_[rid]["timeline"]["events"].extend(payload["timeline"]["events"])
                        else:
                            rooms_[rid] = payload
                    PENDING.clear()
                    EVENT_COUNTER[0] += 1
                    reply = (rooms_, f"sx{EVENT_COUNTER[0]}")
                    SYNC_REPLIES[since] = reply
                    if len(SYNC_REPLIES) > 32:
                        SYNC_REPLIES.pop(next(iter(SYNC_REPLIES)))
                    return reply

            rooms, nb = take_pending()
            if rooms is None and timeout_ms > 0:
                deadline = time.time() + min(timeout_ms / 1000.0, 20.0)
                while time.time() < deadline:
                    time.sleep(0.05)
                    rooms, nb = take_pending()
                    if rooms is not None:
                        break
            if rooms is not None:
                if SYNC_DELAY > 0:
                    time.sleep(SYNC_DELAY)
                return self._json(200, {"next_batch": nb, "rooms": {"join": rooms}})
            return self._json(200, {"next_batch": since})

        if "/rooms/" in path and ("/event/" in path or "/redact/" in path):
            if not self._authed():
                return
            room_id, op, rest = path.split("/rooms/", 1)[1].split("/", 2)
            target = rest.split("/")[0]
            room = INITIAL["rooms"]["join"].get(room_id)
            events = room["timeline"]["events"] if room else []
            original = next((e for e in events if e["event_id"] == target), None)
            if not original:
                return self._err(404, "M_NOT_FOUND", "Unknown message")
            if op == "event" and method == "GET":
                return self._json(200, dict(original, room_id=room_id))
            if op == "redact" and method == "PUT":
                self._body()
                if original["sender"] != SELF:
                    return self._err(403, "M_FORBIDDEN", "Cannot redact this event")
                with LOCK:
                    eid = f"$redact_{time.time_ns()}"
                    redaction = ev(eid, "m.room.redaction", SELF, {"redacts": target}, int(time.time() * 1000))
                    redaction["redacts"] = target
                    original["content"] = {}
                    original.setdefault("unsigned", {})["redacted_because"] = redaction
                    events.append(redaction)
                return self._json(200, {"event_id": eid})

        # ---------- 发送消息
        if ("/send/m.room.message/" in path or "/send/m.sticker/" in path) and method == "PUT":
            if not self._authed():
                return
            body = self._json_body()
            room_id = path.split("/rooms/")[1].split("/")[0]
            txn = path.rsplit("/", 1)[-1]
            with LOCK:
                EVENT_COUNTER[0] += 1
                eid = f"$sent_{EVENT_COUNTER[0]}"
                # 把刚发的消息记进 INITIAL 的 timeline，下次重启/重同步能看到；这里也回给后续增量
                msg = ev(eid, path.split("/send/")[1].split("/")[0], SELF, body, int(time.time() * 1000), unsigned={"transaction_id": txn})
                if room_id in INITIAL["rooms"]["join"]:
                    INITIAL["rooms"]["join"][room_id]["timeline"]["events"].append(msg)
            sys.stderr.write(f"[mock] sent room={room_id} type={body.get('msgtype')} relation={body.get('m.relates_to')}\n")
            return self._json(200, {"event_id": eid})

        # ---------- 已读 / 输入中
        if path.endswith("/read_markers") and method == "POST":
            if not self._authed():
                return
            self._body()
            return self._json(200, {})
        if "/receipt/m.read/" in path and method == "POST":
            if not self._authed():
                return
            self._body()
            return self._json(200, {})
        if "/typing/" in path and method == "PUT":
            if not self._authed():
                return
            self._body()
            return self._json(200, {})

        # ---------- 加入 / 离开 / 建私聊
        if path.startswith("/_matrix/client/v3/join/") and method == "POST":
            if not self._authed():
                return
            self._body()
            target = path.split("/join/", 1)[1]
            mapping = {f"#changting:{SERVER}": f"!lobby:{SERVER}", f"#teahouse:{SERVER}": f"!teahouse:{SERVER}", f"#photo:{SERVER}": f"!photo:{SERVER}"}
            room_id = mapping.get(target, target)
            if room_id == f"!lobby:{SERVER}" and room_id not in INITIAL["rooms"]["join"]:
                publish_room(room_id, LOBBY)
            if room_id == f"!invite:{SERVER}" and room_id not in INITIAL["rooms"]["join"]:
                now = int(time.time() * 1000)
                publish_room(room_id, {
                    "state": {"events": [
                        ev("$inv_create", "m.room.create", f"@qingwu:{SERVER}", {"room_version": "10"}, now - 3600_000, state_key=""),
                        ev("$inv_name", "m.room.name", f"@qingwu:{SERVER}", {"name": "前端小分队"}, now - 3600_000, state_key=""),
                        ev("$inv_topic", "m.room.topic", f"@qingwu:{SERVER}", {"topic": "聊聊页面和动效，以及长亭的安卓端。"}, now - 3600_000, state_key=""),
                        member(f"@qingwu:{SERVER}", "清吾", "join", now - 3600_000),
                        member(f"@lin:{SERVER}", "听雨", "join", now - 3000_000),
                        member(SELF, "九", "join", now),
                    ]},
                    "timeline": {"events": [
                        ev("$inv_m1", "m.room.message", f"@qingwu:{SERVER}", {"msgtype": "m.text", "body": "欢迎九加入前端小分队，先看看群公告。"}, now - 15_000),
                    ], "limited": False},
                    "ephemeral": {"events": []},
                    "summary": {"m.joined_member_count": 3},
                    "unread_notifications": {"notification_count": 1, "highlight_count": 0},
                })
            if room_id in (f"!teahouse:{SERVER}", f"!photo:{SERVER}") and room_id not in INITIAL["rooms"]["join"]:
                photo = room_id == f"!photo:{SERVER}"
                prefix = "$photo" if photo else "$tea"
                now = int(time.time() * 1000)
                publish_room(room_id, {
                    "state": {"events": [
                        ev(prefix + "_create", "m.room.create", f"@qingwu:{SERVER}", {"room_version": "10"}, now - 5 * 86400_000, state_key=""),
                        ev(prefix + "_name", "m.room.name", f"@qingwu:{SERVER}", {"name": "胶片与相机" if photo else "清吾茶室"}, now - 5 * 86400_000, state_key=""),
                        ev(prefix + "_topic", "m.room.topic", f"@qingwu:{SERVER}", {"topic": "晒晒最近拍的照片" if photo else "喝茶、聊天、听雨"}, now - 5 * 86400_000, state_key=""),
                        member(f"@qingwu:{SERVER}", "清吾", "join", now - 5 * 86400_000),
                        member(f"@lin:{SERVER}", "听雨", "join", now - 4 * 86400_000),
                        member(SELF, "九", "join", now),
                    ]},
                    "timeline": {"events": [
                        ev(prefix + "_m1", "m.room.message", f"@qingwu:{SERVER}", {"msgtype": "m.text", "body": "新朋友进来了，欢迎。"}, now - 30_000),
                    ], "limited": False},
                    "ephemeral": {"events": []},
                    "summary": {"m.joined_member_count": 3},
                    "unread_notifications": {"notification_count": 1, "highlight_count": 0},
                })
            if room_id not in INITIAL["rooms"]["join"]:
                return self._err(404, "M_NOT_FOUND", "Unknown room")
            return self._json(200, {"room_id": room_id})
        if path.startswith("/_matrix/client/v3/rooms/") and path.endswith("/leave") and method == "POST":
            if not self._authed():
                return
            self._body()
            room_id = path.split("/rooms/")[1].split("/")[0]
            with LOCK:
                INITIAL["rooms"]["join"].pop(room_id, None)
                INITIAL["rooms"]["invite"].pop(room_id, None)
                PENDING[:] = [entry for entry in PENDING if entry[0] != room_id]
            return self._json(200, {})
        if path == "/_matrix/client/v3/createRoom" and method == "POST":
            if not self._authed():
                return
            b = self._json_body()
            if not b.get("is_direct"):
                name = (b.get("name") or "").strip()
                users = b.get("invite", [])
                if not name or not isinstance(users, list) or any(
                    not isinstance(u, str) or not u.startswith("@") or ":" not in u or u == SELF
                    for u in users
                ):
                    return self._err(400, "M_INVALID_PARAM", "Invalid room name or invite")
                room_id = f"!group_{time.time_ns()}:{SERVER}"
                now = int(time.time() * 1000)
                state = [
                    ev(f"${room_id}_create", "m.room.create", SELF, {"creator": SELF}, now, state_key=""),
                    ev(f"${room_id}_name", "m.room.name", SELF, {"name": name}, now, state_key=""),
                    member(SELF, "九", "join", now),
                ]
                for user in dict.fromkeys(users):
                    state.append(ev(f"${room_id}_{user}", "m.room.member", SELF,
                                    {"membership": "invite"}, now, state_key=user))
                publish_room(room_id, {
                    "state": {"events": state},
                    "timeline": {"events": [], "limited": False},
                    "summary": {"m.joined_member_count": 1, "m.invited_member_count": len(state) - 3},
                })
                return self._json(200, {"room_id": room_id})
            invite = (b.get("invite") or [None])[0]
            if not invite:
                return self._err(400, "M_BAD_JSON", "Missing invite")
            room_id = f"!dm_{invite.lstrip('@').split(':')[0] if invite else 'x'}:{SERVER}"
            with LOCK:
                INITIAL["account_data"]["events"][0]["content"][invite] = [room_id]
            now = int(time.time() * 1000)
            publish_room(room_id, {
                "state": {"events": [
                    ev(f"${room_id}_create", "m.room.create", SELF, {"creator": SELF, "room_version": "10", "is_direct": True}, now, state_key=""),
                    member(SELF, "九", "join", now),
                    member(invite, "清吾" if invite and "qingwu" in invite else (invite or "朋友").lstrip("@").split(":")[0], "join", now),
                ]},
                "timeline": {"events": [], "limited": False},
                "ephemeral": {"events": []},
                "summary": {"m.joined_member_count": 2},
                "unread_notifications": {"notification_count": 0, "highlight_count": 0},
            })
            return self._json(200, {"room_id": room_id})

        # ---------- 公开房间目录
        if path == "/_matrix/client/v3/publicRooms" and method in ("GET", "POST"):
            if not self._authed():
                return
            return self._json(200, {"chunk": [
                {"room_id": f"!teahouse:{SERVER}", "name": "清吾茶室", "topic": "喝茶、聊天、听雨",
                 "num_joined_members": 3, "canonical_alias": f"#teahouse:{SERVER}", "avatar_url": None},
                {"room_id": f"!lobby:{SERVER}", "name": "长亭大厅", "topic": "清吾 · 长亭的公共大厅，通过 Matrix 与其他站点互联",
                 "num_joined_members": 3, "canonical_alias": f"#changting:{SERVER}", "avatar_url": f"mxc://{SERVER}/avatar_lobby"},
                {"room_id": f"!photo:{SERVER}", "name": "胶片与相机", "topic": "晒晒最近拍的照片",
                 "num_joined_members": 3, "canonical_alias": f"#photo:{SERVER}", "avatar_url": None},
            ], "next_batch": None})

        if path.startswith("/_matrix/client/v3/rooms/") and path.endswith("/messages") and method == "GET":
            if not self._authed():
                return
            room_id = path.split("/rooms/")[1].rsplit("/", 1)[0]
            if room_id not in INITIAL["rooms"]["join"]:
                return self._err(403, "M_FORBIDDEN", "Not joined")
            token = q.get("from", ["p0"])[0]
            if q.get("dir") != ["b"] or not token.startswith("p") or not token[1:].isdigit():
                return self._err(400, "M_INVALID_PARAM", "Invalid pagination token")
            offset = int(token[1:])
            limit = min(8, max(1, int(q.get("limit", ["8"])[0])))
            events = ARCHIVE[::-1] if room_id == f"!lobby:{SERVER}" else []
            chunk = events[offset:offset + limit]
            page = {"start": token, "chunk": chunk}
            if offset + len(chunk) < len(events):
                page["end"] = f"p{offset + len(chunk)}"
            return self._json(200, page)

        if method == "POST" and path.startswith("/_matrix/client/v3/rooms/") and path.endswith("/invite"):
            if not self._authed():
                return
            rid = path.split("/rooms/")[1].rsplit("/", 1)[0]
            user = self._json_body().get("user_id", "")
            with LOCK:
                room = INITIAL["rooms"]["join"].get(rid)
                if not room or user.startswith("@blocked:"):
                    return self._err(403, "M_FORBIDDEN", "Invitation denied")
                events = room["state"]["events"]
                if any(e.get("state_key") == user and e["type"] == "m.room.member"
                       and e["content"]["membership"] in ("join", "invite") for e in events):
                    return self._err(400, "M_BAD_STATE", "Already joined or invited")
                events.append(member(user, user, "invite", int(time.time() * 1000)))
            return self._json(200, {})

        if path.startswith("/_matrix/client/v3/rooms/") and "/state" in path:
            if not self._authed():
                return
            room_id, _, key = path.split("/rooms/")[1].partition("/state")
            room = INITIAL["rooms"]["join"].get(room_id)
            if not room:
                return self._err(404, "M_NOT_FOUND", "Unknown room")
            events = room["state"]["events"]
            if method == "GET" and not key:
                return self._json(200, events)
            kind = key.strip("/")
            if method == "GET":
                for event in events:
                    if event["type"] == kind:
                        return self._json(200, event["content"])
                return self._err(404, "M_NOT_FOUND", "No state")
            if method == "PUT" and kind in ("m.room.name", "m.room.avatar", "m.room.power_levels", "m.room.pinned_events", "m.room.encryption"):
                body = self._json_body()
                eid = f"$state_{time.time_ns()}"
                with LOCK:
                    events[:] = [event for event in events if event["type"] != kind]
                    events.append(ev(eid, kind, SELF, body, int(time.time() * 1000), state_key=""))
                return self._json(200, {"event_id": eid})
        if path == f"/_matrix/client/v3/profile/{SELF}/displayname" and method == "PUT":
            if not self._authed():
                return
            PROFILE["displayname"] = self._json_body()["displayname"]
            return self._json(200, {})

        # ---------- 成员 / 资料
        if path.startswith("/_matrix/client/v3/rooms/") and path.endswith("/joined_members") and method == "GET":
            if not self._authed():
                return
            room_id = path.split("/rooms/")[1].split("/")[0]
            with LOCK:
                room = INITIAL["rooms"]["join"].get(room_id)
                if room is None:
                    return self._err(404, "M_NOT_FOUND", "Unknown room")
                joined = {
                    e["state_key"]: {"display_name": e["content"].get("displayname")}
                    for e in room["state"]["events"]
                    if e["type"] == "m.room.member" and e["content"].get("membership") == "join"
                }
            return self._json(200, {"joined": joined})
        if path == f"/_matrix/client/v3/profile/{SELF}/avatar_url" and method == "PUT":
            if not self._authed():
                return
            uri = self._json_body().get("avatar_url", "")
            if not uri.startswith(f"mxc://{SERVER}/") or uri.split("/")[-1] not in MEDIA:
                return self._err(400, "M_INVALID_PARAM", "Unknown media")
            with LOCK:
                PROFILE["avatar_url"] = uri
                for room in INITIAL["rooms"]["join"].values():
                    for event in room["state"]["events"]:
                        if event.get("state_key") == SELF and event["type"] == "m.room.member":
                            event["content"]["avatar_url"] = uri
            return self._json(200, {})
        if path.startswith("/_matrix/client/v3/profile/") and method == "GET":
            return self._json(200, PROFILE)

        # ---------- 媒体上传
        if path.endswith("/upload") and method == "POST":
            if not self._authed():
                return
            data = self._body()
            ctype = self.headers.get("Content-Type") or "application/octet-stream"
            with LOCK:
                MEDIA_COUNTER[0] += 1
                mid = f"up{MEDIA_COUNTER[0]}"
                MEDIA[mid] = (data, ctype)
            sys.stderr.write(f"[mock] upload {mid} {len(data)} bytes {ctype}\n")
            return self._json(200, {"content_uri": f"mxc://{SERVER}/{mid}"})

        # ---------- 测试注入：模拟「别人发来一条消息」（仅本地 mock 用，不带鉴权）
        if path == "/_mock/send" and method == "POST":
            b = self._json_body()
            room = b.get("room") or f"!lobby:{SERVER}"
            sender = b.get("sender") or f"@lin:{SERVER}"
            body = b.get("body") or "测试消息"
            msgtype = b.get("msgtype") or "m.text"
            # push_content=false 时模拟服务端 event_id_only（推送不带 content，客户端需靠 sync 取正文）
            with_content = bool(b.get("push_content", True))
            with LOCK:
                EVENT_COUNTER[0] += 1
                now = int(time.time() * 1000)
                content = {"msgtype": msgtype, "body": body}
                for field in ("m.mentions", "format", "formatted_body"):
                    if field in b:
                        content[field] = b[field]
                evt = ev(f"$push_{EVENT_COUNTER[0]}", "m.room.message", sender, content, now)
                PENDING.append((room, {
                    "timeline": {"events": [evt], "limited": False},
                    "ephemeral": {"events": []},
                    "unread_notifications": {"notification_count": 1, "highlight_count": 0},
                }))
            sys.stderr.write(f"[mock] inject room={room} sender={sender} body={body!r} push_content={with_content}\n")
            threading.Thread(target=deliver_push, args=(room, evt, with_content), daemon=True).start()
            return self._json(200, {"event_id": evt["event_id"]})

        # ---------- 推送器注册（Matrix Client-Server：POST/GET /pushers/set）
        if path == "/_matrix/client/v3/pushers/set" and method == "POST":
            if not self._authed():
                return
            b = self._json_body()
            with LOCK:
                for p in (b.get("pushers") or []):
                    pushkey = p.get("pushkey") or ""
                    app_id = p.get("app_id") or ""
                    kind = p.get("kind")
                    PUSHERS[:] = [q for q in PUSHERS if not (q.get("pushkey") == pushkey and q.get("app_id") == app_id)]
                    if kind is not None:
                        PUSHERS.append({
                            "app_id": app_id, "pushkey": pushkey, "kind": kind,
                            "data": p.get("data") or {},
                            "app_display_name": p.get("app_display_name"),
                            "device_display_name": p.get("device_display_name"),
                            "lang": p.get("lang"),
                        })
                        sys.stderr.write(f"[mock] pusher SET app={app_id} pushkey={pushkey} gateway={(p.get('data') or {}).get('url')}\n")
                    else:
                        sys.stderr.write(f"[mock] pusher DELETE app={app_id} pushkey={pushkey}\n")
            return self._json(200, {})
        if path == "/_matrix/client/v3/pushers" and method == "GET":
            if not self._authed():
                return
            with LOCK:
                snapshot = [dict(p) for p in PUSHERS]
            return self._json(200, {"pushers": snapshot})

        return self._err(404, "M_UNRECOGNIZED", f"Unknown endpoint: {method} {path}")


if __name__ == "__main__":
    PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 8008
    BASE = sys.argv[2] if len(sys.argv) > 2 else f"http://{SERVER}:{PORT}"
    LEGACY = len(sys.argv) > 3 and sys.argv[3] == "legacy"
    bind = "127.0.0.1" if urlparse(BASE).hostname in ("127.0.0.1", "localhost") else "0.0.0.0"
    srv = ThreadingHTTPServer((bind, PORT), Handler)
    print(f"Mock Matrix homeserver on http://{bind}:{PORT} (client: {BASE})")
    srv.serve_forever()
