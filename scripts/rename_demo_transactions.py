"""Rename synthetic demo data only, preserving amounts, dates and stable seed descriptions."""
import json
from pathlib import Path
from urllib.request import Request, urlopen
from synthetic_names import display_name
ROOT=Path(__file__).resolve().parents[1]

def api(path,body=None):
    req=Request('http://127.0.0.1:8080/api'+path,data=None if body is None else json.dumps(body).encode(),headers={'Content-Type':'application/json'},method='GET' if body is None else 'PATCH')
    with urlopen(req,timeout=30) as response:return json.load(response)

if __name__=='__main__':
    months=api('/transactions')
    rows=[r for m in months for d in m['days'] for r in d['transactions'] if (r.get('description') or '').startswith('[SYNTHETIC]')]
    backup=ROOT/'data/frontend-demo/transaction-names-before.json'
    if not backup.exists():backup.write_text(json.dumps(rows,ensure_ascii=False,indent=2),encoding='utf-8')
    changed=0
    for r in rows:
        name=display_name(r['categoryId'],r['description'])
        if r['name']!=name:
            result=api('/transactions/'+str(r['id']),{'name':name})
            assert result['amount']==r['amount'] and result['date']==r['date']
            changed+=1
    for path in [ROOT/'data/frontend-demo/data/synthetic/transactions.json',ROOT/'data/synthetic/transactions.json',ROOT/'data/timesfm-demo-20261111/transactions.json']:
        if not path.exists():continue
        data=json.loads(path.read_text(encoding='utf-8'))
        for row in data:
            if row.get('description','').startswith('[SYNTHETIC]'):row['name']=display_name(row.get('categoryId',row.get('category')),row['description'])
        path.write_text(json.dumps(data,ensure_ascii=False,indent=2),encoding='utf-8')
    after=api('/transactions');new=[r for m in after for d in m['days'] for r in d['transactions']]
    assert len(new)==sum(len(d['transactions']) for m in months for d in m['days'])
    print('Renamed synthetic transactions:',changed,'; total rows preserved:',len(new))
