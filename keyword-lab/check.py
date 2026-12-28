from playwright.sync_api import sync_playwright
import app
import threading
from contextlib import contextmanager

@contextmanager
def isolated_server():
    with app.ThreadingHTTPServer(('127.0.0.1',0),app.Handler) as server:
        app.address=f'http://127.0.0.1:{server.server_port}'
        thread=threading.Thread(target=server.serve_forever,daemon=True)
        thread.start()
        try:
            yield app.address
        finally:
            server.shutdown()
            thread.join()

from unittest.mock import patch
assert app.row('a','< 10',100,1)['score'] is None
with patch.dict(app.os.environ, NAVER_CLIENT_ID="test",NAVER_CLIENT_SECRET="test"), patch.object(app,'fetch',return_value={'items':[{'postdate':'20990101'},{'postdate':'20000101'}]}):
    assert app.recent('a')==1
live=app.os.getenv('TEST_LIVE_HUB')=='1'
if live: app.load_hub()
with isolated_server() as url, sync_playwright() as w:
    b=w.chromium.launch(channel='chrome')
    p=b.new_page()
    p.set_default_timeout(90000 if live else 12000)
    p.on('pageerror',lambda e:print(str(e)))
    p.goto(url)
    assert '검색 증감' in p.inner_text('thead')
    assert app.address==url
    p.evaluate("sheet.showModal()")
    p.check('#remember')
    p.fill('#data','캠핑의자,30,200\n입주청소,< 10,90')
    p.click('#apply')
    p.wait_for_function("localStorage.getItem('monthly-v1')!==null")
    p.reload()
    for width,k in [(1250,'캠핑 의자'),(360,'입주청소'),(390,'플라워 클래스')]:
        p.set_viewport_size(dict(width=width,height=800))
        p.fill('#query',k)
        p.press('#query','Enter')
        p.wait_for_function('k=>rows.length>1&&rows[0].k===k',arg=k)
        assert p.evaluate('document.documentElement.scrollWidth<=innerWidth')
        if k=='캠핑 의자': assert p.evaluate("rows[0].total===230")
        if k=='입주청소': assert p.evaluate("rows[0].total===null && rows[0].pcLimit==='< 10'")
        if live:
            print(k,p.evaluate('rows.map(r=>[r.k,r.b,r.growth,r.demand,r.relative,r.capped])'))
            assert p.evaluate('rows.some(r=>r.growth!=null)&&rows.some(r=>r.b!=null||r.capped)')
        p.click('tbody button')
        p.wait_for_selector('#titles a')
        print(k,p.evaluate('[rows.length,view[0].match]'))
        p.keyboard.press('Escape')
    p.get_by_role('button',name='자료 가져오기',exact=True).click()
    p.fill('#data','꽃집,100,50,9\n커피,10,70,0\n캠핑,,20,1')
    p.click('#apply')
    p.wait_for_function('view[0].score===80 && view[1].score===15 && view[2].score===null')
    p.fill('#filter','커피')
    with p.expect_download() as d:p.click('#save')
    assert app.imported(d.value.path().read_text('utf-8-sig'))==[app.row('커피',10,70,0)]
    p.click('#scan')
    p.wait_for_function('view[0].match && !busy')
    p.fill('#query','캠핑 의자')
    p.press('#query','Enter')
    p.wait_for_function("current==='캠핑 의자'")
    p.click('#watch')
    p.wait_for_function('watched()?.date===today()&&!busy',timeout=90000)
    print(p.inner_text('#pick'))
    p.reload()
    assert p.evaluate('watched().date===today()&&!busy')
    p.evaluate("localStorage.setItem(watchKey,JSON.stringify({...watched(),date:'2001-01-01'}))")
    p.reload()
    p.wait_for_function('watched()?.date===today()&&!busy',timeout=90000)
    p.click('#watch')
    assert p.evaluate('!watched()')
    p.route('**/search',lambda route: route.fulfill(json={
        'rows':[dict(app.row('꽃집'),growth=-15),dict(app.row('커피'),growth=36.4)],
        'source':'검증용','notes':''}))
    p.fill('#query','추세 확인')
    p.press('#query','Enter')
    p.wait_for_function("current==='추세 확인'")
    p.select_option('#sort','growth')
    assert p.locator('tbody tr').first.inner_text().startswith('커피')
    assert '36.4%' in p.inner_text('tbody') and '-15%' in p.inner_text('tbody')
    with p.expect_download() as report:
        p.click('#save')
    data=app.imported(report.value.path().read_text('utf-8-sig'))
    assert [r['growth'] for r in data]==[36.4,-15]
    print('OK')
    b.close()
