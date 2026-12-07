"""Presentation audit using only freshly generated synthetic data and isolated H2."""
import argparse,json,os,subprocess,time
from pathlib import Path
from urllib.request import Request,urlopen
ROOT=Path(__file__).resolve().parents[1]
OUT=ROOT/'data/presentation-audit-release';BASE='http://127.0.0.1:18085/api'
QUESTIONS=[
 '이번 달 지출이 초과된 내역을 알려줘. 어느 카테고리에서 어떤 소비가 문제인지 실제 내역을 기준으로 설명해줘.',
 '이번 달 식비 전체 예산은 6만 원이야. 어제까지 이미 예산을 초과했는지, 실제 거래 내역을 기준으로 알려줘.',
 '그 식비는 어떻게 관리하면 좋을까? 실제로 쓴 내역에서 줄일 만한 소비를 골라줘.',
 '새 구매 상담이야. 쇼핑에서 1만 원짜리 양말을 추가로 사려고 해. AI가 예측한 금액을 넘는다면 식비를 얼마나 줄여야 할지 알려줘. 이번에는 예산이 아니라 AI 예상액과 비교해줘.',
 '새 구매 상담이야. 이번 달 쇼핑 전체 예산은 30만 원이고, 아직 구매하거나 기록하지 않은 35만 원짜리 나이키 운동화를 추가로 사려고 해. 식비를 줄여서 조정한다면 얼마를 줄여야 할까?',
 '그 대신 150만 원짜리 노트북을 추가로 사면 어때? 쇼핑 예산은 같은 30만 원이고 식비만 줄여서 가능한지 비교해줘.'
]

def api(path):
 with urlopen(BASE+path,timeout=3) as r:return json.load(r)
def stream(q):
 req=Request(BASE+'/chat/messages/stream',data=json.dumps({'content':q}).encode(),headers={'Content-Type':'application/json','Accept':'text/event-stream'})
 started=time.monotonic();event='';count=0
 with urlopen(req,timeout=300) as r:
  for raw in r:
   line=raw.decode('utf-8').strip()
   if line.startswith('event:'):event=line[6:].strip()
   elif line.startswith('data:'):
    d=json.loads(line[5:])
    if event=='delta':count+=1
    elif event in ('error','done'):return {'question':q,'event':event,'response':d,'seconds':round(time.monotonic()-started,2),'deltas':count}
 raise RuntimeError('Stream ended early')
def wait(url):
 for _ in range(150):
  try:urlopen(url,timeout=2).close();return
  except Exception:time.sleep(.5)
 raise RuntimeError('Startup timeout')
if __name__=='__main__':
 parser=argparse.ArgumentParser(description=__doc__)
 parser.add_argument('--cases',nargs='+',type=int,choices=range(1,len(QUESTIONS)+1))
 args=parser.parse_args()
 if args.cases:
  QUESTIONS=[q for i,q in enumerate(QUESTIONS,1) if i in args.cases]
  OUT=OUT/('cases-'+'-'.join(map(str,args.cases)))
 OUT.mkdir(parents=True,exist_ok=True)
 subprocess.run(['python',str(ROOT/'scripts/generate_synthetic_data.py'),'--scenario','clear','--output',str(OUT/'seed')],check=True,stdout=subprocess.DEVNULL)
 env={**os.environ,'HF_HOME':str(ROOT/'data/huggingface'),'HF_HUB_OFFLINE':'1'};env.pop('TIMESFM_API_TOKEN',None)
 children=[]
 try:
  with (OUT/'python.log').open('w') as plog,(OUT/'backend.log').open('w') as blog:
   children.append(subprocess.Popen([str(ROOT/'forecast-server/.venv/Scripts/python.exe'),'-m','uvicorn','app:app','--host','127.0.0.1','--port','18083'],cwd=ROOT/'forecast-server',env=env,stdout=plog,stderr=subprocess.STDOUT,creationflags=subprocess.CREATE_NO_WINDOW))
   wait('http://127.0.0.1:18083/health')
   children.append(subprocess.Popen(['java','-jar',str(ROOT/'build/libs/ai-ledger-0.0.1-SNAPSHOT.jar'),'--spring.config.import='+(ROOT/'application-local.properties').as_uri(),'--spring.profiles.active=synthetic','--spring.datasource.url=jdbc:h2:mem:presentation-audit','--app.synthetic.directory='+str(OUT/'seed'),'--server.port=18085','--app.ai.timesfm-url=http://127.0.0.1:18083','--app.ai.timesfm-token=','--app.forecast.worker-enabled=false'],cwd=ROOT,env=env,stdout=blog,stderr=subprocess.STDOUT,creationflags=subprocess.CREATE_NO_WINDOW))
   wait(BASE+'/categories')
   for _ in range(120):
    if api('/settings/history').get('confirmedThrough'):break
    time.sleep(.5)
   report=[]
   for i,q in enumerate(QUESTIONS,1):
    r=stream(q);report.append(r)
    (OUT/'results.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
    ex=r['response'];res=ex.get('result',{})
    print(json.dumps({'case':i,'status':ex.get('status'),'source':res.get('explanationSource'),'intent':res.get('interpretation',{}).get('intent'),'answer':ex.get('assistantMessage',{}).get('content'),'error':ex.get('message'),'seconds':r['seconds']},ensure_ascii=True),flush=True)
 finally:
  for p in reversed(children):
   p.terminate()
   try:p.wait(timeout=20)
   except subprocess.TimeoutExpired:p.kill();p.wait()
