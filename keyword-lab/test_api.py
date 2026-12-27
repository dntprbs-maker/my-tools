"""실제 인증 정보나 네트워크를 사용하지 않는 연동 회귀 검사."""
import unittest
from unittest.mock import patch
from datetime import datetime, timedelta, timezone
import app


class Metrics(unittest.TestCase):
    def setUp(self):
        app.search.cache_clear()
        self.addCleanup(app.search.cache_clear)
        self.enterContext(patch.dict(app.os.environ, {
            key: 'test' for key in ('NAVER_AD_SECRET','NAVER_AD_KEY',
                'NAVER_AD_CUSTOMER','NAVER_CLIENT_ID','NAVER_CLIENT_SECRET')
        }))
        self.enterContext(patch.dict(app.os.environ,KEYWORD_AD_MANAGEMENT='1'))
        self.enterContext(patch.object(app,'urlopen'))
        self.enterContext(patch.object(app.json,'load',return_value={'results':[]}))
        self.fetch = self.enterContext(patch.object(app,'fetch'))
        now = datetime.now(timezone(timedelta(hours=9)))
        self.day = lambda days: {'postdate': (now-timedelta(days=days)).strftime('%Y%m%d')}
        self.ad = {'keywordList':[
            {'relKeyword':'카페창업','monthlyPcQcCnt':120,'monthlyMobileQcCnt':900},
            {'relKeyword':'카페창업견적','monthlyPcQcCnt':'< 10','monthlyMobileQcCnt':50}
        ]}

    def test_end_to_end(self):
        with patch.object(app,'datetime') as clock:
            clock.now.return_value=datetime(2026,12,27)
            def reply(url,params,headers):
                if 'hintKeywords' in params: return self.ad
                if params['query']=='카페창업견적': return {'items':[]}
                if params['start']==1: return {'items':[{'postdate':'20261227'}]*100}
                return {'items':[{'postdate':'20261128'},{'postdate':'20261127'}]}
            self.fetch.side_effect=reply
            result = app.search('카페 창업',1)
        self.assertEqual(result['notes'],'')
        first, second = result['rows']
        self.assertEqual((first['total'],first['b'],first['score']),(1020,101,10))
        self.assertEqual(second['b'],0)
        self.assertIsNone(second['score'])
        calls = self.fetch.call_args_list
        self.assertEqual(calls[0].args[1]['hintKeywords'],'카페창업')
        self.assertCountEqual([c.args[1]['start'] for c in calls[1:]],[1,901,101,1])
        self.assertEqual(app.search('카페 창업',1),result)
        self.assertEqual(self.fetch.call_count,5)

    def test_hub(self):
        self.fetch.return_value={'items':[{'postdate':'20250101'},{'postdate':'20270124'}]}
        self.assertEqual(app.recent('커피',datetime(2027,1,25)),1)
        url, params, headers=self.fetch.call_args.args
        self.assertEqual(url,'https://naverapihub.apigw.ntruss.com/search/v1/blog')
        self.assertEqual((params['sort'],params['display']),('sim',20))
        self.assertIn('X-NCP-APIGW-API-KEY-ID',headers)
        self.fetch.return_value={'items':[{'postdate':'20270124'}]*20}
        self.assertIsNone(app.recent('커피',datetime(2027,1,25)))

    def test_truncation(self):
        self.fetch.return_value={'items':[self.day(1)]*100}
        self.assertIsNone(app.recent('카페',datetime.now(timezone(timedelta(hours=9))).replace(year=2025,month=12,day=27)))
        self.assertEqual(self.fetch.call_count,2)

    def test_outage(self):
        self.fetch.side_effect=[self.ad,TimeoutError()]
        result=app.search('카페',1)
        self.assertIn('실패',result['notes'])
        self.assertTrue(all(r['score'] is None for r in result['rows']))

    def test_autocomplete(self):
        self.fetch.side_effect=[TimeoutError(), {'items':[[['카페'],['카페추천']]]},
            {'items':[]},{'items':[self.day(1)]}]
        result=app.search('카페',1)
        self.assertEqual([r['b'] for r in result['rows']],[0,1])
        self.assertTrue(all(r['total'] is None for r in result['rows']))

    def test_growth(self):
        end=datetime.now(timezone(timedelta(hours=9))).date()-timedelta(days=1)
        data=[dict(period=str(end-timedelta(days=i)),ratio=30 if i<14 else 20) for i in range(28)]
        app.json.load.return_value={'results':[dict(title='커피',data=data),dict(title='꽃',data=data[:-1])]}
        rows=[app.row('커피',b=9),app.row('꽃')]
        app.trends(rows)
        self.assertEqual(rows[0]['growth'],50)
        self.assertEqual(rows[0]['relative'],10)
        self.assertNotIn('growth',rows[1])

    def test_blog_only(self):
        with patch.dict(app.os.environ,KEYWORD_AD_MANAGEMENT='0'), patch.object(app,'ads') as ad:
            self.fetch.side_effect=[{'items':[[]]},{'items':[]}]
            app.search('홈카페',2)
            ad.assert_not_called()
