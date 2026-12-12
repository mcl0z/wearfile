import http.client
import json
import threading
import unittest
from unittest.mock import Mock

from baidu_oauth_relay import (BaiduProvider, ProviderError, RelayApp, RelayConfig,
                              make_server, resolve_client_ip)


class RelayTests(unittest.TestCase):
    def setUp(self):
        self.now = 1000.0
        self.provider = Mock()
        self.provider.request_device_code.return_value = {
            'device_code': 'private-device', 'user_code': 'CODE', 'interval': 5,
            'expires_in': 300, 'authorize_url': 'https://openapi.baidu.com/device',
            'qr_image_url': 'https://openapi.baidu.com/qr',
        }
        self.provider.poll_device_token.return_value = {'error': 'authorization_pending'}
        self.config = RelayConfig(app_key='test-key', app_secret='test-secret', port=0)
        self.app = RelayApp(self.config, self.provider, lambda: self.now)

    def start(self):
        code, body = self.app.start_session('192.0.2.1')
        self.assertEqual(code, 200)
        self.assertNotIn('device_code', body)
        self.assertGreaterEqual(len(body['session_secret']), 40)
        return {'session_id': body['session_id'], 'session_secret': body['session_secret']}

    def test_pending_and_interval(self):
        session = self.start()
        self.assertEqual(self.app.poll_session('ip', session)[1]['status'], 'pending')
        self.assertEqual(self.app.poll_session('ip', session)[0], 429)
        self.assertEqual(self.provider.poll_device_token.call_count, 1)
        self.now += 5
        self.assertEqual(self.app.poll_session('ip', session)[0], 200)

    def test_approved_and_repoll(self):
        session = self.start()
        self.provider.poll_device_token.return_value = {'access_token': 'private-access', 'refresh_token': 'private-refresh', 'expires_in': 3600}
        code, result = self.app.poll_session('ip', session)
        self.assertEqual((code, result['status']), (200, 'approved'))
        self.assertEqual(result['token']['access_token'], 'private-access')
        self.assertNotIn('device_code', result)
        self.assertEqual(self.app.poll_session('ip', session)[1]['status'], 'approved')
        self.assertEqual(self.provider.poll_device_token.call_count, 1)

    def test_approved_session_expiry_never_returns_tokens(self):
        session = self.start()
        self.provider.poll_device_token.return_value = {'access_token': 'private-access', 'refresh_token': 'private-refresh', 'expires_in': 3600}
        self.assertEqual(self.app.poll_session('ip', session)[1]['status'], 'approved')
        self.now += 301
        code, result = self.app.poll_session('ip', session)
        self.assertEqual((code, result['status']), (200, 'expired'))
        self.assertNotIn('token', result)

    def test_wrong_secret_and_missing_session(self):
        session = self.start()
        session['session_secret'] = 'wrong'
        self.assertEqual(self.app.poll_session('ip', session)[0], 403)
        self.assertEqual(self.app.poll_session('ip', {})[0], 400)
        self.provider.poll_device_token.assert_not_called()

    def test_denied_and_expired(self):
        for upstream, status in [('access_denied', 'denied'), ('expired_token', 'expired')]:
            with self.subTest(upstream=upstream):
                session = self.start()
                self.provider.poll_device_token.return_value = {'error': upstream}
                self.assertEqual(self.app.poll_session('ip', session)[1]['status'], status)
        session = self.start()
        self.now += 301
        self.assertEqual(self.app.poll_session('ip', session)[1]['status'], 'expired')
        self.app.store.sweep(self.now)
        self.assertEqual(self.app.poll_session('ip', session)[0], 403)

    def test_slow_down(self):
        session = self.start()
        self.provider.poll_device_token.return_value = {'error': 'slow_down'}
        result = self.app.poll_session('ip', session)[1]
        self.assertEqual(result['interval'], 10)
        self.now += 5
        self.assertEqual(self.app.poll_session('ip', session)[0], 429)
        self.now += 5
        self.assertEqual(self.app.poll_session('ip', session)[0], 200)

    def test_upstream_failure_preserves_session(self):
        session = self.start()
        self.provider.poll_device_token.side_effect = ProviderError('upstream_unavailable')
        code, result = self.app.poll_session('ip', session)
        self.assertEqual((code, result['status']), (503, 'pending'))
        self.provider.poll_device_token.side_effect = None
        self.now += 5
        self.assertEqual(self.app.poll_session('ip', session)[1]['status'], 'pending')

    def test_concurrent_poll_is_not_duplicated(self):
        session = self.start()
        entered, released = threading.Event(), threading.Event()
        def blocked(_):
            entered.set()
            released.wait(2)
            return {'error': 'authorization_pending'}
        self.provider.poll_device_token.side_effect = blocked
        worker = threading.Thread(target=lambda: self.app.poll_session('ip', session))
        worker.start()
        try:
            self.assertTrue(entered.wait(2))
            self.assertEqual(self.app.poll_session('ip', session)[0], 429)
            self.assertEqual(self.provider.poll_device_token.call_count, 1)
        finally:
            released.set(); worker.join(3)

    def test_rate_and_capacity(self):
        self.config.max_sessions = 1
        app = RelayApp(self.config, self.provider, lambda: self.now)
        self.assertEqual(app.start_session('ip')[0], 200)
        self.assertEqual(app.start_session('ip')[0], 429)
        for _ in range(10): self.app.start_session('same-ip')
        self.assertEqual(self.app.start_session('same-ip')[0], 429)
        self.assertEqual(self.app.start_session('other-ip')[0], 200)

    def test_refresh(self):
        self.provider.refresh_access_token.return_value = {'access_token': 'new-access', 'expires_in': 100}
        code, result = self.app.refresh('ip', {'refresh_token': 'refresh-value'})
        self.assertEqual(code, 200)
        self.assertEqual(result['refresh_token'], 'refresh-value')
        self.provider.refresh_access_token.return_value = {'error': 'invalid_grant'}
        self.assertEqual(self.app.refresh('ip', {'refresh_token': 'bad-refresh'})[0], 400)
        self.assertEqual(self.app.refresh('ip', {'refresh_token': 'x'})[0], 400)
        self.provider.refresh_access_token.side_effect = ProviderError('upstream_timeout')
        self.assertEqual(self.app.refresh('ip', {'refresh_token': 'valid-length'})[0], 503)

    def test_provider_normalizes_response(self):
        provider = BaiduProvider(self.config)
        provider._post_form = Mock(return_value={'device_code': 'device', 'user_code': 'code',
            'verification_url': 'https://openapi.baidu.com/device', 'qrcode_url': 'https://openapi.baidu.com/qr', 'interval': 5})
        self.assertTrue(provider.request_device_code()['qr_image_url'].startswith('https://'))
        provider._post_form.return_value = {'error': 'invalid_client'}
        with self.assertRaises(ProviderError): provider.request_device_code()

    def test_proxy_trust(self):
        self.assertEqual(resolve_client_ip('192.0.2.1', '198.51.100.1', True), '192.0.2.1')
        self.assertEqual(resolve_client_ip('127.0.0.1', '198.51.100.1', True), '198.51.100.1')

    def test_http_body_bounds_and_routes(self):
        server = make_server(self.config, self.app)
        worker = threading.Thread(target=server.serve_forever, daemon=True); worker.start()
        def request(method, path, body=None, headers=None):
            connection = http.client.HTTPConnection('127.0.0.1', server.server_port, timeout=3)
            connection.request(method, path, body=body, headers=headers or {})
            response = connection.getresponse()
            status, result = response.status, json.loads(response.read())
            connection.close()
            return status, result
        try:
            self.assertEqual(request('GET', '/health')[0], 200)
            self.assertEqual(request('GET', '/oauth/status?session_secret=never-log-this')[0], 405)
            self.assertEqual(request('POST', '/oauth/start', '[]')[0], 400)
            self.assertEqual(request('POST', '/oauth/start', '{bad')[0], 400)
            self.assertEqual(request('POST', '/oauth/start', 'x' * 5000)[0], 413)
            self.assertEqual(request('POST', '/oauth/start', '{}')[0], 200)
            self.assertEqual(request('POST', '/missing', '{}')[0], 404)
        finally:
            server.shutdown(); server.server_close(); worker.join(3)


if __name__ == '__main__':
    unittest.main()
