"""Exercise signed Discover cursors against disposable clubs on synthetic staging."""
import json
from pathlib import Path
from runpy import run_path
import subprocess
import uuid

import requests


community = Path(__file__).resolve().parents[1]
base = "http://127.0.0.1:18766/inkframe/discover"
origin = "http://127.0.0.1:18766/"
credentials = dict(line.split("=", 1) for line in (community / "members.stage.secrets.env").read_text().splitlines())
login = run_path(str(Path(__file__).with_name("check-club-access.py")))["login"]
bootstrap = Path(__file__).with_name("seed-clubs.php").read_text().split("$membership = ", 1)[0]
prefix = "Inkframe Paging " + uuid.uuid4().hex[:8] + " "
fixture_name = json.dumps(prefix)


def php(code):
    return subprocess.check_output(
        ["docker", "exec", "-i", "--user", "www-data", "inkframe-community-stage-humhub-1", "php"],
        input=bootstrap + code, text=True,
    )


def discover(session, cursor=None):
    return session.get(base, params={} if cursor is None else {"cursor": cursor}, timeout=10)


def check_cursor_expiry():
    php(r"""
$controller = new \inkframe\community\controllers\DiscoverController('discover', $app);
$key = bin2hex(random_bytes(32));
$app->set('request', new \yii\web\Request(['cookieValidationKey' => $key]));
$state = ['user' => (int) $reader->id, 'topics' => [], 'muted' => [], 'page' => 2, 'people' => [], 'clubs' => []];
$read = new ReflectionMethod($controller, 'readCursor');
foreach ([time() - 1 => false, time() + 60 => true] as $expires => $expected) {
    $payload = $state + ['expires' => $expires];
    $signed = Yii::$app->security->hashData(json_encode($payload, JSON_THROW_ON_ERROR), $key);
    $cursor = rtrim(strtr(base64_encode($signed), '+/', '-_'), '=');
    if (($read->invoke($controller, $cursor, $state) !== null) !== $expected) {
        throw new RuntimeException('Incorrect Discover cursor expiry behavior.');
    }
}
""")


check_cursor_expiry()


with requests.Session() as reader, requests.Session() as collector:
    login(reader, origin, "stage_reader", credentials["stage_reader"])
    login(collector, origin, "stage_collector", credentials["stage_collector"])
    baseline = discover(reader).json()
    try:
        php(f"""
for ($number = 1; $number <= 12; $number++) {{
    $space = new Space();
    $space->name = {fixture_name} . $number;
    $space->description = 'Disposable Discover paging test.';
    $space->created_by = $owner->id;
    $space->visibility = Space::VISIBILITY_REGISTERED_ONLY;
    $space->join_policy = Space::JOIN_POLICY_FREE;
    if (!$space->save()) throw new RuntimeException(json_encode($space->errors));
    $post = new Post($space, Content::VISIBILITY_PUBLIC);
    $post->message = 'Synthetic public discussion for pagination.';
    $post->content->created_by = $owner->id;
    if (!$post->save()) throw new RuntimeException(json_encode($post->errors));
}}
""")
        first = discover(reader)
        first.raise_for_status()
        page1 = first.json()
        cursor = page1["next"]
        assert isinstance(cursor, str)
        assert discover(collector, cursor).status_code == 400
        tampered = ("A" if cursor[0] != "A" else "B") + cursor[1:]
        assert discover(reader, tampered).status_code == 400

        second = discover(reader, cursor)
        second.raise_for_status()
        page2 = second.json()
        first_ids = {card["id"] for card in page1["clubs"]}
        assert page2["page"] == 2 and first_ids.isdisjoint(card["id"] for card in page2["clubs"])
        fixture = next(card for card in page2["clubs"] if card["name"].startswith(prefix))
        hidden = int(fixture["id"])
        php(f"""
$space = Space::findOne(['id' => {hidden}, 'created_by' => $owner->id]);
if (!$space || !str_starts_with($space->name, {fixture_name})) throw new RuntimeException('Fixture mismatch.');
$space->updateAttributes(['visibility' => Space::VISIBILITY_NONE]);
""")
        refreshed = discover(reader, cursor)
        refreshed.raise_for_status()
        assert all(card["id"] != hidden for card in refreshed.json()["clubs"])

        new_topics = "film" if baseline["selected"] != ["film"] else "manga"
        response = reader.post(base, data={"operation": "interests", "topics": new_topics},
                               headers={"X-CSRF-Token": baseline["csrf"]}, timeout=10)
        response.raise_for_status()
        assert discover(reader, cursor).status_code == 400
        print("Verified distinct pages, cursor expiry, account binding, tamper detection, interest changes, and fresh club visibility.")
    finally:
        reader.post(base, data={"operation": "interests", "topics": ",".join(baseline["selected"])},
                    headers={"X-CSRF-Token": baseline["csrf"]}, timeout=10).raise_for_status()
        php(f"""
$spaces = Space::find()->where(['created_by' => $owner->id])->andWhere(['like', 'name', {fixture_name}])->all();
foreach ($spaces as $space) {{
    if (str_starts_with($space->name, {fixture_name})) $space->delete();
}}
""")
