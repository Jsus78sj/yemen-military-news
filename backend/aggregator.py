"""Publish a delayed civilian-news edition, never an operational live feed."""
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
from email.utils import parsedate_to_datetime
from hashlib import sha256
from html.parser import HTMLParser
from json import dumps, loads
from pathlib import Path
import calendar
import re
import unicodedata
from urllib.parse import urlsplit, urlunsplit, parse_qsl, urlencode

import feedparser
import requests

ROOT = Path(__file__).resolve().parent.parent
DOCS = ROOT / 'docs'
RULES = loads((ROOT / 'backend/rules.json').read_text())
SOURCES = loads((ROOT / 'backend/sources.json').read_text())
UTC = timezone.utc
MAX_BYTES = 2 * 1024 * 1024


class Text(HTMLParser):
    def __init__(self):
        super().__init__()
        self.parts = []
        self.skip = 0

    def handle_starttag(self, tag, attrs):
        self.skip += tag in ('script', 'style')

    def handle_endtag(self, tag):
        if tag in ('script', 'style'):
            self.skip = max(0, self.skip - 1)

    def handle_data(self, data):
        if not self.skip:
            self.parts.append(data)


def text(value, limit):
    p = Text()
    p.feed(str(value or ''))
    p.close()
    return ' '.join(' '.join(p.parts).split())[:limit]


def normalize(value):
    value = value.casefold().translate(str.maketrans('أإآٱةىؤئ', 'ااااهيوي'))
    value = ''.join(c for c in unicodedata.normalize('NFC', value) if unicodedata.category(c) != 'Mn' and c != 'ـ')
    return ' '.join(re.findall(r'[^\W_]+', value))


def clean_url(value):
    try:
        u = urlsplit(value)
        if u.scheme != 'https' or not u.hostname or u.username or u.password or len(value) > 1800:
            return ''
        query = [(k, v) for k, v in parse_qsl(u.query, max_num_fields=80) if not k.lower().startswith('utm_') and k.lower() not in {'fbclid', 'gclid'}]
        return urlunsplit((u.scheme, u.netloc, u.path or '/', urlencode(query), ''))
    except (ValueError, TypeError, AttributeError):
        return ''


def date(value):
    try:
        if not value:
            return None
        if not isinstance(value, str):
            return datetime.fromtimestamp(calendar.timegm(value), UTC)
        try:
            d = datetime.fromisoformat(value.replace('Z', '+00:00'))
        except ValueError:
            d = datetime.strptime(value, '%Y%m%dT%H%M%SZ') if re.fullmatch(r'\d{8}T\d{6}Z', value) else parsedate_to_datetime(value)
        return d.replace(tzinfo=d.tzinfo or UTC).astimezone(UTC)
    except (ValueError, TypeError, OverflowError):
        return None


def stamp(d):
    return d.isoformat(timespec='seconds').replace('+00:00', 'Z')


def window(now):
    end = now.astimezone(UTC).replace(hour=0, minute=0, second=0, microsecond=0) - timedelta(days=1)
    return end - timedelta(days=1), end


def article(item, source, end):
    title = text(item.get('title'), 220)
    summary = text(item.get('summary'), 240)
    body = f' {normalize(title + " " + summary)} '
    url = clean_url(item.get('link', ''))
    published = date(item.get('published_parsed') or item.get('published'))
    verified_date = item.get('date_verified', True)
    if not (title and url and published and verified_date and end - timedelta(days=21) <= published < end):
        return None
    if not any(normalize(t) in body for t in RULES['civilian']):
        return None
    region = next((i for i, r in RULES['regions'].items() if any(f' {normalize(a)} ' in body for a in r['aliases'])), 'yemen')
    image = next((clean_url(x.get('url', '')) for x in item.get('media_thumbnail', []) + item.get('media_content', []) if clean_url(x.get('url', ''))), '')
    origin = text(item.get('source', {}).get('title') or source['name'], 100)
    return {'id': sha256(url.encode()).hexdigest()[:12], 'title': title, 'summary': summary,
            'source': origin, 'url': url, 'image': image, 'published_at': stamp(published), 'region_id': region,
            'region_name': RULES['regions'].get(region, {}).get('name', 'اليمن'), 'category': 'أخبار مدنية',
            'urgency': 'normal', 'related_sources': []}


def wordpress_items(content):
    payload = loads(content)
    if not isinstance(payload, list):
        raise ValueError('unrecognized_wordpress_feed')
    for post in payload:
        if not isinstance(post, dict):
            continue
        title, excerpt = post.get('title'), post.get('excerpt')
        yield {'title': title.get('rendered', '') if isinstance(title, dict) else '',
               'summary': excerpt.get('rendered', '') if isinstance(excerpt, dict) else '',
               'link': post.get('link', ''), 'published': post.get('date_gmt')}


def fetch(source, end):
    try:
        with requests.get(source['url'], timeout=(8, 8), stream=True, headers={'User-Agent': 'YemenCivilNews/1.0 (public feed reader)'}) as response:
            response.raise_for_status()
            content = bytearray()
            for chunk in response.iter_content(32768):
                content.extend(chunk)
                if len(content) > MAX_BYTES:
                    raise ValueError('response_too_large')
        if source['kind'] == 'gdelt':
            payload = loads(content)
            # GDELT only supplies discovery time, not verified publication time. Keep it out of the edition.
            return [], {'state': 'discovery_only', 'fetched': len(payload.get('articles', [])), 'accepted': 0}
        if source['kind'] == 'wordpress':
            records = list(wordpress_items(content))
            items = [a for i in records if (a := article(i, source, end))]
            return items, {'state': 'ok', 'fetched': len(records), 'accepted': len(items)}
        parsed = feedparser.parse(bytes(content))
        if not parsed.version:
            raise ValueError('unrecognized_feed')
        items = [a for i in parsed.entries if (a := article(i, source, end))]
        return items, {'state': 'ok', 'fetched': len(parsed.entries), 'accepted': len(items)}
    except (ValueError, requests.RequestException) as e:
        status_code = getattr(getattr(e, 'response', None), 'status_code', None)
        return [], {'state': 'error', 'error': type(e).__name__, 'http_status': status_code}


def merge(old, new):
    groups = list(old)
    for item in sorted(new, key=lambda a: a['published_at'], reverse=True):
        tokens = set(normalize(item['title']).split())
        related = None
        for a in groups:
            if item['url'] == a['url'] or any(item['url'] == s['url'] for s in a['related_sources']):
                related = a
                break
            other = set(normalize(a['title']).split())
            if tokens and other and len(tokens & other) / len(tokens | other) > .60 and abs(date(a['published_at']) - date(item['published_at'])) <= timedelta(days=1):
                related = a
                break
        if related is None:
            groups.append(item)
        elif item['url'] != related['url'] and not any(s['url'] == item['url'] for s in related['related_sources']):
            related['related_sources'] = (related['related_sources'] + [{'source': item['source'], 'url': item['url']}])[:12]
    return sorted(groups, key=lambda a: (a['published_at'], a['id']), reverse=True)


def load(path, default):
    return loads(path.read_text()) if path.exists() else default


def write(path, data):
    temp = path.with_suffix('.tmp')
    temp.write_text(dumps(data, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    temp.replace(path)


def run(now, folder=DOCS):
    folder.mkdir(parents=True, exist_ok=True)
    start, end = window(now)
    feed_path = folder / 'feed.json'
    status_path = folder / 'status.json'
    prior = load(feed_path, {})
    previous_status = load(status_path, {}).get('sources', {})
    with ThreadPoolExecutor(max_workers=len(SOURCES)) as pool:
        results = list(pool.map(lambda s: fetch(s, end), SOURCES))
    status = {}
    for s, (_, health) in zip(SOURCES, results):
        last = previous_status.get(s['id'], {}).get('last_success_at')
        status[s['id']] = {'name': s['name'], **health, 'last_success_at': stamp(now) if health['state'] != 'error' else last}
    healthy = any(x['state'] == 'ok' for x in status.values())
    write(status_path, {'checked_at': stamp(now), 'partial': any(x['state'] == 'error' for x in status.values()), 'sources': status})
    if not healthy:
        return False
    old = [a for a in prior.get('articles', []) if end - timedelta(days=21) <= date(a['published_at']) < end]
    all_articles = merge(old, [a for items, _ in results for a in items])
    stats = dict.fromkeys(RULES['regions'], 0)
    for a in all_articles:
        if a['region_id'] in stats and start <= date(a['published_at']) < end:
            stats[a['region_id']] += 1
    write(feed_path, {'updated_at': stamp(now), 'edition_date': start.date().isoformat(), 'region_stats_24h': stats, 'articles': all_articles[:150]})
    return True


if __name__ == '__main__':
    raise SystemExit(0 if run(datetime.now(UTC)) else 1)
