"""Run with an isolated Compose project and a loopback port."""
import os, subprocess, json, secrets, time, urllib.request, uuid
env = dict(os.environ, COMPOSE_PROJECT_NAME='nordo-'+uuid.uuid4().hex[:10], NORDO_IMAGE='nordo:local', NORDO_BIND='127.0.0.1:19723')
def compose(*args):
    return subprocess.check_output(['docker','compose',*args],env=env).decode().strip()
url='http://127.0.0.1:19723/api/v1/'
def api(path,body=None,token=''):
    headers={'X-Nordo':'1','X-Nordo-Client':'android','Authorization':'Bearer '+token}
    req=urllib.request.Request(url+path,None if body is None else json.dumps(body).encode(),headers)
    return json.load(urllib.request.urlopen(req,timeout=5))
def start():
    compose('up','-d','--force-recreate')
    for _ in range(50):
        try:return api('info')
        except OSError:time.sleep(.2)
    raise RuntimeError('unready')
try:
    assert start()['setup']
    account=api('setup',dict(username='compose',password=secrets.token_urlsafe(),token=compose('exec','-T','nordo','/nordo','setup-token')))
    token=account['token']
    inbox=api('auth/me',token=token)['Inbox']
    op=dict(mutationId=str(uuid.uuid4()),entityId=str(uuid.uuid4()),entityType='task',deviceId=account['deviceId'],operation='create',baseVersion=0,patch=dict(title='persistence',listId=inbox))
    assert api('sync/push',dict(mutations=[op]),token)[0]['entity']['title']=='persistence'
    assert not start()['setup']
    assert any(t['id']==op['entityId'] for t in api('sync/snapshot',token=token)['changes'])
    compose('exec','-T','nordo','/nordo','backup')
    compose('exec','-T','nordo','/nordo','check')
    print('Compose persistence and backup passed')
finally:
    compose('down','--volumes')
