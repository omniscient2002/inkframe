"""Verify that private interests affect only the account that chose them."""
from pathlib import Path
from runpy import run_path

import requests


staging = Path(__file__).resolve().parent
origin = "http://127.0.0.1:18766/"
endpoint = origin + "inkframe/discover"
credentials = dict(line.split("=", 1) for line in
                   (staging.parent / "members.stage.secrets.env").read_text().splitlines())
login = run_path(str(staging / "check-club-access.py"))["login"]


def discover(session):
    response = session.get(endpoint, timeout=10)
    response.raise_for_status()
    return response.json()


def save(session, topics, share):
    response = session.post(endpoint, data={"operation": "interests", "topics": ",".join(topics), "share": int(share)},
                            headers={"X-CSRF-Token": discover(session)["csrf"]}, timeout=10)
    response.raise_for_status()
    return response.json()


with requests.Session() as reader, requests.Session() as collector:
    login(reader, origin, "stage_reader", credentials["stage_reader"])
    login(collector, origin, "stage_collector", credentials["stage_collector"])
    original = [(session, discover(session)) for session in (reader, collector)]

    def reader_sees_collector():
        return any(card["name"] == "Stage Collector" and card["reason"] == "Shares your interest in Comics"
                   for card in discover(reader)["people"])

    try:
        private = save(reader, ["comics"], False)
        assert private["selected"] == ["comics"] and private["shareInterests"] is False
        assert save(collector, ["comics"], False)["shareInterests"] is False
        assert not reader_sees_collector()
        assert save(collector, ["comics"], True)["shareInterests"] is True
        assert reader_sees_collector()
        save(collector, ["comics"], False)
        assert not reader_sees_collector()
        print("Private preferences remain usable. Opting in enables matching, and opting out removes the signal.")
    finally:
        for session, preferences in original:
            save(session, preferences["selected"], preferences["shareInterests"])
