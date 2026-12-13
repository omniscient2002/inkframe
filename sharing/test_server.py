import hashlib
import http.client
import json
import tempfile
import threading
import unittest
from urllib.parse import quote

from sharing.server import PrivateStore, make_server
from sharing import catalog


class PrivateSharingTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        store = PrivateStore(directory.name)
        self.owner = store.create("Family Library")
        self.stranger = store.create("Unrelated Library")
        self.server = make_server(store, 0)
        worker = threading.Thread(target=self.server.serve_forever, daemon=True)
        worker.start()
        self.addCleanup(self.server.server_close)
        self.addCleanup(worker.join)
        self.addCleanup(self.server.shutdown)

    def request(self, method, path, token=None, value=None):
        connection = http.client.HTTPConnection("127.0.0.1", self.server.server_port, timeout=5)
        headers = {"Authorization": f"Bearer {token}"} if token else {}
        body = value if isinstance(value, bytes) or value is None else json.dumps(value)
        try:
            connection.request(method, path, body, headers)
            response = connection.getresponse()
            data = response.read()
            if response.getheader("Content-Type") == "application/json":
                data = json.loads(data)
            return response.status, data
        finally:
            connection.close()

    def read_range(self, path, token, value, etag=None):
        connection = http.client.HTTPConnection("127.0.0.1", self.server.server_port, timeout=5)
        headers = {"Authorization": f"Bearer {token}", "Range": value}
        if etag is not None:
            headers["If-Range"] = etag
        try:
            connection.request("GET", path, headers=headers)
            response = connection.getresponse()
            return response.status, response.getheader("Content-Range"), response.getheader("ETag"), response.read()
        finally:
            connection.close()

    def test_range_resume_uses_version_validator_and_membership(self):
        blob = b"example media bytes"
        status, item = self.request("POST", "/v1/files?name=book.cbz", self.owner, blob)
        self.assertEqual(status, 201)
        path = "/v1/files/" + item["id"]
        tag = '"' + hashlib.sha256(blob).hexdigest() + '"'
        viewer = self.invite("viewer")
        self.assertEqual(self.read_range(path, viewer, "bytes=7-", tag),
                         (206, f"bytes 7-{len(blob) - 1}/{len(blob)}", tag, blob[7:]))
        self.assertEqual(self.read_range(path, viewer, "bytes=7-", '"old"'),
                         (200, None, tag, blob))
        self.assertEqual(self.read_range(path, viewer, "bytes=0-2"), (206, f"bytes 0-2/{len(blob)}", tag, blob[:3]))
        self.assertEqual(self.read_range(path, viewer, "bytes=99-")[0], 416)
        self.assertEqual(self.read_range(path, self.stranger, "bytes=7-", tag)[0], 404)
        member, = self.request("GET", "/v1/members", self.owner)[1]["members"]
        self.request("POST", "/v1/revoke", self.owner, {"id": member["id"]})
        self.assertEqual(self.read_range(path, viewer, "bytes=7-", tag)[0], 401)

    def invite(self, role):
        status, invitation = self.request("POST", "/v1/invitations", self.owner,
                                          {"alias": "Member", "role": role})
        self.assertEqual(status, 200)
        payload = {"invite": invitation["invite"]}
        status, access = self.request("POST", "/v1/redeem", value=payload)
        self.assertEqual(status, 200)
        self.assertEqual(self.request("POST", "/v1/redeem", value=payload)[0], 404)
        return access["token"]

    def test_private_share_download_and_revocation(self):
        viewer = self.invite("viewer")
        contributor = self.invite("contributor")
        blob = b"example media bytes"
        path = "/v1/files?name=" + quote("Test media.cbz")
        self.assertEqual(self.request("POST", path, viewer, blob)[0], 403)
        self.assertEqual(self.request("POST", path, contributor, blob)[0], 201)
        status, listing = self.request("GET", "/v1/files", viewer)
        self.assertEqual(status, 200)
        item, = listing["files"]
        self.assertEqual(item["sha256"], hashlib.sha256(blob).hexdigest())
        path = "/v1/files/" + item["id"]
        self.assertEqual(self.request("GET", path, viewer), (200, blob))
        self.assertEqual(self.request("GET", path, self.stranger)[0], 404)
        self.assertEqual(self.request("GET", path)[0], 401)
        self.assertEqual(self.request("GET", "/v1/files", self.stranger)[1]["files"], [])
        self.assertEqual(self.request("GET", "/v1/members", viewer)[0], 403)
        members = self.request("GET", "/v1/members", self.owner)[1]["members"]
        viewer_id = next(member["id"] for member in members if member["role"] == "viewer")
        self.assertEqual(self.request("POST", "/v1/revoke", self.owner, {"id": viewer_id})[0], 200)
        self.assertEqual(self.request("GET", path, viewer)[0], 401)

    def test_public_catalog_requires_opt_in_and_moderation(self):
        discover = "/v1/public/discover"
        self.assertEqual(self.request("GET", discover)[0], 404)
        self.server.public_catalog = True
        submission = {"title": "Public title", "creator": "Sample creator", "license": "original",
                      "description": "Explicit public description", "evidence": "Private review evidence"}
        contributor = self.invite("contributor")
        self.assertEqual(self.request("POST", "/v1/files?name=private.epub&public_candidate=1",
                                      contributor, b"sample")[0], 403)
        private = self.request("POST", "/v1/files?name=private.epub", self.owner, b"sample")[1]
        self.assertEqual(self.request("POST", "/v1/publications", self.owner,
                                      submission | {"file_id": private["id"]})[0], 404)
        file = self.request("POST", "/v1/files?name=hidden-name.epub&public_candidate=1",
                            self.owner, b"sample")[1]
        self.assertEqual(self.request("POST", "/v1/publications", self.stranger,
                                      submission | {"file_id": file["id"]})[0], 404)
        status, publication = self.request("POST", "/v1/publications", self.owner, submission | {"file_id": file["id"]})
        self.assertEqual(status, 201)
        public_path = "/v1/public/files/" + publication["id"]
        self.assertEqual(self.request("GET", public_path)[0], 404)
        self.assertEqual(self.request("GET", discover)[1]["publications"], [])
        with self.server.store.connect() as db:
            catalog.moderate(db, publication["id"], "approve", "Pilot fixture reviewed.")
        self.assertEqual(self.request("GET", public_path), (200, b"sample"))
        self.assertEqual(self.request("GET", "/v1/files/" + file["id"])[0], 401)
        listing, = self.request("GET", discover + "?q=sample+title")[1]["publications"]
        self.assertEqual(listing["id"], publication["id"])
        self.assertNotIn("evidence", listing)
        self.assertNotIn("file_id", listing)
        self.assertNotIn("hidden-name", json.dumps(listing))
        self.assertEqual(self.request("GET", discover + "?q=%25")[1]["publications"], [])
        self.assertEqual(self.request("POST", public_path + "/report", contributor, {"reason": "Sample report"})[0], 200)
        self.assertEqual(self.request("POST", public_path + "/withdraw", self.stranger)[0], 404)
        self.assertEqual(self.request("POST", public_path + "/withdraw", self.owner)[0], 200)
        self.assertEqual(self.request("GET", public_path)[0], 404)
        self.assertEqual(self.request("GET", discover)[1]["publications"], [])
        self.assertEqual(self.request("GET", "/v1/files/" + file["id"], self.owner), (200, b"sample"))

    def test_owner_can_cancel_unused_invitation(self):
        invite = self.request("POST", "/v1/invitations", self.owner,
                              {"alias": "Member", "role": "viewer"})[1]
        self.assertEqual(self.request("POST", "/v1/revoke", self.owner, {"id": invite["id"]})[0], 200)
        self.assertEqual(self.request("POST", "/v1/redeem", value={"invite": invite["invite"]})[0], 404)

    def test_invalid_filename_and_role_are_rejected(self):
        path = "/v1/files?name=" + quote("../example")
        self.assertEqual(self.request("POST", path, self.owner, b"placeholder")[0], 400)
        self.assertEqual(self.request("POST", "/v1/invitations", self.owner,
                                      {"alias": "Member", "role": []})[0], 400)
        self.assertEqual(self.request("GET", "/v1/files", self.owner)[1]["files"], [])
