import base64, csv, hashlib, hmac, html, io, json, os, re, time, webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from datetime import datetime, timedelta, timezone
from urllib.request import Request, urlopen
from urllib.parse import urlencode
from functools import lru_cache
from concurrent.futures import ThreadPoolExecutor
from threading import Lock

request_lock=Lock()

def fetch(url, params, headers=None, raw=False):
    with urlopen(Request(url+'?'+urlencode(params),headers=headers or {}),timeout=7) as f:
        s=f.read().decode('utf8')
        return s if raw else json.loads(s)

def number(x):
    s=str(x).strip().replace(',','')
    if s in ('','None','-','미확인') or s.startswith('<'): return None
    if not re.fullmatch('[0-9]{1,12}',s): raise ValueError
    return int(s)

def row(k,p=None,m=None,b=None):
    small={key:'< 10' for key,v in [('pcLimit',p),('mobileLimit',m)] if str(v).replace(' ','') in ('<10','10미만')}
    if 'pcLimit' in small: p=None
    if 'mobileLimit' in small: m=None
    p,m,b=map(number,(p,m,b))
    total=None if None in (p,m) else p+m
    score=None if None in (total,b) else round(total/(b+1),2)
    return dict(k=k,p=p,m=m,b=b,total=total,score=score,**small)

def imported(s):
    rows={}
    for a in csv.reader(io.StringIO(s),delimiter='\t' if '\t' in s else ','):
        if not a or not any(x.strip() for x in a): continue
        k=a[0].strip().lstrip('\ufeff')
        if k in ('키워드','연관키워드','검색어'): continue
        if len(a)==3: a.append('')
        if not k or len(k)>80 or len(a) not in (4,7,8,10) or len(rows)>=2000: raise ValueError
        rows[k]=row(k,*a[1:4])
        if len(a)==10:
            if a[8]:
                if not re.fullmatch(r'[0-9]{1,12}(?:[.][0-9]+)?',a[8]): raise ValueError
                rows[k]['demand']=float(a[8])
                if rows[k]['b'] is not None: rows[k]['relative']=round(float(a[8])/(rows[k]['b']+1),5)
            if a[9] in ('한도','1000+') and rows[k]['b'] is None: rows[k]['capped']=a[9]
        if len(a)>=8 and a[7].strip():
            value=a[7].strip().removesuffix('%')
            if not re.fullmatch(r'-?[0-9]{1,12}(?:[.][0-9]+)?',value) or float(value)<-100:
                raise ValueError
            rows[k]['growth']=float(value)
    if not rows: raise ValueError
    return list(rows.values())

def ads(q):
    ts=str(int(time.time()*1000))
    sig=hmac.new(os.environ['NAVER_AD_SECRET'].encode(),(ts+'.GET./keywordstool').encode(),hashlib.sha256)
    headers={'X-Timestamp':ts,'X-API-KEY':os.environ['NAVER_AD_KEY'],'X-Customer':os.environ['NAVER_AD_CUSTOMER'],'X-Signature':base64.b64encode(sig.digest()).decode()}
    data=fetch('https://api.naver.com/keywordstool',dict(hintKeywords=''.join(q.split()),showDetail=1),headers)
    norm=lambda k: ''.join(k.split()).upper()
    data['keywordList'].sort(key=lambda v:norm(v['relKeyword'])!=norm(q))
    return [row(v['relKeyword'],v['monthlyPcQcCnt'],v['monthlyMobileQcCnt']) for v in data['keywordList'][:12]]

def recent(k, today=None):
    today=today or datetime.now(timezone(timedelta(hours=9)))
    limited=today.strftime('%Y%m%d')>='20270125'
    size=20 if limited else 100
    cutoff=(today-timedelta(days=29)).strftime('%Y%m%d')
    headers={'X-NCP-APIGW-API-KEY-ID':os.environ['NAVER_CLIENT_ID'],'X-NCP-APIGW-API-KEY':os.environ['NAVER_CLIENT_SECRET']}
    n=0
    def page(start):
        with request_lock: time.sleep(0.065)
        return fetch('https://naverapihub.apigw.ntruss.com/search/v1/blog',dict(query=k,start=start,display=size,format='json',sort='sim' if limited else 'date'),headers)['items']
    last=None
    for start in range(1,size*10+1,size):
        if not limited and start==101:
            last=page(901)
            if len(last)==100 and last[-1]['postdate']>=cutoff:
                return None
        items=last if start==901 else page(start)
        for v in items:
            if v['postdate']<cutoff:
                if limited: continue
                return n
            n+=1
        if len(items)<size: return n
    return None

def trends(rows):
    end=datetime.now(timezone(timedelta(hours=9))).date()-timedelta(days=1)
    start=end-timedelta(days=27)
    headers={'X-NCP-APIGW-API-KEY-ID':os.environ['NAVER_CLIENT_ID'],
             'X-NCP-APIGW-API-KEY':os.environ['NAVER_CLIENT_SECRET'],'Content-Type':'application/json'}
    for offset in range(1,max(2,len(rows)),4):
        group=rows[:1]+rows[offset:offset+4]
        body=dict(startDate=str(start),endDate=str(end),timeUnit='date',
                  keywordGroups=[dict(groupName=r['k'],keywords=[r['k']]) for r in group])
        req=Request('https://naverapihub.apigw.ntruss.com/search-trend/v1/search',
                    data=json.dumps(body).encode(),headers=headers)
        with urlopen(req,timeout=7) as f:
            results={v['title']:v['data'] for v in json.load(f)['results']}
        anchor=sum(float(v['ratio']) for v in results.get(rows[0]['k'],[]))
        for r in group:
            days={v['period']:float(v['ratio']) for v in results.get(r['k'],[])}
            series=[days.get(str(start+timedelta(days=i))) for i in range(28)]
            if anchor and len(results[rows[0]['k']])==28 and None not in series:
                r['demand']=round(100*sum(series)/anchor,3)
                if r['b'] is not None:
                    r['relative']=round(r['demand']/(r['b']+1),5)
            if None not in series and sum(series[:14])>0:
                r['growth']=round(100*(sum(series[14:])/sum(series[:14])-1),1)

@lru_cache(100)
def search(q,period,advertising=True):
    notes=[]
    if advertising and os.getenv('KEYWORD_AD_MANAGEMENT')=='1':
        try:
            rows=ads(q)
            if not rows: raise ValueError
            source='네이버 검색광고'
            if ''.join(rows[0]['k'].split()).upper()!=''.join(q.split()).upper():
                rows=[row(q)]+rows[:11]
                source+=' · 입력어 수치 미제공'
        except Exception:
            notes.append('검색광고 조회 실패')
    else:
        notes.append('블로그용 · 월 검색량은 자료 가져오기 이용')
    if notes:
        data=fetch('https://ac.search.naver.com/nx/ac',dict(q=q,con=0,frm='nv',ans=2,r_format='json',q_enc='UTF-8',r_enc='UTF-8',st=100))
        rows=[row(k) for k in dict.fromkeys([q]+[v[0] for v in data['items'][0] if v])]
        source='네이버 자동완성'
    if os.getenv('NAVER_CLIENT_ID') and os.getenv('NAVER_CLIENT_SECRET'):
        with ThreadPoolExecutor(max_workers=3) as pool:
            jobs=[pool.submit(recent,r['k']) for r in rows]
            for i,(job,r) in enumerate(zip(jobs,rows)):
                try:
                    r.update(row(r['k'],r['p'],r['m'],job.result()))
                    if rows[i]['b'] is None:
                        rows[i]['capped']='1000+' if datetime.now(timezone(timedelta(hours=9))).strftime('%Y%m%d')<'20270125' else '한도'
                except Exception:
                    if '발행량 일부 조회 실패' not in notes: notes.append('발행량 일부 조회 실패')
        try: trends(rows)
        except Exception: notes.append('검색 추세 조회 실패')
    else: notes.append('블로그·추세 API 미연결')
    return dict(rows=rows,source=source,notes=' · '.join(notes))

@lru_cache(100)
def sample(q,period):
    page=fetch('https://search.naver.com/search.naver',dict(where='blog',query=q),raw=True)
    titles={}
    for url,body in re.findall(r'<a [^>]*href="(https://blog.naver.com/[\w.-]+/\d+)"[^>]*>(.*?)</a>',page,re.S):
        title=html.unescape(re.sub('<.*?>','',body)).replace('새 창 열림','').strip()
        if not title or re.fullmatch(r'[\d. ]+([분일주개월년시간]+ 전)?',title): continue
        titles.setdefault(url,title[:120])
        if len(titles)==10: break
    return list(titles.items())

class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path!='/': return self.send_error(404)
        self.reply(Path(__file__).with_name('index.html').read_bytes(),'text/html; charset=utf-8')
    def reply(self,b,t):
        self.send_response(200)
        self.send_header('Content-Type',t)
        self.send_header('Content-Length',str(len(b)))
        self.end_headers()
        self.wfile.write(b)
    def do_POST(self):
        if self.headers.get('Origin')!=address or self.headers.get('Content-Type')!='application/json': return self.send_error(403)
        try:
            size=int(self.headers['Content-Length'])
            if not 0<size<=1000000: raise ValueError
            q=json.loads(self.rfile.read(size)).strip()
            if self.path=='/import': result=dict(rows=imported(q),source='직접 입력',notes='')
            elif not 0<len(q)<=80: raise ValueError
            elif self.path=='/blog': result=search(q,int(time.time()/3600),False)
            else: result={'/sample':sample,'/search':search}[self.path](q,int(time.time()/3600))
        except Exception:
            result={'error':'키워드, PC, 모바일, 발행량 순서로 4열을 확인하세요. 최대 2,000행입니다.' if self.path=='/import' else '조회하지 못했습니다. 검색어와 연결 상태를 확인하세요.'}
        self.reply(json.dumps(result).encode(),'application/json')

def load_hub():
    if os.getenv('NAVER_CLIENT_ID') and os.getenv('NAVER_CLIENT_SECRET'): return
    try:
        import win32cred
        item=win32cred.CredRead('KeywordCompass/NaverHub',1)
        key,secret=item['UserName'],item['CredentialBlob'].decode('utf-16-le')
        os.environ.update(NAVER_CLIENT_ID=key,NAVER_CLIENT_SECRET=secret)
    except ImportError: return
    except Exception as exc:
        if getattr(exc,'winerror',0)!=1168: raise

def load_ads():
    try:
        import win32cred
        item=win32cred.CredRead('KeywordCompass/NaverAds',1)
        key,secret=json.loads(item['CredentialBlob'].decode('utf-16-le'))
        os.environ.update(NAVER_AD_CUSTOMER=item['UserName'],NAVER_AD_KEY=key,
                          NAVER_AD_SECRET=secret,KEYWORD_AD_MANAGEMENT='1')
    except ImportError: return
    except Exception as exc:
        if getattr(exc,'winerror',0)!=1168: raise

if __name__=='__main__':
    load_ads()
    load_hub()
    server=ThreadingHTTPServer(('127.0.0.1',18770),Handler)
    address='http://127.0.0.1:18770'
    print(address,flush=True)
    if not os.getenv('NO_BROWSER'): webbrowser.open(address)
    server.serve_forever()
