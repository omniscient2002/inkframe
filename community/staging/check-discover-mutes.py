"""Verify topic muting is reversible, account-scoped, and limited to Discover."""
from pathlib import Path
from runpy import run_path

import requests


staging = Path(__file__).resolve().parent
origin = "http://127.0.0.1:18766/"
credentials = dict(line.split("=", 1) for line in
                   (staging.parent / "members.stage.secrets.env").read_text().splitlines())
login = run_path(str(staging / "check-club-access.py"))["login"]


def get(session, path="discover"):
    response = session.get(origin + "inkframe/" + path, timeout=10)
    response.raise_for_status()
    return response.json()


def change(session, operation, topics):
    response = session.post(origin + "inkframe/discover", data={"operation": operation, "topics": ",".join(topics)},
                            headers={"X-CSRF-Token": get(session)["csrf"]}, timeout=10)
    response.raise_for_status()
    return response.json()


with requests.Session() as reader, requests.Session() as collector:
    login(reader, origin, "stage_reader", credentials["stage_reader"])
    login(collector, origin, "stage_collector", credentials["stage_collector"])
    original = get(reader)
    other = get(collector)
    feed = [post["id"] for post in get(reader, "feed")["posts"]]
    name = "Inkframe Pilot · Music"
    try:
        change(reader, "mute-topics", [])
        result = change(reader, "interests", ["music"])
        assert result["clubs"][0]["name"] == name
        muted = change(reader, "mute-topics", ["music"])
        assert muted["mutedTopics"] == ["music"] and muted["selected"] == ["music"]
        assert muted["shareInterests"] == original["shareInterests"]
        assert all(club["name"] != name for club in muted["clubs"])
        assert get(collector)["mutedTopics"] == other["mutedTopics"]
        assert [post["id"] for post in get(reader, "feed")["posts"]] == feed
        assert change(reader, "mute-topics", [])["clubs"][0]["name"] == name
        print("Music muted and restored, interests and Following preserved, and another account unaffected.")
    finally:
        change(reader, "interests", original["selected"])
        change(reader, "mute-topics", original["mutedTopics"])
