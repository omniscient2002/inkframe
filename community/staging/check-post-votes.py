"""Verify reversible post vote transitions on the synthetic staging feed."""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from runpy import run_path

import requests


ROOT = Path(__file__).resolve().parent
ORIGIN = "http://127.0.0.1:18766/"
login = run_path(str(ROOT / "check-club-access.py"))["login"]
credentials = dict(line.split("=", 1) for line in
                   (ROOT.parent / "members.stage.secrets.env").read_text().splitlines())


def get_feed(session, **params):
    response = session.get(ORIGIN + "inkframe/feed", params=params, timeout=10)
    response.raise_for_status()
    return response.json()


with requests.Session() as reader, requests.Session() as second:
    for session in (reader, second):
        login(session, ORIGIN, "stage_reader", credentials["stage_reader"])
    initial = get_feed(reader)
    post = next(post for post in initial["posts"] if post["canLike"])
    tokens = {reader: initial["csrf"], second: get_feed(second)["csrf"]}

    def send(session, **data):
        return session.post(ORIGIN + "inkframe/reactions", data={"id": post["id"], **data},
                            headers={"X-CSRF-Token": tokens[session]}, timeout=10)

    def vote(value, session=reader):
        response = send(session, vote=value)
        response.raise_for_status()
        return response.json()

    try:
        assert send(reader, vote="2").status_code == 400
        assert send(reader, vote="1", liked="1").status_code == 400
        neutral = vote(0)["score"]
        with ThreadPoolExecutor(max_workers=2) as pool:
            outcomes = list(pool.map(lambda session: vote(-1, session), (reader, second)))
        assert all(o["vote"] == -1 and o["score"] == neutral - 1 for o in outcomes)
        top = get_feed(reader, sort="top")["posts"]
        assert [(p["score"], p["id"]) for p in top] == sorted(
            ((p["score"], p["id"]) for p in top), reverse=True)
        assert next(p for p in top if p["id"] == post["id"])["vote"] == -1
        up = vote(1)
        assert up["vote"] == 1 and up["liked"] and up["score"] == neutral + 1
        response = send(reader, liked="0")
        response.raise_for_status()
        assert response.json()["vote"] == 0 and response.json()["score"] == neutral
        print("Verified duplicate downvotes, score ordering, vote switching, and legacy like removal.")
    finally:
        vote(post["vote"])
