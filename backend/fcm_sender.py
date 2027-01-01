"""Send one opt-in national civilian digest per closed edition."""
import os
from datetime import datetime
from aggregator import DOCS, UTC, load, write, window
from json import loads


def send(folder=DOCS):
    feed = load(folder / 'feed.json', {})
    path = folder / 'sent_alerts.json'
    sent = load(path, {'editions': []})
    edition = feed.get('edition_date')
    start, end = window(datetime.now(UTC))
    count = sum(start.isoformat()[:10] == a['published_at'][:10] for a in feed.get('articles', []))
    if edition != start.date().isoformat() or not count or edition in sent['editions']:
        print('No new nonempty edition.')
        return
    value = os.getenv('FIREBASE_SERVICE_ACCOUNT_JSON')
    if not value:
        print(f'Dry-run: national digest for {edition} ({count} articles).')
        return
    import firebase_admin
    from firebase_admin import credentials, messaging

    firebase_admin.initialize_app(credentials.Certificate(loads(value)), {'httpTimeout': 15})
    messaging.send(messaging.Message(topic='daily_digest', data={
        'edition': edition, 'title': 'ملخص أخبار اليمن', 'body': f'{count} خبرًا في نسخة {edition}.'
    }, android=messaging.AndroidConfig(collapse_key='daily_digest')))
    write(path, {'editions': (sent['editions'] + [edition])[-60:]})
    print(f'Digest accepted by FCM: {edition}')


if __name__ == '__main__':
    send()
