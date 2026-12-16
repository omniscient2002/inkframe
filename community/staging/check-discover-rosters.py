"""Verify public roster recommendations against the synthetic loopback project."""
from pathlib import Path
from runpy import run_path
import json
import subprocess

import requests
from bs4 import BeautifulSoup
base='http://127.0.0.1:18766/'
community = Path(__file__).resolve().parents[1]
creds=dict(line.split('=',1) for line in (community / 'members.stage.secrets.env').read_text().splitlines())
login=run_path(str(community / 'staging/check-club-access.py'))['login']
prefix=(community / 'staging/seed-clubs.php').read_text().split('$membership = ',1)[0]+"""
$space = Space::findOne(['url'=>'inkframe-stage-open-club','created_by'=>$owner->id]);
if (!$space) throw new RuntimeException('Missing synthetic open club.');
"""
def php(body):
    return subprocess.check_output(['docker','exec','-i','--user','www-data','-e','INKFRAME_FIXTURE_MEMBERSHIP=grant','inkframe-community-stage-humhub-1','php'],input=prefix+body,text=True)
original=json.loads(php('echo json_encode([$space->visibility,$outsider->visibility,$space->settings->get("hideMembers"),$space->isMember($reader->id),$space->isMember($outsider->id)]);'))
with requests.Session() as r:
    login(r,base,'stage_reader',creds['stage_reader'])
    def get(path):
        res=r.get(base+'inkframe/'+path,timeout=8)
        if not res.ok:
            print(BeautifulSoup(res.text,'html.parser').get_text(' ',strip=True)[:400])
        assert res.ok,(path,res.status_code); return res.json()
    person=get('people?keyword=Collector')['people'][0]
    prefs=get('discover')['selected']
    def post(path,**body):
        res=r.post(base+'inkframe/'+path,data=body,headers={'X-CSRF-Token':get('discover')['csrf']},timeout=8)
        assert res.ok,(path,res.status_code)
    def follow(value): post('people',id=person['id'],follow=int(value))
    def ours(data): return next((x for x in data['clubs'] if x['name']=='Inkframe Stage Open Club'),None)
    try:
        php('$space->updateAttributes(["visibility"=>Space::VISIBILITY_ALL]); $outsider->updateAttributes(["visibility"=>User::VISIBILITY_ALL]); $space->settings->set("hideMembers",false); $space->removeMember($reader->id); $space->addMember($outsider->id, 1, true);')
        post('discover',operation='interests',topics='')
        follow(True)
        assert ours(get('discover'))['reason']=='People you follow are members'
        print('Followed member connection verified')
        php('$space->settings->set("hideMembers",true);')
        hidden_roster_card = ours(get('discover'))
        assert hidden_roster_card is None or hidden_roster_card['reason'] != 'People you follow are members'
        php('$space->settings->set("hideMembers",false); $space->addMember($reader->id, 1, true);')
        follow(False)
        matches=get('discover')['people']
        assert any(x['id']==person['id'] and x['reason']=='Shares a public club with you' for x in matches)
        print('Shared public roster verified')
        php('$space->settings->set("hideMembers",true);')
        assert not any(x['id']==person['id'] for x in get('discover')['people'])
        print('Both ranking signals disappeared with a hidden roster')
    finally:
        php(f'$space->updateAttributes(["visibility"=>{int(original[0])}]); $outsider->updateAttributes(["visibility"=>{int(original[1])}]); $space->settings->set("hideMembers",{json.dumps(original[2])});'+
            ''.join(f'$space->{"addMember" if original[index] else "removeMember"}(${actor}->id);' for index,actor in [(3,'reader'),(4,'outsider')]))
        follow(person['following'])
        post('discover',operation='interests',topics=','.join(prefs))
