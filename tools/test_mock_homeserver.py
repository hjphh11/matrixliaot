"""Exercise the local Matrix test server on an ephemeral loopback port."""
import json
import threading
import unittest
from http.client import HTTPConnection
from urllib.parse import quote

import mock_homeserver as mock


class RoomTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server = mock.ThreadingHTTPServer(("127.0.0.1", 0), mock.Handler)
        threading.Thread(target=cls.server.serve_forever, daemon=True).start()
        cls.addClassCleanup(cls.server.server_close)
        cls.addClassCleanup(cls.server.shutdown)

    def setUp(self):
        mock.INITIAL = mock.build_initial_sync()
        mock.LOBBY = mock.INITIAL["rooms"]["join"][f"!lobby:{mock.SERVER}"]
        mock.PENDING.clear()
        mock.SYNC_REPLIES.clear()

    def api(self, path, body=None, expected=200, method=None):
        client = HTTPConnection(*self.server.server_address, timeout=5)
        try:
            client.request(method or ("GET" if body is None else "POST"), "/_matrix/client/v3/" + path,
                           None if body is None else json.dumps(body),
                           {"Authorization": "Bearer " + mock.TOKEN})
            response = client.getresponse()
            result = json.load(response)
            self.assertEqual(expected, response.status, result)
            return result
        finally:
            client.close()

    def test_repeat_sync_after_cancelled_join(self):
        rid = f"!teahouse:{mock.SERVER}"
        self.api("join/" + rid, {})
        first = self.api("sync?since=s3")
        self.assertIn(rid, first["rooms"]["join"])
        self.assertEqual(first, self.api("sync?since=s3"))
        self.assertNotIn("rooms", self.api("sync?since=" + first["next_batch"]))

    def test_replies_edits_and_redactions(self):
        base = f"rooms/!lobby:{mock.SERVER}/"
        def send(txn, content):
            return self.api(base + "send/m.room.message/" + txn, content, method="PUT")["event_id"]
        for i, target in enumerate(["$lobby_m4", "$lobby_m5"]):
            body = {"msgtype": "m.text", "body": "好", "m.relates_to": {"m.in_reply_to": {"event_id": target}}}
            eid = send("reply" + str(i), body)
            self.assertEqual(self.api(base + "event/" + eid)["content"], body)
        edit = {"msgtype": "m.text", "body": "* 好的", "m.new_content": {"msgtype": "m.text", "body": "好的"},
                "m.relates_to": {"rel_type": "m.replace", "event_id": eid}}
        self.assertEqual(self.api(base + "event/" + send("edit", edit))["content"], edit)
        self.api(base + "redact/$lobby_m4/x", {}, method="PUT", expected=403)
        self.api(base + "redact/" + eid + "/y", {}, method="PUT")
        self.assertEqual(self.api(base + "event/" + eid)["content"], {})

    def test_sticker_event(self):
        base = f"rooms/!lobby:{mock.SERVER}/"
        body = {"body": "收到", "url": "mxc://test/sticker", "info": {"mimetype": "image/gif", "w": 80, "h": 80}}
        eid = self.api(base + "send/m.sticker/sticker1", body, method="PUT")["event_id"]
        event = self.api(base + "event/" + eid)
        self.assertEqual(event["type"], "m.sticker")
        self.assertEqual(event["content"], body)

    def test_group_invites(self):
        users = ["@lin:example.org", "@yu:example.org"]
        rid = self.api("createRoom", {"name": "夜话", "invite": users, "is_direct": False})["room_id"]
        room = self.api("sync")["rooms"]["join"][rid]
        events = room["state"]["events"]
        self.assertIn("夜话", [e["content"].get("name") for e in events])
        self.assertEqual(users, [e["state_key"] for e in events if e["content"].get("membership") == "invite"])
        self.assertEqual(1, room["summary"]["m.joined_member_count"])
        self.assertFalse(any(rid in ids for ids in self.api("sync")["account_data"]["events"][0]["content"].values()))

    def test_existing_group_invites(self):
        base = f"rooms/!lobby:{mock.SERVER}/"
        invite = {"user_id": "@visitor:example.org"}
        self.api(base + "invite", invite)
        self.api(base + "invite", invite, expected=400)
        self.api(base + "invite", {"user_id": mock.SELF}, expected=400)
        self.api(base + "invite", {"user_id": "@blocked:example.org"}, expected=403)
        self.assertEqual(1, sum(e.get("state_key") == invite["user_id"] and
                                e["content"].get("membership") == "invite" for e in self.api(base + "state")))

    def test_group_without_invites(self):
        body = {"name": "草稿", "invite": []}
        self.assertNotEqual(self.api("createRoom", body), self.api("createRoom", body))
        self.api("createRoom", {"name": " "}, expected=400)
        self.api("createRoom", {"name": "草稿", "invite": [mock.SELF]}, expected=400)

    def test_history_until_end(self):
        room = f"!lobby:{mock.SERVER}"
        token = self.api("sync")["rooms"]["join"][room]["timeline"]["prev_batch"]
        results = []
        while token:
            page = self.api(f"rooms/{room}/messages?dir=b&from={quote(token)}&limit=4")
            self.assertLessEqual(len(page["chunk"]), 4)
            results.extend(e["event_id"] for e in page["chunk"])
            self.assertLessEqual(len(results), len(mock.ARCHIVE))
            self.assertNotEqual(token, page.get("end"))
            token = page.get("end")
        self.assertEqual([e["event_id"] for e in reversed(mock.ARCHIVE)], results)
        self.api(f"rooms/{room}/messages?dir=b&from=invalid", expected=400)
        self.api("rooms/!unknown:example.org/messages?dir=b", expected=403)

    def test_room_settings(self):
        path = f"rooms/!lobby:{mock.SERVER}/state"
        for kind, body in [("m.room.name", {"name": "新房间"}),
                           ("m.room.pinned_events", {"pinned": ["$one", "$two"]}),
                           ("m.room.pinned_events", {"pinned": []}),
                           ("m.room.avatar", {"url": f"mxc://{mock.SERVER}/avatar_lobby"}),
                           ("m.room.power_levels", {"users": {mock.SELF: 100, "@lin:10.0.2.2": 50}})]:
            self.api(path + "/" + kind + "/", body, method="PUT")
            self.assertEqual(body, self.api(path + "/" + kind + "/"))
            state = self.api(path)
            self.assertEqual([body], [e["content"] for e in state if e["type"] == kind])

    def test_avatar_change(self):
        profile = "profile/" + quote(mock.SELF)
        self.addCleanup(mock.PROFILE.pop, "avatar_url", None)
        url = f"mxc://{mock.SERVER}/avatar_lobby"
        self.api(profile + "/avatar_url", {"avatar_url": url}, method="PUT")
        self.assertEqual(url, self.api(profile)["avatar_url"])
        self.api(profile + "/avatar_url", {"avatar_url": "missing"}, expected=400, method="PUT")
        self.assertEqual(url, self.api(profile)["avatar_url"])

    def test_directory_join_leave_rejoin(self):
        for entry in self.api("publicRooms")["chunk"]:
            rid = entry["room_id"]
            with self.subTest(room=rid):
                alias = quote(entry["canonical_alias"], safe="")
                self.assertEqual(rid, self.api("join/" + alias, {})["room_id"])
                self.api(f"rooms/{rid}/leave", {})
                self.assertNotIn(rid, self.api("sync")["rooms"]["join"])
                self.api("join/" + rid, {})
                self.assertIn(rid, self.api("sync?since=s3&timeout=0")["rooms"]["join"])
                members = self.api(f"rooms/{rid}/joined_members")["joined"]
                self.assertEqual(entry["num_joined_members"], len(members))

    def test_invite_does_not_return_after_accepting(self):
        rid = next(iter(self.api("sync")["rooms"]["invite"]))
        self.api("join/" + rid, {})
        rooms = self.api("sync")["rooms"]
        self.assertNotIn(rid, rooms["invite"])
        self.assertIn(rid, rooms["join"])

    def test_direct_room_uses_invited_member(self):
        user = f"@qingwu:{mock.SERVER}"
        rid = self.api("createRoom", {"invite": [user], "is_direct": True})["room_id"]
        members = self.api(f"rooms/{rid}/joined_members")["joined"]
        self.assertEqual({mock.SELF, user}, set(members))
        self.assertIn(rid, self.api("sync")["account_data"]["events"][0]["content"][user])

    def test_unknown_room_is_rejected(self):
        self.api("join/%23missing:example.org", {}, expected=404)


if __name__ == "__main__":
    unittest.main()
