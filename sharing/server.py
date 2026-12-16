"""Loopback-only prototype of Inkframe's private file hosting API."""
import argparse
import contextlib
import hashlib
import json
import re
import secrets
import sqlite3
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

if __package__:
    from . import catalog
else:
    import catalog

SCHEMA = """
PRAGMA journal_mode = WAL;
CREATE TABLE IF NOT EXISTS libraries (id TEXT PRIMARY KEY, name TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS grants (
  token TEXT PRIMARY KEY, library TEXT NOT NULL, role TEXT NOT NULL,
  kind TEXT NOT NULL, expires INTEGER, alias TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS files (
  id TEXT PRIMARY KEY, library TEXT NOT NULL, name TEXT NOT NULL,
  bytes INTEGER NOT NULL, sha256 TEXT NOT NULL
);
"""
MAX_BYTES = 512 * 1024 * 1024
TOKEN = re.compile(r"[A-Za-z0-9_-]{43}")
ROLES = {"viewer", "contributor"}


class Rejected(Exception):
    def __init__(self, status, reason):
        self.status = status
        self.reason = reason


class PrivateStore:
    def __init__(self, root):
        self.root = Path(root)
        self.root.mkdir(mode=0o700, parents=True, exist_ok=True)
        self.objects = self.root / "objects"
        self.objects.mkdir(mode=0o700, exist_ok=True)
        with self.connect() as db:
            db.executescript(SCHEMA + catalog.SCHEMA)

    @contextlib.contextmanager
    def connect(self):
        with contextlib.closing(sqlite3.connect(self.root / "private.sqlite3")) as db:
            db.row_factory = sqlite3.Row
            with db:
                yield db

    @staticmethod
    def digest(token):
        return hashlib.sha256(token.encode("ascii")).hexdigest()

    def issue(self, db, library, alias, role, kind, expires=None):
        token = secrets.token_urlsafe(32)
        digest = self.digest(token)
        db.execute("INSERT INTO grants VALUES (?, ?, ?, ?, ?, ?)",
                   (digest, library, role, kind, expires, alias))
        return token

    def create(self, name):
        library = secrets.token_hex(16)
        with self.connect() as db:
            db.execute("INSERT INTO libraries VALUES (?, ?)", (library, name))
            return self.issue(db, library, "Owner", "owner", "access")

    def authorize(self, db, token, role=None):
        if not TOKEN.fullmatch(token):
            raise Rejected(401, "Valid credentials required.")
        row = db.execute("SELECT * FROM grants WHERE token = ? AND kind = 'access'",
                         (self.digest(token),)).fetchone()
        if row is None:
            raise Rejected(401, "Valid credentials required.")
        if role and row["role"] not in role:
            raise Rejected(403, "This membership does not have access to that action.")
        return row

    def redeem(self, invite):
        if not TOKEN.fullmatch(invite):
            raise Rejected(404, "Invitation unavailable.")
        with self.connect() as db:
            db.execute("BEGIN IMMEDIATE")
            row = db.execute("DELETE FROM grants WHERE token = ? AND kind = 'invite' "
                             "AND expires > ? RETURNING *",
                             (self.digest(invite), int(time.time()))).fetchone()
            if row is None:
                raise Rejected(404, "Invitation unavailable.")
            return self.issue(db, row["library"], row["alias"], row["role"], "access")


class PrivateHandler(BaseHTTPRequestHandler):
    server_version = "InkframePrivatePilot"
    protocol_version = "HTTP/1.0"

    @property
    def store(self):
        return self.server.store

    def setup(self):
        super().setup()
        self.connection.settimeout(30)

    def log_message(self, format, *args):
        pass  # Request paths and credentials are intentionally absent from pilot logs.

    def send_json(self, status, data):
        body = json.dumps(data).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def token(self):
        header = self.headers.get("Authorization", "")
        return header.removeprefix("Bearer ") if header.startswith("Bearer ") else ""

    def length(self, limit):
        if self.headers.get("Transfer-Encoding") or len(self.headers.get_all("Content-Length", [])) != 1:
            raise Rejected(411, "A single Content-Length is required.")
        try:
            size = int(self.headers["Content-Length"])
        except ValueError:
            raise Rejected(400, "Invalid length.") from None
        if not 0 < size <= limit:
            raise Rejected(413, "File or request exceeds the size limit.")
        return size

    def payload(self):
        try:
            value = json.loads(self.rfile.read(self.length(4096)))
        except (ValueError, UnicodeError):
            raise Rejected(400, "Invalid JSON.") from None
        if not isinstance(value, dict):
            raise Rejected(400, "Expected a JSON object.")
        return value

    def do_GET(self):
        self.dispatch("GET")

    def do_POST(self):
        self.dispatch("POST")

    def dispatch(self, method):
        try:
            self.route(method, urlsplit(self.path))
        except (Rejected, catalog.CatalogError) as error:
            self.send_json(error.status, {"error": error.reason})
        except (ConnectionError, TimeoutError):
            self.close_connection = True

    def route(self, method, request):
        if request.path.startswith("/v1/public/") or request.path == "/v1/publications":
            if not self.server.public_catalog:
                raise Rejected(404, "Endpoint unavailable.")
            self.public_route(method, request)
            return
        if (method, request.path) == ("POST", "/v1/redeem"):
            invite = self.payload().get("invite")
            if not isinstance(invite, str):
                raise Rejected(400, "Invitation required.")
            self.send_json(200, {"token": self.store.redeem(invite)})
            return
        if (method, request.path) == ("POST", "/v1/files"):
            query = parse_qs(request.query)
            candidate = query.get("public_candidate") == ["1"]
            if candidate and not self.server.public_catalog:
                raise Rejected(404, "Public submissions are unavailable.")
            self.upload(query.get("name", [""])[0], candidate)
            return
        download = re.fullmatch(r"/v1/files/([a-f0-9]{32})", request.path)
        if method == "GET" and download:
            self.download(download[1])
            return
        with self.store.connect() as db:
            if method == "POST":
                db.execute("BEGIN IMMEDIATE")
            member = self.store.authorize(db, self.token())
            library = member["library"]
            if (method, request.path) == ("GET", "/v1/library"):
                name = db.execute("SELECT name FROM libraries WHERE id = ?", (library,)).fetchone()[0]
                data = {"name": name, "role": member["role"]}
            elif (method, request.path) == ("GET", "/v1/files"):
                after = parse_qs(request.query).get("after", [""])[0]
                rows = db.execute("SELECT id, name, bytes, sha256 FROM files WHERE library = ? "
                                  "AND id > ? ORDER BY id LIMIT 101", (library, after)).fetchall()
                data = {"files": [dict(row) for row in rows[:100]],
                        "next": rows[99]["id"] if len(rows) > 100 else None}
            elif request.path == "/v1/members" and method == "GET":
                self.store.authorize(db, self.token(), {"owner"})
                rows = db.execute("SELECT token AS id, alias, role FROM grants WHERE library = ? "
                                  "AND kind = 'access' AND role != 'owner'", (library,)).fetchall()
                data = {"members": [dict(row) for row in rows]}
            elif request.path == "/v1/invitations" and method == "POST":
                self.store.authorize(db, self.token(), {"owner"})
                data = self.invite(db, library)
            elif request.path == "/v1/revoke" and method == "POST":
                self.store.authorize(db, self.token(), {"owner"})
                identifier = self.payload().get("id")
                if not isinstance(identifier, str):
                    raise Rejected(400, "Membership ID required.")
                removed = db.execute("DELETE FROM grants WHERE token = ? AND library = ? "
                                     "AND role != 'owner'", (identifier, library)).rowcount
                if not removed:
                    raise Rejected(404, "Membership unavailable.")
                data = {"revoked": True}
            else:
                raise Rejected(404, "Endpoint unavailable.")
        self.send_json(200, data)

    def public_route(self, method, request):
        path = request.path
        if method == "GET" and path == "/v1/public/discover":
            query = parse_qs(request.query)
            with self.store.connect() as db:
                data = catalog.discover(db, query.get("q", [""])[0], query.get("before", [""])[0])
            self.send_json(200, data)
            return
        match = re.fullmatch(r"/v1/public/files/([a-f0-9]{32})(/report|/withdraw)?", path)
        if method == "GET" and match and not match[2]:
            with self.store.connect() as db:
                item = catalog.download(db, match[1])
            if not item:
                raise Rejected(404, "Publication unavailable.")
            self.send_file(item, item["title"] + "." + item["format"])
            return
        if method != "POST":
            raise Rejected(404, "Endpoint unavailable.")
        if path == "/v1/publications":
            payload = self.payload()
            with self.store.connect() as db:
                db.execute("BEGIN IMMEDIATE")
                member = self.store.authorize(db, self.token(), {"owner"})
                data = catalog.submit(db, member["library"], payload)
            self.send_json(201, data)
        elif match and match[2] in {"/report", "/withdraw"}:
            payload = self.payload() if match[2] == "/report" else None
            with self.store.connect() as db:
                db.execute("BEGIN IMMEDIATE")
                if payload is not None:
                    member = self.store.authorize(db, self.token())
                    catalog.report(db, match[1], member["token"], payload)
                else:
                    member = self.store.authorize(db, self.token(), {"owner"})
                    catalog.withdraw(db, member["library"], match[1])
            self.send_json(200, {"accepted": True})
        else:
            raise Rejected(404, "Endpoint unavailable.")

    def invite(self, db, library):
        value = self.payload()
        alias = value.get("alias")
        role = value.get("role")
        if not isinstance(alias, str) or not alias.strip() or len(alias) > 80:
            raise Rejected(400, "Enter a member name of up to 80 characters.")
        if not isinstance(role, str) or role not in ROLES:
            raise Rejected(400, "Choose viewer or contributor.")
        token = self.store.issue(db, library, alias.strip(), role, "invite", int(time.time()) + 3600)
        return {"invite": token, "id": self.store.digest(token), "expires_in_seconds": 3600}

    def upload(self, name, candidate=False):
        if not name.strip() or len(name.encode("utf-8")) > 240 or name in {".", ".."} or any(
            char in "/\\" or ord(char) < 32 or ord(char) == 127 for char in name
        ):
            raise Rejected(400, "Invalid file name.")
        size = self.length(MAX_BYTES)
        roles = {"owner"} if candidate else {"owner", "contributor"}
        with self.store.connect() as db:
            member = self.store.authorize(db, self.token(), roles)
        identifier = secrets.token_hex(16)
        path = self.store.objects / identifier
        digest = hashlib.sha256()
        committed = False
        try:
            with path.open("xb") as output:
                remaining = size
                while remaining:
                    block = self.rfile.read(min(remaining, 128 * 1024))
                    if not block:
                        raise Rejected(400, "Upload ended early.")
                    output.write(block)
                    digest.update(block)
                    remaining -= len(block)
            with self.store.connect() as db:
                db.execute("BEGIN IMMEDIATE")
                self.store.authorize(db, self.token(), roles)
                db.execute("INSERT INTO files VALUES (?, ?, ?, ?, ?)",
                           (identifier, member["library"], name, size, digest.hexdigest()))
                if candidate:
                    db.execute("INSERT INTO publication_candidates VALUES (?)", (identifier,))
            committed = True
        finally:
            if not committed:
                path.unlink(missing_ok=True)
        self.send_json(201, {"id": identifier, "bytes": size, "sha256": digest.hexdigest()})

    def download(self, identifier):
        with self.store.connect() as db:
            member = self.store.authorize(db, self.token())
            item = db.execute("SELECT * FROM files WHERE id = ? AND library = ?",
                              (identifier, member["library"])).fetchone()
        if item is None:
            raise Rejected(404, "File unavailable.")
        self.send_file(item, item["name"])

    def send_file(self, item, display_name):
        from urllib.parse import quote
        size = item["bytes"]
        etag = '"' + item["sha256"] + '"'
        start, end = 0, size - 1
        ranged = False
        requested_range = self.headers.get("Range")
        if_range = self.headers.get("If-Range")
        if requested_range and (if_range is None or if_range == etag):
            match = re.fullmatch(r"bytes=([0-9]{0,20})-([0-9]{0,20})", requested_range)
            if match and (match[1] or match[2]):
                if match[1]:
                    start = int(match[1])
                    if match[2]:
                        end = min(end, int(match[2]))
                else:
                    start = max(0, size - int(match[2]))
                if start > end:
                    self.send_response(416)
                    self.send_header("Content-Range", f"bytes */{size}")
                    self.send_header("Content-Length", "0")
                    self.send_header("Cache-Control", "no-store")
                    self.end_headers()
                    return
                ranged = True
        with (self.store.objects / item["id"]).open("rb") as source:
            remaining = end - start + 1
            source.seek(start)
            self.send_response(206 if ranged else 200)
            self.send_header("Content-Type", "application/octet-stream")
            self.send_header("Content-Disposition", "attachment; filename*=UTF-8''" + quote(display_name, safe=""))
            self.send_header("X-Content-Type-Options", "nosniff")
            self.send_header("Cache-Control", "no-store")
            self.send_header("ETag", etag)
            self.send_header("Accept-Ranges", "bytes")
            self.send_header("Content-Length", str(remaining))
            if ranged:
                self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
            self.end_headers()
            while remaining:
                block = source.read(min(128 * 1024, remaining))
                if not block:
                    break
                self.wfile.write(block)
                remaining -= len(block)



def make_server(store, port, public_catalog=False):
    server = ThreadingHTTPServer(("127.0.0.1", port), PrivateHandler)
    server.store = store
    server.public_catalog = public_catalog
    return server


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--data", type=Path, default=Path("private-data"))
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("create").add_argument("name")
    serve = commands.add_parser("serve")
    serve.add_argument("--port", type=int, default=8765)
    serve.add_argument("--enable-public-catalog", action="store_true")
    commands.add_parser("review-queue")
    review = commands.add_parser("moderate")
    review.add_argument("id")
    review.add_argument("action", choices=["approve", "reject", "remove"])
    review.add_argument("note")
    args = parser.parse_args()
    store = PrivateStore(args.data)
    if args.command == "create":
        print(store.create(args.name))
    elif args.command == "review-queue":
        with store.connect() as db:
            rows = db.execute(
                "SELECT id,title,creator,license,evidence,state, "
                "(SELECT count(*) FROM publication_reports WHERE publication=publications.id) AS reports "
                "FROM publications WHERE state='pending' OR (state='published' AND reports>0) "
                "ORDER BY created_at,id LIMIT 100"
            ).fetchall()
            print(json.dumps([dict(row) for row in rows], indent=2))
    elif args.command == "moderate":
        try:
            with store.connect() as db:
                db.execute("BEGIN IMMEDIATE")
                catalog.moderate(db, args.id, args.action, args.note)
        except catalog.CatalogError as error:
            parser.exit(1, error.reason + "\n")
    else:
        with make_server(store, args.port, args.enable_public_catalog) as server:
            print(f"Private pilot listening on http://127.0.0.1:{server.server_port}", flush=True)
            server.serve_forever()


if __name__ == "__main__":
    main()
