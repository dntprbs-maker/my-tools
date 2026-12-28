from urllib.request import urlopen
import webbrowser
from pathlib import Path
import runpy

url='http://127.0.0.1:18769/'
try:
    with urlopen(url, timeout=2) as r:
        if '키워드 나침반' in r.read().decode('utf8'):
            webbrowser.open(url)
        else:
            raise RuntimeError('다른 프로그램이 사용 중입니다.')
except OSError:
    runpy.run_path(str(Path(__file__).with_name('app.py')), run_name='__main__')
