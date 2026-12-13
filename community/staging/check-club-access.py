"""Exercise HumHub web permissions with independent sessions on loopback staging."""
import argparse
import json
import subprocess
from pathlib import Path
from urllib.parse import urljoin

import requests
from bs4 import BeautifulSoup


def login(session, base, username, password):
    response = session.get(urljoin(base, "user/auth/login"), timeout=10)
    response.raise_for_status()
    for _ in range(2):
        form = BeautifulSoup(response.text, "html.parser").select_one('form[action*="/user/auth/"]')
        if form is None:
            raise RuntimeError("HumHub sign-in form missing")
        data = {
            field["name"]: field.get("value", "")
            for field in form.select("input[name]")
            if field.get("type") != "checkbox"
        }
        for key in data:
            if "username" in key.lower():
                data[key] = username
            elif "password" in key.lower():
                data[key] = password
        response = session.post(urljoin(response.url, form["action"]), data=data, timeout=10)
        response.raise_for_status()
        if "/user/auth/" not in response.url:
            return
    raise RuntimeError(f"Sign-in failed for {username}")


def check_access(session, base, role, fixtures, visible):
    for audience, post in fixtures.items():
        response = session.get(urljoin(base, f"content/perma?id={int(post['id'])}"), timeout=10)
        if response.status_code >= 500:
            raise RuntimeError(f"{role} / {audience}: staging returned HTTP {response.status_code}")
        should_see = audience in visible
        status_ok = response.status_code == 200 if should_see else (
            response.status_code in (401, 403, 404) or "/user/auth/login" in response.url
        )
        if not status_ok or (post["message"] in response.text) != should_see:
            raise RuntimeError(f"{role} / {audience}: unexpected access, HTTP {response.status_code}, {response.url}")
        print(f"{role} / {audience}: {'visible' if should_see else 'denied'}")
        if "attachment" in post:
            attachment = post["attachment"]
            download = session.get(urljoin(base, "file/file/download"),
                                   params=attachment["query"], timeout=10)
            if should_see:
                allowed = download.status_code == 200 and download.content == attachment["body"].encode()
            else:
                allowed = (
                    download.status_code in (401, 403, 404) or "/user/auth/login" in download.url
                ) and attachment["body"].encode() not in download.content
            if not allowed:
                raise RuntimeError(f"{role} / attachment: unexpected access, HTTP {download.status_code}")
            print(f"{role} / attachment: {'downloaded' if should_see else 'denied'}")
            if "id" in attachment:
                native = session.get(urljoin(base, "inkframe/discussion/attachment"),
                                     params={"id": post["id"], "file": attachment["id"]},
                                     timeout=10, allow_redirects=False)
                if should_see:
                    assert native.status_code == 200 and native.content == attachment["body"].encode()
                    assert "no-store" in native.headers["Cache-Control"]
                    if "open" in fixtures:
                        mismatched = session.get(urljoin(base, "inkframe/discussion/attachment"),
                                                 params={"id": fixtures["open"]["id"], "file": attachment["id"]},
                                                 timeout=10, allow_redirects=False)
                        assert mismatched.status_code == 404
                else:
                    assert native.status_code in (401, 403, 404)
                    assert attachment["body"].encode() not in native.content
                print(f"{role} / native attachment: {'downloaded' if should_see else 'denied'}")


def check_native_directory(session, base, role, fixtures, visible):
    response = session.get(urljoin(base, "inkframe/clubs"), timeout=10, allow_redirects=False)
    expected_status = 401 if role == "guest" else 200
    if response.status_code != expected_status or "no-store" not in response.headers.get("Cache-Control", ""):
        raise RuntimeError(f"{role} / native directory: unexpected HTTP {response.status_code} or cache policy")
    if role != "guest":
        clubs = response.json()["clubs"]
        for audience, fixture in fixtures.items():
            shown = any(f"/s/{fixture['slug']}/" in club["url"] for club in clubs)
            if shown != (audience in visible):
                raise RuntimeError(f"{role} / native directory: unexpected {audience} club visibility")
    print(f"{role} / native directory: correct visibility")


def check_native_posts(session, base, role, fixtures, visible, club_ids):
    for audience, post in fixtures.items():
        response = session.get(urljoin(base, "inkframe/clubs/posts"), params={"id": club_ids[audience]},
                               timeout=10, allow_redirects=False)
        expected = 401 if role == "guest" else (200 if audience in visible else 404)
        if response.status_code != expected or "no-store" not in response.headers.get("Cache-Control", ""):
            raise RuntimeError(f"{role} / native {audience} posts: unexpected status or cache policy")
        if post["message"] in response.text and audience not in visible:
            raise RuntimeError(f"{role} / native {audience} posts: hidden fixture disclosed")
        if expected == 200:
            found = next((item for item in response.json()["posts"] if item["text"] == post["message"]), None)
            if found is None or found["membersOnly"] != (audience == "invite"):
                raise RuntimeError(f"{role} / native {audience} posts: wrong fixture or audience label")
        print(f"{role} / native {audience} posts: correct visibility")
        roster = session.get(urljoin(base, "inkframe/clubs/members"),
                             params={"id": club_ids[audience]}, timeout=10, allow_redirects=False)
        roster_expected = 404 if expected == 200 and not response.json()["canViewMembers"] else expected
        assert roster.status_code == roster_expected and "no-store" in roster.headers.get("Cache-Control", "")
        if roster_expected == 200 and role.startswith("stage_reader") and audience == "invite":
            assert any(member["author"] == "Stage Reader" and member["authorProfile"]["id"] > 0
                       for member in roster.json()["members"])
        print(f"{role} / native {audience} roster: correct visibility")


def check_native_feed(session, base, role, fixtures, expect_invite):
    response = session.get(urljoin(base, "inkframe/feed"), timeout=10, allow_redirects=False)
    expected_status = 401 if role == "guest" else 200
    if response.status_code != expected_status or "no-store" not in response.headers.get("Cache-Control", ""):
        raise RuntimeError(f"{role} / following feed: unexpected status or cache policy")
    if (fixtures["invite"]["message"] in response.text) != expect_invite:
        raise RuntimeError(f"{role} / following feed: wrong private post visibility")
    if fixtures["open"]["message"] in response.text:
        raise RuntimeError(f"{role} / following feed: included an unfollowed club")
    print(f"{role} / following feed: correct subscriptions and visibility")


def check_reactions(session, base, role, post_id, allowed):
    endpoint = urljoin(base, "inkframe/reactions")
    feed = session.get(urljoin(base, "inkframe/feed"), timeout=10)
    feed.raise_for_status()
    data = feed.json()
    csrf = {"X-CSRF-Token": data["csrf"]}

    def react(value, headers):
        return session.post(endpoint, data={"id": post_id, "liked": str(int(value))},
                            headers=headers, timeout=10, allow_redirects=False)

    if not allowed:
        response = react(True, csrf)
        if response.status_code != 404:
            raise RuntimeError(f"{role} / react to private post: expected 404, received {response.status_code}")
        print(f"{role} / react to private post: denied")
        return

    original = next(post for post in data["posts"] if post["id"] == post_id)
    missing_csrf = react(not original["liked"], {})
    if missing_csrf.status_code != 400:
        raise RuntimeError("A reaction without the CSRF token should fail")
    try:
        for value in (not original["liked"], original["liked"]):
            expected_count = original["likes"] if value == original["liked"] else original["likes"] + (1 if value else -1)
            for _ in range(2):
                response = react(value, csrf)
                response.raise_for_status()
                body = response.json()
                if body["liked"] != value or body["likes"] != expected_count:
                    raise RuntimeError(f"{role} / react: a repeated request changed the result")
    finally:
        react(original["liked"], csrf).raise_for_status()
    print(f"{role} / reactions: CSRF enforced and repeated requests preserve the count")


def check_publishing(session, base, role, club_id, allowed):
    endpoint = urljoin(base, "inkframe/publishing")
    data = {
        "club": club_id,
        "requestId": "337d87a4-9029-48ab-a385-7718bd86c239",
        "audience": "members",
        "title": "Staging composer check",
        "text": "Inkframe composer fixture. A private post with *literal* formatting.",
    }
    feed = session.get(urljoin(base, "inkframe/feed"), timeout=10)
    feed.raise_for_status()
    csrf = {"X-CSRF-Token": feed.json()["csrf"]}

    def publish(values, headers):
        return session.post(endpoint, data=values, headers=headers, timeout=10, allow_redirects=False)

    if not allowed:
        if publish(data, csrf).status_code != 404:
            raise RuntimeError(f"{role} / publishing: expected denial for the private club")
        print(f"{role} / publishing: denied")
        return

    if publish(data, {}).status_code != 400 or publish(data | {"audience": "public"}, csrf).status_code != 403:
        raise RuntimeError("Publishing must require CSRF and reject public posts in the private club")
    first = publish(data, csrf)
    first.raise_for_status()
    retry = publish(data, csrf)
    if retry.status_code != 200 or retry.json() != first.json():
        raise RuntimeError("Retry did not return the same published post")
    if publish(data | {"text": "Changed post"}, csrf).status_code != 409:
        raise RuntimeError("Reusing a request ID with a changed post should fail")
    posts = session.get(urljoin(base, "inkframe/clubs/posts"), params={"id": club_id}, timeout=10).json()["posts"]
    matching = [post for post in posts if post["text"] == data["text"]]
    if len(matching) != 1 or matching[0]["author"] != "Stage Reader" or not matching[0]["membersOnly"]:
        raise RuntimeError("Published post has the wrong author, visibility, text, or count")
    print(f"{role} / publishing: private audience and repeat-safe publishing verified")


def check_discussions(session, base, role, post_id, allowed, parent_id=None):
    endpoint = urljoin(base, f"inkframe/discussion?id={post_id}")
    body = {
        "requestId": "e81910b7-432e-43b4-9c31-bf93335a0436",
        "text": "Synthetic private reply with *literal* punctuation.",
    }
    first = session.get(endpoint, timeout=10, allow_redirects=False)
    if not allowed:
        if first.status_code != 404 or body["text"] in first.text:
            raise RuntimeError(f"{role} / discussion: private replies were not denied")
        csrf = session.get(urljoin(base, "inkframe/feed"), timeout=10).json()["csrf"]
        denied = session.post(endpoint, data=body, headers={"X-CSRF-Token": csrf},
                              timeout=10, allow_redirects=False)
        if denied.status_code != 404:
            raise RuntimeError(f"{role} / discussion: posting a private reply was not denied")
        if parent_id is not None:
            thread = endpoint + "&parent=" + str(parent_id)
            assert session.get(thread, timeout=10, allow_redirects=False).status_code == 404
            assert session.post(thread, data=body, headers={"X-CSRF-Token": csrf},
                                timeout=10, allow_redirects=False).status_code == 404
        print(f"{role} / discussion: reading and replying denied")
        return

    first.raise_for_status()
    native_body = first.json()["post"]
    assert native_body["membersOnly"] and not native_body["truncated"]
    assert native_body["text"].startswith("Inkframe staging fixture invite ")
    headers = {"X-CSRF-Token": first.json()["csrf"]}
    if session.post(endpoint, data=body, timeout=10).status_code != 400:
        raise RuntimeError("A reply without CSRF was accepted")
    published = session.post(endpoint, data=body, headers=headers, timeout=10)
    published.raise_for_status()
    retry = session.post(endpoint, data=body, headers=headers, timeout=10)
    if retry.status_code != 200 or retry.json() != published.json():
        raise RuntimeError("Reply retry created a different result")
    if session.post(endpoint, data=body | {"text": "Changed"}, headers=headers, timeout=10).status_code != 409:
        raise RuntimeError("A changed reply reused an existing request ID")
    replies = session.get(endpoint, timeout=10).json()["comments"]
    matching = [{key: reply[key] for key in ("id", "author", "text")} for reply in replies if reply["text"] == body["text"]]
    if matching != [{"id": published.json()["id"], "author": "Stage Reader", "text": body["text"]}]:
        raise RuntimeError("Wrong author, body, or number of replies")
    thread = endpoint + "&parent=" + str(published.json()["id"])
    nested = {"requestId": "bc5fd60a-4f46-4a37-b48f-10f7af7c636d", "text": "Synthetic nested private reply."}
    assert session.post(thread, data=nested, timeout=10).status_code == 400
    created = session.post(thread, data=nested, headers=headers, timeout=10)
    created.raise_for_status()
    duplicate = session.post(thread, data=nested, headers=headers, timeout=10)
    assert duplicate.status_code == 200 and duplicate.json() == created.json()
    assert session.post(endpoint, data=nested, headers=headers, timeout=10).status_code == 409
    detail = session.get(thread, timeout=10).json()
    assert detail["post"] is None
    author = detail["parent"]["authorProfile"]
    assert author["id"] > 0 and author["url"]
    author_page = session.get(urljoin(base, "inkframe/people/profile"),
                              params={"id": author["id"]}, timeout=10)
    author_page.raise_for_status()
    assert author_page.json()["name"] == detail["parent"]["author"]
    assert {key: detail["parent"][key] for key in matching[0]} == matching[0]
    assert [{key: row[key] for key in ("id", "author", "text")}
            for row in detail["comments"] if row["id"] == created.json()["id"]] == [
        {"id": created.json()["id"], "author": "Stage Reader", "text": nested["text"]}
    ]
    assert all(row["id"] != created.json()["id"] for row in session.get(endpoint, timeout=10).json()["comments"])
    assert session.get(endpoint + "&parent=" + str(created.json()["id"]), timeout=10).status_code == 404
    print(f"{role} / discussion: native threads, CSRF, author, and retry verified")
    return published.json()["id"]


def check_people(session, base, role, profile):
    endpoint = urljoin(base, "inkframe/people")
    profile_endpoint = urljoin(base, "inkframe/people/profile")
    if role == "guest":
        assert session.get(profile_endpoint, params={"id": profile["authorId"]},
                           timeout=10, allow_redirects=False).status_code == 401
        if session.get(endpoint, timeout=10, allow_redirects=False).status_code != 401:
            raise RuntimeError("Guest must not be able to list people")
        print("guest / people: denied")
        return
    if role != "stage_reader":
        return
    directory = session.get(endpoint, params={"keyword": "Collector"}, timeout=10)
    directory.raise_for_status()
    data = directory.json()
    if len(data["people"]) != 1 or "no-store" not in directory.headers.get("Cache-Control", ""):
        raise RuntimeError("Unexpected native people search or cache policy")
    person = data["people"][0]
    if person["id"] != profile["authorId"] or not person["canFollow"]:
        raise RuntimeError("People search did not find the followable fixture account")

    native_profile = session.get(profile_endpoint, params={"id": person["id"]}, timeout=10)
    native_profile.raise_for_status()
    assert "no-store" in native_profile.headers["Cache-Control"]
    assert native_profile.json()["name"] == person["name"]
    assert any(post["id"] == profile["id"] and post["text"] == profile["message"]
               for post in native_profile.json()["posts"])
    headers = {"X-CSRF-Token": data["csrf"]}

    def follow(value, authorization=headers):
        return session.post(endpoint, data={"id": person["id"], "follow": str(int(value))},
                            headers=authorization, timeout=10, allow_redirects=False)

    if follow(not person["following"], {}).status_code != 400:
        raise RuntimeError("A follow request without CSRF was accepted")
    try:
        for value in (True, False):
            for _ in range(2):
                response = follow(value)
                response.raise_for_status()
                if response.json()["following"] != value:
                    raise RuntimeError("A repeated follow request changed the result")
            posts = session.get(urljoin(base, "inkframe/feed"), timeout=10).json()["posts"]
            if any(post["id"] == profile["id"] for post in posts) != value:
                raise RuntimeError("A follow change did not update the native feed")
    finally:
        follow(person["following"]).raise_for_status()
    print("stage_reader / people: search, CSRF, follow retries, and feed updates verified")


def check_membership(session, base, role, fixtures):
    if role != "stage_collector":
        return
    open_club, private_club = fixtures["open"], fixtures["invite"]

    def details():
        response = session.get(urljoin(base, "inkframe/clubs/posts"),
                               params={"id": open_club["spaceId"]}, timeout=10)
        response.raise_for_status()
        return response.json()

    initial = details()
    csrf = {"X-CSRF-Token": initial["csrf"]}

    def change(club, member, headers=csrf):
        return session.post(urljoin(base, "inkframe/membership"),
                            data={"id": club["spaceId"], "member": str(int(member))},
                            headers=headers, timeout=10, allow_redirects=False)

    if change(open_club, True, {}).status_code != 400:
        raise RuntimeError("A club join without CSRF was accepted")
    if change(private_club, True).status_code != 404:
        raise RuntimeError("An outsider could request an invite-only membership")
    try:
        for expected in (True, True, False, False):
            result = change(open_club, expected)
            result.raise_for_status()
            state = details()["membership"]
            if result.json()["member"] != expected or state["member"] != expected:
                raise RuntimeError("Open-club membership was not repeat-safe")
            posts = session.get(urljoin(base, "inkframe/feed"), timeout=10).json()["posts"]
            if any(post["id"] == open_club["id"] for post in posts) != expected:
                raise RuntimeError("An open-club membership change did not update Following")
    finally:
        change(open_club, initial["membership"]["member"]).raise_for_status()
    print("stage_collector / membership: CSRF, invite-only denial, repeat-safe joins and feed changes verified")


def check_blocks(reader, base, credentials, profile):
    def get(session, route, **params):
        return session.get(urljoin(base, route), params=params, timeout=10, allow_redirects=False)

    def change(session, route, token, **values):
        return session.post(urljoin(base, route), data=values, headers={"X-CSRF-Token": token},
                            timeout=10, allow_redirects=False)

    def person(session, keyword):
        data = get(session, "inkframe/people", keyword=keyword).json()
        return data["people"][0], data["csrf"]

    initial = get(reader, "inkframe/blocks").json()
    collector_id = profile["authorId"]
    if any(person["id"] == collector_id for person in initial["people"]):
        raise RuntimeError("Start the synthetic test with Stage Collector unblocked")
    token = initial["csrf"]
    request = lambda blocked, target=collector_id: change(
        reader, "inkframe/blocks", token, id=target, blocked=int(blocked))
    original, reader_csrf = person(reader, "Collector")
    with requests.Session() as collector:
        login(collector, base, "stage_collector", credentials["stage_collector"])
        other, collector_csrf = person(collector, "Reader")

        def follow(session, csrf, target, value):
            response = change(session, "inkframe/people", csrf, id=target, follow=int(value))
            response.raise_for_status()
            assert response.json()["following"] == value

        existing = request(False)
        missing = request(False, 2147483647)
        assert existing.status_code == missing.status_code == 200 and existing.json() == missing.json()
        no_csrf = reader.post(urljoin(base, "inkframe/blocks"), data={"id": collector_id, "blocked": 1}, timeout=10)
        assert no_csrf.status_code == 400
        try:
            follow(reader, reader_csrf, collector_id, True)
            follow(collector, collector_csrf, other["id"], True)
            followed_post = next(row for row in get(reader, "inkframe/feed").json()["posts"]
                                 if row["id"] == profile["id"])
            assert followed_post["authorProfile"]["id"] == collector_id
            for _ in range(2):
                blocked = request(True)
                assert blocked.status_code == 200 and blocked.json()["blocked"]
            assert any(row["id"] == collector_id for row in get(reader, "inkframe/blocks").json()["people"])
            assert not get(reader, "inkframe/people", keyword="Collector").json()["people"]
            assert not get(collector, "inkframe/people", keyword="Reader").json()["people"]
            assert get(reader, "inkframe/people/profile", id=collector_id).status_code == 404
            assert get(collector, "inkframe/people/profile", id=other["id"]).status_code == 404
            assert profile["message"] not in get(reader, "inkframe/feed").text
            assert get(reader, "inkframe/discussion", id=profile["id"]).status_code == 404
            assert change(reader, "inkframe/reactions", token, id=profile["id"], liked=1).status_code == 404
            assert request(False).json()["blocked"] is False
            assert get(reader, "inkframe/people/profile", id=collector_id).status_code == 200
            assert get(reader, "inkframe/discussion", id=profile["id"]).status_code == 200
            assert not person(reader, "Collector")[0]["following"]
            assert not person(collector, "Reader")[0]["following"]
        finally:
            request(False).raise_for_status()
            follow(reader, reader_csrf, collector_id, original["following"])
            follow(collector, collector_csrf, other["id"], other["following"])
    print("stage_reader / blocks: no-op privacy, follow removal, native visibility and interactions verified")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("fixtures", type=Path)
    parser.add_argument("credentials", type=Path)
    parser.add_argument("--port", type=int, default=18766)
    parser.add_argument("--verify-native-directory", action="store_true")
    parser.add_argument("--verify-reactions", action="store_true")
    parser.add_argument("--verify-publishing", action="store_true")
    parser.add_argument("--verify-discussions", action="store_true")
    parser.add_argument("--verify-people", action="store_true")
    parser.add_argument("--verify-membership", action="store_true")
    parser.add_argument("--verify-blocks", action="store_true")
    parser.add_argument("--verify-revocation", action="store_true",
                        help="Revoke and restore the synthetic reader using the local staging container")
    args = parser.parse_args()
    fixtures = json.loads(args.fixtures.read_text())
    if set(fixtures) != {"open", "invite"}:
        raise ValueError("Expected open-club and invite-only fixtures")
    club_ids = {audience: post["spaceId"] for audience, post in fixtures.items()} if args.verify_native_directory else {}
    credentials = dict(line.split("=", 1) for line in args.credentials.read_text().splitlines())
    base = f"http://127.0.0.1:{args.port}/"
    thread_parent = None
    for username, visible in (
        ("guest", set()),
        ("stage_reader", {"open", "invite"}),
        ("stage_collector", {"open"}),
    ):
        with requests.Session() as session:
            if username != "guest":
                login(session, base, username, credentials[username])
            check_access(session, base, username, fixtures, visible)
            if args.verify_native_directory:
                check_native_directory(session, base, username, fixtures, visible)
                check_native_posts(session, base, username, fixtures, visible, club_ids)
                check_native_feed(session, base, username, fixtures, username == "stage_reader")
            if args.verify_reactions and username != "guest":
                check_reactions(session, base, username, fixtures["invite"]["id"], username == "stage_reader")
            if args.verify_publishing and username != "guest":
                check_publishing(session, base, username, fixtures["invite"]["spaceId"], username == "stage_reader")
            if args.verify_discussions and username != "guest":
                parent = check_discussions(session, base, username, fixtures["invite"]["id"],
                                           username == "stage_reader", thread_parent)
                if parent is not None:
                    thread_parent = parent
            if args.verify_people:
                check_people(session, base, username, fixtures["open"]["profilePost"])
            if args.verify_membership:
                check_membership(session, base, username, fixtures)
            if args.verify_blocks and username == "stage_reader":
                check_blocks(session, base, credentials, fixtures["open"]["profilePost"])
            if username == "stage_reader" and args.verify_revocation:
                if args.port != 18766:
                    parser.error("--verify-revocation requires the default local staging port")
                seed = Path(__file__).with_name("seed-clubs.php").read_bytes()

                def set_membership(action):
                    result = subprocess.run(
                        ["docker", "exec", "-i", "--user", "www-data", "-e", f"INKFRAME_FIXTURE_MEMBERSHIP={action}",
                         "inkframe-community-stage-humhub-1", "php"],
                        input=seed, capture_output=True, check=True,
                    )
                    if json.loads(result.stdout) != fixtures:
                        raise RuntimeError("The staging fixtures changed during the membership check")

                try:
                    set_membership("revoke")
                    check_access(session, base, "stage_reader after revocation", fixtures, {"open"})
                    if args.verify_native_directory:
                        check_native_directory(session, base, "stage_reader after revocation", fixtures, {"open"})
                        check_native_posts(session, base, "stage_reader after revocation", fixtures, {"open"}, club_ids)
                        check_native_feed(session, base, "stage_reader after revocation", fixtures, False)
                    if args.verify_reactions:
                        check_reactions(session, base, "stage_reader after revocation", fixtures["invite"]["id"], False, thread_parent)
                    if args.verify_publishing:
                        check_publishing(session, base, "stage_reader after revocation", fixtures["invite"]["spaceId"], False)
                    if args.verify_discussions:
                        check_discussions(session, base, "stage_reader after revocation", fixtures["invite"]["id"], False, thread_parent)
                finally:
                    set_membership("grant")
                check_access(session, base, "stage_reader after restoration", fixtures, {"open", "invite"})
                if args.verify_native_directory:
                    check_native_directory(session, base, "stage_reader after restoration", fixtures, {"open", "invite"})
                    check_native_posts(session, base, "stage_reader after restoration", fixtures, {"open", "invite"}, club_ids)
                    check_native_feed(session, base, "stage_reader after restoration", fixtures, True)


if __name__ == "__main__":
    main()
