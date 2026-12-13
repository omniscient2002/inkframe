"""Exercise active club retrieval outside the newest candidate pool."""
import json
import subprocess
from pathlib import Path
from runpy import run_path
import uuid
import requests
staging = Path(__file__).resolve().parent
base='http://127.0.0.1:18766/'
login=run_path(str(staging / 'check-club-access.py'))['login']
password=dict(line.split('=',1) for line in (staging.parent / 'members.stage.secrets.env').read_text().splitlines())['stage_reader']
prefix='Inkframe Activity '+uuid.uuid4().hex[:7]+' '
marker=json.dumps(prefix)
bootstrap=(staging / 'seed-clubs.php').read_text().split('$membership = ',1)[0]
def php(code):
    return subprocess.check_output(['docker','exec','-i','--user','www-data','inkframe-community-stage-humhub-1','php'],input=bootstrap+code,text=True)
with requests.Session() as session:
    login(session,base,'stage_reader',password)
    def discover():
        r=session.get(base+'inkframe/discover',timeout=8)
        r.raise_for_status()
        return r.json()
    original=discover()
    def set_topics(topics):
        r=session.post(base+'inkframe/discover',data={'operation':'interests','topics':','.join(topics)},
                       headers={'X-CSRF-Token':original['csrf']},timeout=8)
        r.raise_for_status()
    try:
        set_topics([])
        retired=json.loads(php(f"""
for ($i=0; $i<=51; $i++) {{
    $space=new Space();
    $space->name={marker}.$i;
    $space->description='Disposable recommendation activity check.';
    $space->created_by=$owner->id;
    $space->visibility=Space::VISIBILITY_REGISTERED_ONLY;
    $space->join_policy=Space::JOIN_POLICY_FREE;
    if (!$space->save()) throw new RuntimeException('Could not create fixture.');
    if ($i===0) {{
        $post = new Post($space, Content::VISIBILITY_PUBLIC);
        $post->title='Fixture';
        $post->message='Synthetic public activity retrieval check.';
        $post->content->created_by=$owner->id;
        if (!$post->save()) throw new RuntimeException('Could not publish fixture.');
        echo json_encode((int)$space->id);
    }}
}}
"""))
        cards=discover()['clubs']
        assert any(c['id']==retired and c['reason']=='Recently active discussion' for c in cards)
        assert all(c['id'] == retired or not c['name'].startswith(prefix) for c in cards)
        php(f"""
$space=Space::findOne(['id'=>{retired},'created_by'=>$owner->id]);
if (!$space || !str_starts_with($space->name,{marker})) throw new RuntimeException('Fixture mismatch.');
$space->updateAttributes(['visibility'=>Space::VISIBILITY_NONE]);
""")
        assert all(c['id']!=retired for c in discover()['clubs'])
        print('An established active club outranked 51 newer empty clubs. Making it private removed it.')
    finally:
        php(f"""
$spaces=Space::find()->where(['created_by'=>$owner->id])->andWhere(['like','name',{marker}])->all();
foreach ($spaces as $space) if (str_starts_with($space->name,{marker})) $space->delete();
""")
        set_topics(original['selected'])
