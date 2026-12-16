"""Exercise first-time Discover against a disposable account on loopback staging."""
from pathlib import Path
from runpy import run_path
import secrets
import subprocess

import requests


ORIGIN = "http://127.0.0.1:18766/"
DISCOVER = ORIGIN + "inkframe/discover"
CONTAINER = "inkframe-community-stage-humhub-1"
login = run_path(str(Path(__file__).with_name("check-club-access.py")))["login"]


def yii(*args):
    result = subprocess.run(
        ["docker", "exec", CONTAINER, "/app/yii", *args],
        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=30,
    )
    if result.returncode != 0:
        raise RuntimeError(f"Staging command {args[0]} failed for the disposable account.")


def discover(session):
    response = session.get(DISCOVER, timeout=10)
    response.raise_for_status()
    return response.json()


def change(session, operation, **values):
    response = session.post(
        DISCOVER, data={"operation": operation, **values},
        headers={"X-CSRF-Token": discover(session)["csrf"]}, timeout=10,
    )
    response.raise_for_status()
    return response.json()


def main():
    account = "stage_review_" + secrets.token_hex(6)
    password = secrets.token_urlsafe(24)
    yii("user/create", account, account + "@example.invalid", "Stage", "Review")
    try:
        yii("user/set-password", account, password)
        with requests.Session() as reader, requests.Session() as reopened:
            login(reader, ORIGIN, account, password)
            first = discover(reader)
            assert not first["interestsReviewed"]
            assert not first["selected"] and not first["mutedTopics"] and not first["shareInterests"]
            missing_csrf = reader.post(DISCOVER, data={"operation": "skip-interests"}, timeout=10)
            assert missing_csrf.status_code == 400
            assert not discover(reader)["interestsReviewed"]

            assert not change(reader, "mute-topics", topics="music")["interestsReviewed"]
            assert not change(reader, "share-interests", share="1")["interestsReviewed"]
            skipped = change(reader, "skip-interests")
            assert skipped["interestsReviewed"] and skipped["shareInterests"]
            assert skipped["mutedTopics"] == ["music"] and not skipped["selected"]

            login(reopened, ORIGIN, account, password)
            assert discover(reopened)["interestsReviewed"]
            assert change(reopened, "interests", topics="books")["selected"] == ["books"]
            assert change(reader, "skip-interests")["selected"] == ["books"]
            cleared = change(reopened, "interests", topics="")
            assert cleared["interestsReviewed"] and cleared["shareInterests"]
            assert cleared["mutedTopics"] == ["music"] and not cleared["selected"]

        print("Verified default privacy, CSRF, independent preferences, persistent Skip, and stale Skip protection.")
    finally:
        yii("user/delete", account, "--full=1")


if __name__ == "__main__":
    main()
