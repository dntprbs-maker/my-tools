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
        self.fetch = self.enterContext(patch.object(app,'fetch'))
        now = datetime.now(timezone(timedelta(hours=9)))
        self.day = lambda days: {'postdate': (now-timedelta(days=days)).strftime('%Y%m%d')}
        self.ad = {'keywordList':[
            {'relKeyword':'카페창업','monthlyPcQcCnt':120,'monthlyMobileQcCnt':900},
            {'relKeyword':'카페창업견적','monthlyPcQcCnt':'< 10','monthlyMobileQcCnt':50}
        ]}

    def test_end_to_end(self):
        self.fetch.side_effect = [self.ad, {'items':[self.day(0)]*100},
            {'items':[self.day(29),self.day(30)]}, {'items':[]}]
        result = app.search('카페 창업',1)
        self.assertEqual(result['notes'],'')
        first, second = result['rows']
        self.assertEqual((first['total'],first['b'],first['score']),(1020,101,10))
        self.assertEqual(second['b'],0)
        self.assertIsNone(second['score'])
        calls = self.fetch.call_args_list
        self.assertEqual(calls[0].args[1]['hintKeywords'],'카페창업')
        self.assertEqual([c.args[1]['start'] for c in calls[1:]],[1,101,1])
        self.assertEqual(app.search('카페 창업',1),result)
        self.assertEqual(self.fetch.call_count,4)

    def test_truncation(self):
        self.fetch.return_value={'items':[self.day(1)]*100}
        self.assertIsNone(app.recent('카페'))
        self.assertEqual(self.fetch.call_count,10)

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
