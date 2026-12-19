"""Exercises real Keycloak, the gateway, MCP, Feign and Kafka with isolated data."""
from http.server import ThreadingHTTPServer
import json
import os
from pathlib import Path
import sys
import threading
import time
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import Request, urlopen
from uuid import uuid4
from chat_flow import Providers, ACCOUNT, WEB_QUESTION, FOLLOW_UP, REJECTED_QUESTION

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
import run


def login(user):
    form = urlencode(dict(username=user, password='Demo-bank-26!', client_id='ebank-tests',
                          grant_type='password')).encode()
    with urlopen('http://127.0.0.1:8180/realms/ebank/protocol/openid-connect/token', form, timeout=10) as res:
        return json.load(res)['access_token']


def api(token, path, body=None, expected=200, port=8080, method=None):
    headers = {'Content-Type': 'application/json'}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    req = Request(f'http://127.0.0.1:{port}/api/' + path,
                  json.dumps(body).encode() if body is not None else None, headers, method=method)
    try:
        with urlopen(req, timeout=30) as response:
            assert response.status == expected, (path, response.status, expected)
            return json.loads(response.read() or b'null')
    except HTTPError as error:
        assert error.code == expected, (path, error.code, expected, error.read()[:250])


def scenario(server):
    client, other, advisor = map(login, ('salma', 'yassine', 'conseiller'))
    def send(text, chat=101):
        index = len(server.sent)
        server.messages.append((chat, text))
        for _ in range(160):
            if len(server.sent) > index:
                result = server.sent[index]
                assert result['chat_id'] == chat
                return result['text']
            time.sleep(.1)
        raise AssertionError(('missing Telegram reply', index, server.errors))

    for _ in range(25):
        try:
            api(client, 'credit')
            break
        except AssertionError:
            time.sleep(1)
    api(None, 'credit', expected=401)
    api(None, 'credit', expected=401, port=8083)
    api(client, 'credit/dashboard', expected=403)
    api(client, 'analytics', expected=403)
    api(client, 'accounts', expected=403)
    api(client, 'credit', {'amount': -1, 'months': 10}, 400)
    api(client, 'credit', {'amount': 10, 'months': 1.5}, 400)
    web = api(client, 'credit', {'amount': 10000, 'months': 12, 'ownerId': 'forged'}, 201)
    assert web['channel'] == 'ANGULAR' and web['applicant'] == 'salma'
    print('PASS Keycloak roles, anonymous access, validation, authenticated ownership', flush=True)
    assert 'Bienvenue' in send('/start')
    assert 'Associez' in send('/credit')
    code = api(client, 'credit/telegram', {})['code']
    assert 'associé' in send('/lier ' + code)
    assert 'invalide' in send('/lier ' + code, 202)
    assert 'Associez' in send('/statut', 202)
    for action in ('/annuler', '/confirmer'):
        assert 'montant' in send('/credit')
        assert 'durée' in send('32000,50')
        assert '32000.50 MAD sur 36 mois' in send('36')
        assert len(api(client, 'credit')) == 1
        reply = send(action)
        if action == '/annuler':
            assert 'annulée' in reply and 'Aucune' in send('/confirmer')
            assert len(api(client, 'credit')) == 1
    rows = api(advisor, 'credit')
    assert len(rows) == 2 and rows[0]['channel'] == 'TELEGRAM'
    ref = rows[0]['reference']
    assert ref in reply and rows[0]['ownerId'] == web['ownerId']
    assert api(other, 'credit') == []
    api(other, 'credit/' + ref, expected=403)
    api(other, 'credit/' + ref, expected=403, port=8083)
    assert api(advisor, 'credit/dashboard')['pending'] == 2
    assert api(advisor, 'credit/dashboard?to=2000-01-01')['pending'] == 0
    decision = {'status': 'ACCEPTEE', 'reason': 'Dossier complet'}
    path = 'credit/' + ref + '/decision'
    api(client, path, decision, 403)
    api(advisor, path, dict(decision, reason='  '), 400)
    api(advisor, path, decision)
    api(advisor, path, dict(decision, status='REFUSEE'), 409)
    assert api(client, 'credit/' + ref)['status'] == 'ACCEPTEE'
    stats = api(advisor, 'credit/dashboard')
    assert stats['pending'] == stats['accepted'] == 1 and stats['averageSeconds'] >= 0
    assert 'Acceptée' in send('/statut')
    api(advisor, 'credit/' + web['reference'] + '/decision', dict(decision, status='REFUSEE'))
    assert api(advisor, 'credit/dashboard')['refused'] == 1
    assert 'montant' in send('/credit')
    assert 'positif' in send('-1')
    assert 'durée' in send('500')
    assert '360' in send('361')
    assert '/confirmer' in send('12')
    api(client, 'credit/telegram', method='DELETE')
    assert 'modifiée' in send('/confirmer')
    assert len(api(client, 'credit')) == 2
    assert 'Associez' in send('/statut')
    print('PASS real MCP pairing, cancellation, confirmation, status, access control, final decisions and dashboard', flush=True)
    session = str(uuid4())
    def ask(question, expected=200):
        return api(advisor, 'chat', {'conversationId': session, 'message': question}, expected)
    assert 'Salma' in ask(WEB_QUESTION)['answer']
    assert ACCOUNT in ask(FOLLOW_UP)['answer']
    ask(REJECTED_QUESTION, 503)
    assert not server.errors, server.errors
    print('PASS advisor chat, memory, Feign, simulated Gemini', flush=True)
    path = 'accounts/' + ACCOUNT + '/operations'
    api(advisor, path, {'amount': 50000, 'type': 'DEBIT'}, 409)
    for kind, value in [('CREDIT', 42.50), ('DEBIT', 2.25)]:
        api(advisor, path, {'type': kind, 'amount': value}, 201)
    for _ in range(60):
        rows = api(advisor, 'analytics?accountId=' + ACCOUNT)
        if rows and rows[0]['count'] == 2:
            break
        time.sleep(1)
    assert rows and rows[0]['debits'] == 2.25 and rows[0]['credits'] == 42.50, rows
    assert api(advisor, 'accounts/' + ACCOUNT)['account']['balance'] == 45240.25
    print('PASS Kafka Streams totals, invalid debit and account balance', flush=True)


def main():
    with ThreadingHTTPServer(('127.0.0.1', 0), Providers) as server:
        server.messages, server.sent, server.errors = [], [], []
        threading.Thread(target=server.serve_forever, daemon=True).start()
        url = f'http://127.0.0.1:{server.server_port}'
        os.environ['GOOGLE_GEMINI_BASE_URL'] = url
        os.environ['GOOGLE_GENAI_USE_VERTEXAI'] = 'false'
        group = 'ebank-test-' + uuid4().hex[:10]
        extra = {name + '-service': ['--spring.datasource.url=jdbc:h2:mem:' + name]
                 for name in ('customer', 'ebank', 'credit')}
        extra['ebank-service'].append('--bank.kafka.topic=' + group)
        extra['analytics-service'] = ['--bank.kafka.topic=' + group, '--bank.kafka.application=' + group + '-app']
        extra['chatbot-service'] = ['--telegram.bot-token=fixture', '--telegram.api-root=' + url,
                                    '--spring.ai.google.genai.api-key=fixture', '--spring.ai.google.genai.chat.model=fixture']
        try:
            run.serve(extra, lambda: scenario(server))
        finally:
            server.shutdown()


if __name__ == '__main__':
    main()
