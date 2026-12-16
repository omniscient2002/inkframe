"""Exercise and time Discover with a real two-hop graph on synthetic staging."""
import json
from pathlib import Path
from runpy import run_path
from statistics import median, quantiles
import subprocess
import time

import requests


staging = Path(__file__).resolve().parent
origin = "http://127.0.0.1:18766/"
credentials = dict(line.split("=", 1) for line in
                   (staging.parent / "members.stage.secrets.env").read_text().splitlines())
login = run_path(str(staging / "check-club-access.py"))["login"]
bootstrap = (staging / "seed-clubs.php").read_text().split("$membership = ", 1)[0]


def php(code):
    return subprocess.check_output(
        ["docker", "exec", "-i", "--user", "www-data", "inkframe-community-stage-humhub-1", "php"],
        input=bootstrap + code, text=True,
    )


def get(session, path):
    response = session.get(origin + "inkframe/" + path, timeout=10)
    response.raise_for_status()
    return response.json()


def follow(session, target, value):
    csrf = get(session, "discover")["csrf"]
    response = session.post(origin + "inkframe/people", headers={"X-CSRF-Token": csrf},
                            data={"id": target["id"], "follow": int(value)}, timeout=10)
    response.raise_for_status()
    assert response.json()["following"] == value


visibility = json.loads(php('echo json_encode([(int)$owner->visibility, (int)$outsider->visibility]);'))
try:
    php('$owner->updateAttributes(["visibility"=>User::VISIBILITY_ALL]); '
        '$outsider->updateAttributes(["visibility"=>User::VISIBILITY_ALL]);')
    with requests.Session() as reader, requests.Session() as collector:
        login(reader, origin, "stage_reader", credentials["stage_reader"])
        login(collector, origin, "stage_collector", credentials["stage_collector"])
        intermediary = get(reader, "people?keyword=Collector")["people"][0]
        target = get(collector, "people?keyword=Admin")["people"][0]
        assert intermediary["name"] == "Stage Collector" and target["name"] == "Sys Admin"

        def candidate():
            return next((card for card in get(reader, "discover")["people"] if card["id"] == target["id"]), None)

        try:
            follow(reader, intermediary, True)
            follow(collector, target, True)
            assert candidate()["reason"] == "Connected through people you follow"
            durations = []
            for _ in range(30):
                started = time.perf_counter()
                assert candidate()
                durations.append((time.perf_counter() - started) * 1000)
            print(f"Loopback Discover, 30 requests, p50 {median(durations):.1f} ms, "
                  f"p95 {quantiles(durations, n=20, method='inclusive')[18]:.1f} ms.")
            php('$outsider->updateAttributes(["visibility"=>User::VISIBILITY_REGISTERED_ONLY]);')
            assert candidate() is None
            php('$outsider->updateAttributes(["visibility"=>User::VISIBILITY_ALL]);')
            follow(collector, target, False)
            assert candidate() is None
            print("The two-hop result vanished when the intermediary became non-public or the follow was removed.")
        finally:
            follow(reader, intermediary, intermediary["following"])
            follow(collector, target, target["following"])
finally:
    php(f'$owner->updateAttributes(["visibility"=>{visibility[0]}]); '
        f'$outsider->updateAttributes(["visibility"=>{visibility[1]}]);')
