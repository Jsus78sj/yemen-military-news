import unittest
from datetime import datetime, timedelta
from aggregator import UTC, article, clean_url, merge, normalize, stamp, window, wordpress_items


class DigestTests(unittest.TestCase):
    def setUp(self):
        self.start, self.end = window(datetime(2027, 1, 1, 8, tzinfo=UTC))
        self.source = {'name': 'Test'}

    def sample(self, t, url='https://example.org/a'):
        return article({'title': 'افتتاح مدرسة جديدة في محافظة تعز', 'link': url, 'published': stamp(t)}, self.source, self.end)

    def test_publication_gate(self):
        self.assertEqual(self.start.date().isoformat(), '2026-12-30')
        self.assertIsNone(self.sample(self.end))
        self.assertIsNone(self.sample(self.end + timedelta(days=1)))
        self.assertEqual(self.sample(self.start)['region_id'], 'taiz')

    def test_dedup_related_links(self):
        a = self.sample(self.start)
        b = self.sample(self.start, 'https://example.net/b')
        self.assertEqual(merge([a], [b, b])[0]['related_sources'], [{'source': 'Test', 'url': 'https://example.net/b'}])

    def test_wordpress_keeps_verified_utc_date_and_sanitizes_excerpt(self):
        raw = '[{"title":{"rendered":"New hospital opens"},"excerpt":{"rendered":"<b>Public health</b> report"},"link":"https://example.org/a","date_gmt":"2026-12-30T14:00:00"}]'
        row = article(next(wordpress_items(raw)), self.source, self.end)
        self.assertEqual(row['summary'], 'Public health report')
        self.assertEqual(row['published_at'], '2026-12-30T14:00:00Z')

    def test_input_cleaning(self):
        self.assertEqual(normalize('آمَالٌ'), 'امال')
        self.assertEqual(clean_url('https://example.net/a?utm_campaign=x#z'), 'https://example.net/a')
        self.assertEqual(clean_url('javascript:alert(1)'), '')


if __name__ == '__main__':
    unittest.main()
