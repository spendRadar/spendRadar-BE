"""Run real TimesFM + isolated synthetic H2 demo and save reviewable API evidence."""
import json, os, subprocess, time
from pathlib import Path
from urllib.request import Request, urlopen
from urllib.error import HTTPError
ROOT=Path(__file__).resolve().parents[1]
OUT=ROOT/'data/timesfm-demo-20261111'
BASE='http://127.0.0.1:18081'

def api(method,path,body=None):
    req=Request(BASE+path,data=None if body is None else json.dumps(body).encode(),method=method,headers={'Content-Type':'application/json'})
    try:
        with urlopen(req,timeout=300) as response: return json.load(response)
    except HTTPError as error:
        detail=error.read().decode()
        raise RuntimeError(f'{path}: {error.code}: {detail}') from error

def wait(url):
    deadline=time.monotonic()+120
    while time.monotonic()<deadline:
        try:
            with urlopen(url,timeout=2): return
        except Exception: time.sleep(.5)
    raise RuntimeError('Startup timeout; inspect demo logs')

if __name__=='__main__':
    env=os.environ.copy(); env['HF_HOME']=str(ROOT/'data/huggingface'); env['HF_HUB_OFFLINE']='1'
    processes=[]
    flags=subprocess.CREATE_NO_WINDOW if os.name=='nt' else 0
    try:
        with (OUT/'python.log').open('w',encoding='utf-8') as plog, (OUT/'backend.log').open('w',encoding='utf-8') as blog:
            processes.append(subprocess.Popen([str(ROOT/'forecast-server/.venv/Scripts/python.exe'),'-m','uvicorn','app:app','--host','127.0.0.1','--port','18083'],cwd=ROOT/'forecast-server',env=env,stdout=plog,stderr=subprocess.STDOUT,creationflags=flags))
            wait('http://127.0.0.1:18083/health')
            processes.append(subprocess.Popen(['java','-jar',str(ROOT/'build/libs/ai-ledger-0.0.1-SNAPSHOT.jar'),'--spring.profiles.active=synthetic','--spring.datasource.url=jdbc:h2:file:./data/timesfm-demo-20261111/ledger','--app.synthetic.directory=data/timesfm-demo-20261111','--server.port=18081','--app.ai.timesfm-url=http://127.0.0.1:18083','--app.ai.timesfm-token=','--app.forecast.worker-enabled=true','--app.ai.timeout-seconds=300'],cwd=ROOT,env=env,stdout=blog,stderr=subprocess.STDOUT,creationflags=flags))
            wait(BASE+'/api/categories')
            expected=json.loads((OUT/'metadata.json').read_text(encoding='utf-8'))['transactionCount']
            deadline=time.monotonic()+120
            while True:
                months=api('GET','/api/transactions')
                count=sum(len(day['transactions']) for month in months for day in month['days'])
                if count==expected: break
                if time.monotonic()>deadline: raise RuntimeError(f'Dataset count mismatch: {count}/{expected}')
                time.sleep(.5)
            (OUT/'db-verification.json').write_text(json.dumps({'transactions':count,'expected':expected,'database':'data/timesfm-demo-20261111/ledger.mv.db'}),encoding='utf-8')
            for month in ('2026-11','2026-12'):
                result=api('POST','/api/forecasts/monthly',{'month':month,'historyStart':'2023-11-11','historyComplete':True})
                assert result['modelId']=='google/timesfm-2.5-200m-pytorch'
                (OUT/f'forecast-{month}.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8')
                print('Real API forecast saved:',month,flush=True)
            deadline=time.monotonic()+300
            while True:
                stored=api('GET','/api/forecasts')
                if len(stored['forecasts'])==2 and all(m['status']=='READY' and not m['stale'] for m in stored['forecasts']): break
                if any(m['status']=='FAILED' for m in stored['forecasts']): raise RuntimeError('Stored forecast failed')
                if time.monotonic()>deadline: raise RuntimeError('Stored forecast timeout')
                time.sleep(1)
            (OUT/'stored-forecasts.json').write_text(json.dumps(stored,ensure_ascii=False,indent=2),encoding='utf-8')
            try:
                chat=api('POST','/api/chat',{'message':'이번 달 식비와 교통비는 최근 평균에 비해 어떨까? 소비를 어떻게 조절하면 좋을지 알려줘.','history':[],'historyStart':'2023-11-11','historyComplete':True})
            except RuntimeError as error:
                chat={'error':str(error)}
            (OUT/'chat-example.json').write_text(json.dumps(chat,ensure_ascii=False,indent=2),encoding='utf-8')
            print('Chat result saved',flush=True)
    finally:
        for process in reversed(processes):
            process.terminate()
            try: process.wait(timeout=20)
            except subprocess.TimeoutExpired: process.kill(); process.wait()
