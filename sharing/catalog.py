"""Moderated catalog for the loopback sharing pilot."""
import re
import secrets
import sqlite3
import time


SCHEMA = """
CREATE TABLE IF NOT EXISTS publication_candidates (file_id TEXT PRIMARY KEY);
CREATE TABLE IF NOT EXISTS publications (
    id TEXT PRIMARY KEY, file_id TEXT NOT NULL UNIQUE, library TEXT NOT NULL,
    title TEXT NOT NULL, creator TEXT NOT NULL, description TEXT NOT NULL,
    license TEXT NOT NULL, evidence TEXT NOT NULL, format TEXT NOT NULL,
    state TEXT NOT NULL CHECK (state IN ('pending', 'published', 'rejected', 'withdrawn')),
    created_at INTEGER NOT NULL, published_at INTEGER
);
CREATE INDEX IF NOT EXISTS public_catalog ON publications(state, published_at DESC, id);
CREATE TABLE IF NOT EXISTS publication_events (
    id INTEGER PRIMARY KEY, publication TEXT NOT NULL, actor TEXT NOT NULL,
    action TEXT NOT NULL, note TEXT NOT NULL, created_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS publication_reports (
    publication TEXT NOT NULL, reporter TEXT NOT NULL, reason TEXT NOT NULL,
    created_at INTEGER NOT NULL, PRIMARY KEY(publication, reporter)
);
"""
PUBLIC_FORMATS = frozenset({"epub", "pdf", "cbz", "mp3", "m4a", "m4b", "flac", "ogg", "opus", "wav", "mp4", "webm"})
LICENSES = frozenset({"original", "authorized", "public-domain", "cc0", "cc-by", "cc-by-sa"})
ID = re.compile(r"[a-f0-9]{32}")


class CatalogError(Exception):
    def __init__(self, status, reason):
        self.status = status
        self.reason = reason


def required_text(payload, key, maximum, optional=False):
    value = payload.get(key, "" if optional else None)
    if not isinstance(value, str):
        raise CatalogError(400, f"Invalid {key}.")
    value = value.strip()
    if (not optional and not value) or len(value) > maximum or any(
        ord(c) < 32 and c not in "\n\t" or 0xD800 <= ord(c) <= 0xDFFF for c in value
    ):
        raise CatalogError(400, f"Invalid {key}.")
    return value


def event(db, publication, actor, action, note=""):
    db.execute(
        "INSERT INTO publication_events(publication,actor,action,note,created_at) VALUES (?,?,?,?,?)",
        (publication, actor, action, note, int(time.time())),
    )


def submit(db, library, payload):
    file_id = required_text(payload, "file_id", 32)
    if not ID.fullmatch(file_id):
        raise CatalogError(400, "Invalid file ID.")
    title = required_text(payload, "title", 160)
    creator = required_text(payload, "creator", 120)
    description = required_text(payload, "description", 1000, optional=True)
    license_id = required_text(payload, "license", 24)
    evidence = required_text(payload, "evidence", 1000)
    if license_id not in LICENSES:
        raise CatalogError(400, "Choose a supported release license.")
    file = db.execute(
        "SELECT files.name FROM files JOIN publication_candidates ON file_id = files.id "
        "WHERE files.id = ? AND files.library = ?", (file_id, library),
    ).fetchone()
    if not file:
        raise CatalogError(404, "This file was not uploaded as a publication candidate.")
    extension = file["name"].rpartition(".")[2].lower()
    if extension not in PUBLIC_FORMATS:
        raise CatalogError(400, "This format cannot be submitted for public review.")
    identifier = secrets.token_hex(16)
    try:
        db.execute(
            "INSERT INTO publications VALUES (?,?,?,?,?,?,?,?,?,'pending',?,NULL)",
            (identifier, file_id, library, title, creator, description, license_id,
             evidence, extension, int(time.time())),
        )
    except sqlite3.IntegrityError:
        raise CatalogError(409, "A submission already exists for this upload.") from None
    event(db, identifier, "owner", "submit")
    return {"id": identifier, "state": "pending"}


def withdraw(db, library, identifier):
    changed = db.execute(
        "UPDATE publications SET state='withdrawn' WHERE id=? AND library=? AND state IN ('pending','published')",
        (identifier, library),
    ).rowcount
    if not changed:
        raise CatalogError(404, "Publication unavailable.")
    event(db, identifier, "owner", "withdraw")


def moderate(db, identifier, action, note):
    if not ID.fullmatch(identifier) or action not in {"approve", "reject", "remove"}:
        raise CatalogError(400, "Invalid moderation request.")
    note = required_text({"note": note}, "note", 1000)
    required = "published" if action == "remove" else "pending"
    state = {"approve": "published", "reject": "rejected", "remove": "withdrawn"}[action]
    changed = db.execute(
        "UPDATE publications SET state=?, published_at=CASE WHEN ?='published' THEN ? ELSE published_at END "
        "WHERE id=? AND state=?", (state, state, int(time.time()), identifier, required),
    ).rowcount
    if not changed:
        raise CatalogError(409, "The publication is no longer in the expected state.")
    event(db, identifier, "moderator", action, note)


def discover(db, query, before):
    if len(query) > 100 or before and not ID.fullmatch(before):
        raise CatalogError(400, "Invalid search request.")
    params = []
    filters = ["publications.state='published'"]
    for raw in query.split()[:8]:
        term = raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        filters.append("(title LIKE ? ESCAPE '\\' OR creator LIKE ? ESCAPE '\\')")
        params.extend((f"%{term}%", f"%{term}%"))
    if before:
        anchor = db.execute(
            "SELECT published_at FROM publications WHERE id=? AND published_at IS NOT NULL", (before,),
        ).fetchone()
        if not anchor:
            raise CatalogError(400, "Invalid search cursor.")
        filters.append("(published_at,publications.id) < (?,?)")
        params.extend((anchor["published_at"], before))
    rows = db.execute(
        "SELECT publications.id, title, creator, description, license, format, files.bytes, files.sha256 "
        "FROM publications JOIN files ON file_id = files.id WHERE " + " AND ".join(filters) + " ORDER BY published_at DESC, publications.id DESC LIMIT 31", params,
    ).fetchall()
    return {"publications": [dict(row) for row in rows[:30]], "next": rows[29]["id"] if len(rows) > 30 else None}


def download(db, identifier):
    return db.execute(
        "SELECT files.id, files.bytes, files.sha256, publications.title, publications.format "
        "FROM publications JOIN files ON file_id=files.id WHERE publications.id=? AND publications.state='published'",
        (identifier,),
    ).fetchone()


def report(db, identifier, reporter, payload):
    reason = required_text(payload, "reason", 600)
    if not download(db, identifier):
        raise CatalogError(404, "Publication unavailable.")
    db.execute(
        "INSERT INTO publication_reports VALUES (?,?,?,?) "
        "ON CONFLICT(publication,reporter) DO UPDATE SET reason=excluded.reason, created_at=excluded.created_at",
        (identifier, reporter, reason, int(time.time())),
    )
