"""One-time desktop setup. No credentials in files, URLs or console output."""
import json
import secrets
from http.server import HTTPServer, BaseHTTPRequestHandler
import win32cred

import sys
ad='--ads' in sys.argv
target='KeywordCompass/NaverAds' if ad else 'KeywordCompass/NaverHub'
origin='http://127.0.0.1:18768'
token=secrets.token_urlsafe(24)
page="""<!doctype html><meta charset=utf-8><title>키워드 나침반 연결</title>
<style>body{margin:10%;font:18px sans-serif}input,button{display:block;margin:16px;padding:10px}</style>
<h2>키워드 나침반 · 네이버 API 허브</h2>
<p>이 컴퓨터의 Windows 자격 증명 관리자에 저장합니다.</p>
<label>클라이언트 ID<input type=password autocomplete=off id=cid></label>
<label>클라이언트 비밀키<input type=password autocomplete=off id=secret></label>
<button id=store>이 PC에 연결</button><output id=msg></output>
<script>store.onclick=async()=>{
const res=await fetch('/connect',{method:'POST',headers:{'Content-Type':'application/json','X-Setup':'TOKEN'},body:JSON.stringify([cid.value.trim(),secret.value.trim()])});
cid.value=secret.value='';msg.textContent=await res.text()
}</script>"""

if ad:
    page=page.replace('API 허브','검색광고').replace('클라이언트 ID','액세스 라이선스').replace('클라이언트 비밀키','비밀키').replace('<button id=store','<label>광고주 번호<input type=password autocomplete=off id=customer></label><button id=store').replace('secret.value.trim()]','secret.value.trim(),customer.value.trim()]').replace("cid.value=secret.value=", "customer.value=cid.value=secret.value=")
class Setup(BaseHTTPRequestHandler):
    def log_message(self,*args): pass
    def reply(self,content):
        self.send_response(200)
        self.send_header('Content-Type','text/html; charset=utf-8')
        self.send_header('Cache-Control','no-store')
        self.send_header('X-Frame-Options','DENY')
        self.end_headers()
        self.wfile.write(content.encode())
    def do_GET(self):
        if self.path!='/' or 'http://'+self.headers['Host']!=origin:
            return self.send_error(404)
        self.reply(page.replace('TOKEN',token))
    def do_POST(self):
        if (self.path!='/connect' or self.headers.get('Origin')!=origin or
            self.headers.get('X-Setup')!=token or 'http://'+self.headers['Host']!=origin):
            return self.send_error(403)
        try:
            size=int(self.headers['Content-Length'])
            if not 0<size<2048: raise ValueError
            values=json.loads(self.rfile.read(size))
            if ad:
                key,secret,customer=values
                if not customer.isdigit() or len(customer)>16: raise ValueError
            else: key,secret=values
            if key==secret or not all(5<len(v)<256 and v.isascii() and v.isprintable() and ' ' not in v and '*' not in v for v in (key,secret)):
                raise ValueError
            try:
                win32cred.CredRead(target,1)
                return self.reply('기존 항목 보존')
            except Exception as exc:
                if exc.winerror!=1168: raise
            if ad: key,secret=customer,json.dumps([key,secret])
            win32cred.CredWrite(dict(Type=1,TargetName=target,UserName=key,
                CredentialBlob=secret,Persist=2),0)
            saved=win32cred.CredRead(target,1)
            if saved['UserName']!=key or saved['CredentialBlob'].decode('utf-16-le')!=secret:
                raise ValueError
            self.server.done=True
            self.reply('저장 및 재조회 완료')
        except Exception:
            self.reply('저장 실패')
if __name__=='__main__':
    import time
    with HTTPServer(('127.0.0.1',18768),Setup) as server:
        server.done=False
        server.timeout=2
        end=time.monotonic()+600
        while not server.done and time.monotonic()<end: server.handle_request()
