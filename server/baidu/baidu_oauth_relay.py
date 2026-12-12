#!/usr/bin/env python3

from __future__ import annotations

import hashlib
import hmac
import ipaddress
import json
import logging
import math
import os
import secrets
import signal
import socket
import sys
import threading
import time
from dataclasses import dataclass, field
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode, urlparse
from urllib.request import Request, urlopen

VERSION = "1.0.0"
LOG = logging.getLogger("wearfile.baidu.relay")

DEFAULT_DEVICE_CODE_URL = "https://openapi.baidu.com/oauth/2.0/device/code"
DEFAULT_TOKEN_URL = "https://openapi.baidu.com/oauth/2.0/token"
DEFAULT_SCOPE = "basic,netdisk"

DENIED_CODES = frozenset(
    ("authorization_declined", "access_denied", "authorization_denied", "user_denied")
)
REFRESH_CLIENT_ERRORS = frozenset(
    ("invalid_grant", "invalid_request", "invalid_client", "unsupported_grant_type")
)


def _env(name, default=None):
    value = os.environ.get(name)
    if value is None or value.strip() == "":
        return default
    return value.strip()


def _env_int(name, default, minimum=0, maximum=None):
    raw = _env(name)
    if raw is None:
        return default
    try:
        value = int(raw)
    except ValueError:
        LOG.warning("环境变量 %s 不是整数，使用默认值 %s", name, default)
        return default
    if value < minimum:
        value = minimum
    if maximum is not None and value > maximum:
        value = maximum
    return value


def _env_float(name, default, minimum=0.0):
    raw = _env(name)
    if raw is None:
        return default
    try:
        value = float(raw)
    except ValueError:
        LOG.warning("环境变量 %s 不是数字，使用默认值 %s", name, default)
        return default
    return max(minimum, value)


def _env_bool(name, default):
    raw = _env(name)
    if raw is None:
        return default
    return raw.lower() in ("1", "true", "yes", "on")


@dataclass
class RelayConfig:

    app_key: str = ""
    app_secret: str = ""
    scope: str = DEFAULT_SCOPE
    device_code_url: str = DEFAULT_DEVICE_CODE_URL
    token_url: str = DEFAULT_TOKEN_URL
    host: str = "127.0.0.1"
    port: int = 8765

    session_ttl: int = 300
    max_sessions: int = 500
    max_body_bytes: int = 4096
    max_upstream_bytes: int = 64 * 1024
    upstream_timeout: float = 8.0
    request_timeout: float = 15.0

    default_interval: int = 5
    slow_down_step: int = 5
    start_rate_per_min: int = 10
    status_rate_per_min: int = 90
    refresh_rate_per_min: int = 20
    sweep_interval: float = 30.0
    trust_proxy: bool = True

    @classmethod
    def from_env(cls):
        return cls(
            app_key=_env("BAIDU_APP_KEY", "") or "",
            app_secret=_env("BAIDU_APP_SECRET", "") or "",
            scope=_env("BAIDU_SCOPE", DEFAULT_SCOPE),
            device_code_url=_env("BAIDU_DEVICE_CODE_URL", DEFAULT_DEVICE_CODE_URL),
            token_url=_env("BAIDU_TOKEN_URL", DEFAULT_TOKEN_URL),
            host=_env("WEARFILE_BAIDU_HOST", "127.0.0.1"),
            port=_env_int("WEARFILE_BAIDU_PORT", 8765, 1, 65535),
            session_ttl=_env_int("WEARFILE_BAIDU_SESSION_TTL", 300, 30, 3600),
            max_sessions=_env_int("WEARFILE_BAIDU_MAX_SESSIONS", 500, 1, 10000),
            max_body_bytes=_env_int("WEARFILE_BAIDU_MAX_BODY", 4096, 128, 65536),
            upstream_timeout=_env_float("WEARFILE_BAIDU_UPSTREAM_TIMEOUT", 8.0, 0.5),
            request_timeout=_env_float("WEARFILE_BAIDU_REQUEST_TIMEOUT", 15.0, 1.0),
            default_interval=_env_int("WEARFILE_BAIDU_DEFAULT_INTERVAL", 5, 1, 60),
            slow_down_step=_env_int("WEARFILE_BAIDU_SLOW_DOWN_STEP", 5, 1, 30),
            start_rate_per_min=_env_int("WEARFILE_BAIDU_START_RATE", 10, 0, 1000),
            status_rate_per_min=_env_int("WEARFILE_BAIDU_STATUS_RATE", 90, 0, 5000),
            refresh_rate_per_min=_env_int("WEARFILE_BAIDU_REFRESH_RATE", 20, 0, 1000),
            sweep_interval=_env_float("WEARFILE_BAIDU_SWEEP_INTERVAL", 30.0, 1.0),
            trust_proxy=_env_bool("WEARFILE_BAIDU_TRUST_PROXY", True),
        )


def secret_digest(secret):
    return hashlib.sha256(secret.encode("utf-8")).digest()


def safe_code(value):
    if not isinstance(value, str):
        return "provider_error"
    text = value.strip()
    if not text or len(text) > 64:
        return "provider_error"
    allowed = set("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_-.")
    if not set(text) <= allowed:
        return "provider_error"
    return text


def _int_or(value, default):
    try:
        number = int(value)
    except (TypeError, ValueError):
        return default
    return number


def extract_token(data):
    if not isinstance(data, dict):
        return None
    access_token = data.get("access_token")
    if not isinstance(access_token, str) or not access_token:
        return None
    token = {
        "access_token": access_token,
        "expires_in": max(0, _int_or(data.get("expires_in"), 0)),
    }
    refresh_token = data.get("refresh_token")
    if isinstance(refresh_token, str) and refresh_token:
        token["refresh_token"] = refresh_token
    return token


def _is_loopback(value):
    try:
        return ipaddress.ip_address(str(value)).is_loopback
    except ValueError:
        return False


def resolve_client_ip(peer, x_real_ip, trust_proxy):
    peer = str(peer or "")
    if trust_proxy and _is_loopback(peer):
        candidate = (x_real_ip or "").strip()
        if candidate:
            try:
                return str(ipaddress.ip_address(candidate))
            except ValueError:
                return peer
    return peer


class RateLimiter:

    def __init__(self, limit, window=60.0, max_keys=4096):
        self._limit = max(0, int(limit))
        self._window = float(window)
        self._max_keys = int(max_keys)
        self._lock = threading.Lock()
        self._state = {}

    def allow(self, key, now):
        if self._limit <= 0:
            return True, 0
        with self._lock:
            if len(self._state) >= self._max_keys:
                self._prune_locked(now)
                if len(self._state) >= self._max_keys:
                    self._state.clear()
            window_start, count = self._state.get(key, (now, 0))
            if now - window_start >= self._window:
                window_start, count = now, 0
            if count >= self._limit:
                retry_after = max(1, int(math.ceil(window_start + self._window - now)))
                self._state[key] = (window_start, count)
                return False, retry_after
            self._state[key] = (window_start, count + 1)
            return True, 0

    def _prune_locked(self, now):
        stale = [
            key
            for key, (window_start, _count) in self._state.items()
            if now - window_start >= self._window
        ]
        for key in stale:
            del self._state[key]


class ProviderError(Exception):
    def __init__(self, code, retryable=True):
        super().__init__(code)
        self.code = code
        self.retryable = bool(retryable)


class BaiduProvider:

    def __init__(self, config):
        self._config = config

    def _post_form(self, url, params):
        body = urlencode(params).encode("utf-8")
        request = Request(url, data=body)
        request.add_header("Content-Type", "application/x-www-form-urlencoded")
        request.add_header("Accept", "application/json")
        status = 200
        raw = b""
        try:
            with urlopen(request, timeout=self._config.upstream_timeout) as response:
                status = getattr(response, "status", 200) or 200
                raw = response.read(self._config.max_upstream_bytes + 1)
        except HTTPError as exc:
            status = exc.code
            try:
                raw = exc.read(self._config.max_upstream_bytes + 1)
            except (OSError, ValueError):
                raw = b""
        except (URLError, socket.timeout, TimeoutError, ConnectionError, OSError, ValueError):
            LOG.warning("上游请求失败（网络层）")
            raise ProviderError("upstream_unavailable", retryable=True) from None

        if len(raw) > self._config.max_upstream_bytes:
            raise ProviderError("upstream_invalid_response", retryable=True)
        try:
            data = json.loads(raw.decode("utf-8"))
        except (ValueError, UnicodeDecodeError):
            raise ProviderError("upstream_invalid_response", retryable=True) from None
        if not isinstance(data, dict):
            raise ProviderError("upstream_invalid_response", retryable=True)
        if status >= 500:
            raise ProviderError("upstream_unavailable", retryable=True)
        return data

    def request_device_code(self):
        data = self._post_form(
            self._config.device_code_url,
            {
                "response_type": "device_code",
                "client_id": self._config.app_key,
                "scope": self._config.scope,
            },
        )
        if data.get("error"):
            LOG.warning("device_code 申请被拒：%s", safe_code(data.get("error")))
            raise ProviderError("device_code_unavailable", retryable=False)
        device_code = data.get("device_code")
        user_code = data.get("user_code")
        if not isinstance(device_code, str) or not device_code:
            raise ProviderError("device_code_unavailable", retryable=False)
        if not isinstance(user_code, str) or not user_code:
            raise ProviderError("device_code_unavailable", retryable=False)
        interval = _int_or(data.get("interval"), self._config.default_interval)
        expires_in = _int_or(data.get("expires_in"), self._config.session_ttl)
        verify_url = data.get("verification_url") or data.get("verification_uri")
        qr_url = data.get("qrcode_url")
        return {
            "device_code": device_code,
            "user_code": user_code,
            "authorize_url": verify_url if isinstance(verify_url, str) else "",
            "qr_image_url": qr_url if isinstance(qr_url, str) else "",
            "interval": max(1, min(interval, 60)),
            "expires_in": max(1, expires_in),
        }

    def poll_device_token(self, device_code):
        return self._post_form(
            self._config.token_url,
            {
                "grant_type": "device_token",
                "code": device_code,
                "client_id": self._config.app_key,
                "client_secret": self._config.app_secret,
            },
        )

    def refresh_access_token(self, refresh_token):
        return self._post_form(
            self._config.token_url,
            {
                "grant_type": "refresh_token",
                "refresh_token": refresh_token,
                "client_id": self._config.app_key,
                "client_secret": self._config.app_secret,
            },
        )


@dataclass
class Session:
    session_id: str
    secret_digest: bytes
    created_at: float
    expires_at: float
    interval: int
    device_code: str = ""
    user_code: str = ""
    authorize_url: str = ""
    qr_image_url: str = ""
    status: str = "pending"
    next_poll_at: float = 0.0
    polling: bool = False
    token: dict = field(default_factory=dict)
    error: str = ""
    retryable: bool = False

    def snapshot(self):
        return {
            "session_id": self.session_id,
            "status": self.status,
            "user_code": self.user_code,
            "authorize_url": self.authorize_url,
            "qr_image_url": self.qr_image_url,
            "expires_at": self.expires_at,
            "interval": self.interval,
            "next_poll_at": self.next_poll_at,
            "device_code": self.device_code,
            "token": dict(self.token),
            "error": self.error,
            "retryable": self.retryable,
        }


def public_view(snapshot):
    payload = {
        "session_id": snapshot["session_id"],
        "status": snapshot["status"],
        "user_code": snapshot["user_code"],
        "expires_at": int(snapshot["expires_at"]),
        "interval": int(snapshot["interval"]),
        "retryable": bool(snapshot["retryable"]),
        "error": snapshot["error"] or None,
    }
    if snapshot["status"] == "approved" and snapshot.get("token"):
        payload["token"] = dict(snapshot["token"])
    return payload


class SessionStore:
    def __init__(self, session_ttl, max_sessions):
        self._ttl = int(session_ttl)
        self._max = int(max_sessions)
        self._lock = threading.Lock()
        self._sessions = {}

    def _sweep_locked(self, now):
        stale = [sid for sid, s in self._sessions.items() if s.expires_at <= now]
        for sid in stale:
            del self._sessions[sid]
        return len(stale)

    def sweep(self, now):
        with self._lock:
            return self._sweep_locked(now)

    def count_live(self, now):
        with self._lock:
            self._sweep_locked(now)
            return len(self._sessions)

    def create(self, now, digest, device):
        with self._lock:
            self._sweep_locked(now)
            if len(self._sessions) >= self._max:
                return None
            session_id = None
            for _ in range(5):
                candidate = secrets.token_hex(16)
                if candidate not in self._sessions:
                    session_id = candidate
                    break
            if session_id is None:
                return None
            session = Session(
                session_id=session_id,
                secret_digest=digest,
                created_at=now,
                expires_at=now + min(self._ttl, device["expires_in"]),
                interval=device["interval"],
                device_code=device["device_code"],
                user_code=device["user_code"],
                authorize_url=device["authorize_url"],
                qr_image_url=device["qr_image_url"],
            )
            self._sessions[session_id] = session
            return session.snapshot()

    def match(self, session_id, digest):
        with self._lock:
            session = self._sessions.get(session_id)
            if session is None:
                return None
            if not hmac.compare_digest(session.secret_digest, digest):
                return None
            return session.snapshot()

    def claim_poll(self, session_id, now):
        with self._lock:
            session = self._sessions.get(session_id)
            if session is None:
                return "missing", None, 0
            if session.status != "pending":
                return "settled", session.snapshot(), 0
            if session.polling:
                return "busy", session.snapshot(), 1
            if now < session.next_poll_at:
                wait = max(1, int(math.ceil(session.next_poll_at - now)))
                return "interval", session.snapshot(), wait
            session.polling = True
            session.next_poll_at = now + session.interval
            return "ok", session.snapshot(), 0

    def finish_poll(
        self,
        session_id,
        now,
        status=None,
        token=None,
        error="",
        retryable=False,
        interval=None,
        retry_after=None,
    ):
        with self._lock:
            session = self._sessions.get(session_id)
            if session is None:
                return None
            session.polling = False
            if interval is not None:
                session.interval = max(1, min(int(interval), 60))
            if status is not None:
                session.status = status
                session.error = error or ""
                session.retryable = bool(retryable)
                if status == "approved":
                    session.token = dict(token or {})
                    session.device_code = ""
                elif status != "pending":
                    session.device_code = ""
            elif error:
                session.error = error
                session.retryable = bool(retryable)
            if retry_after is not None:
                session.next_poll_at = now + max(0.0, float(retry_after))
            elif session.status == "pending":
                session.next_poll_at = now + session.interval
            return session.snapshot()

    def expire(self, session_id, now, reason="session_expired"):
        with self._lock:
            session = self._sessions.get(session_id)
            if session is None:
                return None
            session.status = "expired"
            session.error = reason
            session.retryable = False
            session.device_code = ""
            session.token = {}
            session.polling = False
            return session.snapshot()


class RelayApp:
    def __init__(self, config, provider=None, clock=None):
        self.config = config
        self.provider = provider if provider is not None else BaiduProvider(config)
        self._clock = clock or time.time
        self._started_at = self._clock()
        self.store = SessionStore(config.session_ttl, config.max_sessions)
        self._limiters = {
            "start": RateLimiter(config.start_rate_per_min),
            "status": RateLimiter(config.status_rate_per_min),
            "refresh": RateLimiter(config.refresh_rate_per_min),
        }
        self._stop_sweeper = threading.Event()
        self._sweeper = None

    def start_background_sweeper(self):
        if self._sweeper is not None:
            return self._sweeper
        self._sweeper = threading.Thread(
            target=self._sweep_loop, name="wearfile-baidu-sweeper", daemon=True
        )
        self._sweeper.start()
        return self._sweeper

    def stop(self):
        self._stop_sweeper.set()

    def _sweep_loop(self):
        while not self._stop_sweeper.wait(self.config.sweep_interval):
            try:
                self.store.sweep(self._clock())
            except Exception as exc:
                LOG.warning("会话清理异常：%s", type(exc).__name__)

    def _now(self):
        return float(self._clock())

    def _configured(self):
        return bool(self.config.app_key and self.config.app_secret)

    def health(self):
        now = self._now()
        return 200, {
            "ok": True,
            "service": "wearfile-baidu-relay",
            "version": VERSION,
            "mode": "device_code",
            "configured": self._configured(),
            "sessions": self.store.count_live(now),
            "uptime_seconds": max(0, int(now - self._started_at)),
        }

    def start_session(self, ip):
        now = self._now()
        allowed, retry_after = self._limiters["start"].allow(ip, now)
        if not allowed:
            return 429, {
                "error": "rate_limited",
                "retryable": True,
                "retry_after": retry_after,
            }
        if not self._configured():
            LOG.error("BAIDU_APP_KEY / BAIDU_APP_SECRET 未配置")
            return 500, {"error": "app_not_configured", "retryable": False}

        try:
            device = self.provider.request_device_code()
        except ProviderError as exc:
            LOG.warning("申请 device_code 失败：%s", exc.code)
            return 502, {
                "error": exc.code,
                "mode": "device_code",
                "retryable": exc.retryable,
            }

        session_secret = secrets.token_urlsafe(32)
        snapshot = self.store.create(now, secret_digest(session_secret), device)
        if snapshot is None:
            return 429, {
                "error": "session_capacity_reached",
                "retryable": True,
                "retry_after": 30,
            }
        LOG.info("创建授权会话 interval=%s", snapshot["interval"])
        return 200, {
            "session_id": snapshot["session_id"],
            "session_secret": session_secret,
            "status": "pending",
            "mode": "device_code",
            "authorize_url": snapshot["authorize_url"],
            "qr_image_url": snapshot["qr_image_url"],
            "user_code": snapshot["user_code"],
            "interval": snapshot["interval"],
            "expires_at": int(snapshot["expires_at"]),
        }

    def poll_session(self, ip, payload):
        now = self._now()
        allowed, retry_after = self._limiters["status"].allow(ip, now)
        if not allowed:
            return 429, {
                "error": "rate_limited",
                "retryable": True,
                "retry_after": retry_after,
            }

        session_id = payload.get("session_id")
        session_secret = payload.get("session_secret")
        if (
            not isinstance(session_id, str)
            or not isinstance(session_secret, str)
            or not session_id
            or not session_secret
            or len(session_id) > 128
            or len(session_secret) > 256
        ):
            return 400, {"error": "invalid_request", "retryable": False}

        snapshot = self.store.match(session_id, secret_digest(session_secret))
        if snapshot is None:
            return 403, {"error": "invalid_session", "retryable": False}

        if snapshot["expires_at"] <= now:
            expired = self.store.expire(session_id, now)
            return 200, public_view(expired or snapshot)

        if snapshot["status"] != "pending":
            return 200, public_view(snapshot)

        outcome, snapshot, wait_seconds = self.store.claim_poll(session_id, now)
        if outcome == "missing":
            return 403, {"error": "invalid_session", "retryable": False}
        if outcome == "settled":
            return 200, public_view(snapshot)
        if outcome == "busy":
            body = public_view(snapshot)
            body.update({"error": "poll_in_progress", "retryable": True, "retry_after": 1})
            return 429, body
        if outcome == "interval":
            body = public_view(snapshot)
            body.update({"error": "slow_down", "retryable": True, "retry_after": wait_seconds})
            return 429, body

        device_code = snapshot["device_code"]
        try:
            data = self.provider.poll_device_token(device_code)
        except ProviderError as exc:
            LOG.warning("轮询 token 失败：%s retryable=%s", exc.code, exc.retryable)
            if exc.retryable:
                backoff = min(3, max(1, snapshot["interval"]))
                updated = self.store.finish_poll(
                    session_id, now, error=exc.code, retryable=True, retry_after=backoff
                )
                body = public_view(updated or snapshot)
                body.update({"error": exc.code, "retryable": True, "retry_after": backoff})
                return 503, body
            updated = self.store.finish_poll(
                session_id, now, status="error", error=exc.code, retryable=False
            )
            return 502, public_view(updated or snapshot)

        token = extract_token(data)
        if token is not None:
            updated = self.store.finish_poll(session_id, now, status="approved", token=token)
            LOG.info("会话已授权")
            return 200, public_view(updated or snapshot)

        code = safe_code(
            data.get("error") or data.get("error_code") or data.get("error_description")
        )
        if code == "authorization_pending":
            updated = self.store.finish_poll(
                session_id, now, error="authorization_pending", retryable=True
            )
            return 200, public_view(updated or snapshot)
        if code == "slow_down":
            new_interval = min(snapshot["interval"] + self.config.slow_down_step, 60)
            updated = self.store.finish_poll(
                session_id, now, error="slow_down", retryable=True, interval=new_interval
            )
            body = public_view(updated or snapshot)
            body["retry_after"] = new_interval
            return 200, body
        if code in DENIED_CODES:
            updated = self.store.finish_poll(
                session_id, now, status="denied", error=code, retryable=False
            )
            return 200, public_view(updated or snapshot)
        if code == "expired_token":
            updated = self.store.finish_poll(
                session_id, now, status="expired", error="expired_token", retryable=False
            )
            return 200, public_view(updated or snapshot)

        LOG.warning("轮询返回未识别错误码：%s", code)
        updated = self.store.finish_poll(
            session_id, now, status="error", error=code, retryable=False
        )
        return 200, public_view(updated or snapshot)

    def refresh(self, ip, payload):
        now = self._now()
        allowed, retry_after = self._limiters["refresh"].allow(ip, now)
        if not allowed:
            return 429, {
                "error": "rate_limited",
                "retryable": True,
                "retry_after": retry_after,
            }

        refresh_token = payload.get("refresh_token")
        if not isinstance(refresh_token, str):
            return 400, {"error": "invalid_request", "retryable": False}
        refresh_token = refresh_token.strip()
        if len(refresh_token) < 8 or len(refresh_token) > 4096:
            return 400, {"error": "invalid_request", "retryable": False}

        if not self._configured():
            LOG.error("BAIDU_APP_KEY / BAIDU_APP_SECRET 未配置")
            return 500, {"error": "app_not_configured", "retryable": False}

        try:
            data = self.provider.refresh_access_token(refresh_token)
        except ProviderError as exc:
            LOG.warning("刷新 token 失败：%s retryable=%s", exc.code, exc.retryable)
            if exc.retryable:
                return 503, {
                    "error": exc.code,
                    "retryable": True,
                    "retry_after": 3,
                }
            return 502, {"error": exc.code, "retryable": False}

        raw_error = data.get("error") or data.get("error_code")
        if raw_error:
            code = safe_code(raw_error)
            LOG.warning("刷新 token 被拒：%s", code)
            status = 400 if code in REFRESH_CLIENT_ERRORS else 502
            return status, {"error": code, "retryable": False}

        token = extract_token(data)
        if token is None:
            LOG.warning("刷新 token 返回无法识别的响应")
            return 502, {"error": "upstream_invalid_response", "retryable": True}
        token.setdefault("refresh_token", refresh_token)
        return 200, token


class RelayHandler(BaseHTTPRequestHandler):
    server_version = "wearfile-baidu-relay/" + VERSION
    protocol_version = "HTTP/1.1"

    @property
    def app(self):
        return self.server.app

    @property
    def config(self):
        return self.server.app.config

    def setup(self):
        self.timeout = self.server.app.config.request_timeout
        super().setup()

    def log_message(self, fmt, *args):
        return

    def log_request(self, code="-", size="-"):
        return

    def _client_ip(self):
        return resolve_client_ip(
            self.client_address[0],
            self.headers.get("X-Real-IP"),
            self.config.trust_proxy,
        )

    def _send_json(self, status, payload):
        try:
            body = json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        except (TypeError, ValueError):
            status = 500
            body = b'{"error":"internal_error","retryable":false}'
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("Pragma", "no-cache")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Connection", "close")
        retry_after = payload.get("retry_after") if isinstance(payload, dict) else None
        if isinstance(retry_after, int) and retry_after > 0:
            self.send_header("Retry-After", str(retry_after))
        self.end_headers()
        try:
            self.wfile.write(body)
        except OSError:
            pass
        self.close_connection = True
        LOG.info(
            "%s %s %s -> %s",
            self._path_ip(),
            self.command,
            self._log_path(),
            status,
        )

    def _path_ip(self):
        return getattr(self, "_ip", "-")

    def _log_path(self):
        return getattr(self, "_path", "-")

    def _read_json(self):
        if self.headers.get("Transfer-Encoding"):
            return None, (400, {"error": "invalid_request", "retryable": False})
        raw_length = self.headers.get("Content-Length")
        if raw_length is None:
            return {}, None
        try:
            length = int(raw_length)
        except ValueError:
            return None, (400, {"error": "invalid_request", "retryable": False})
        if length < 0:
            return None, (400, {"error": "invalid_request", "retryable": False})
        if length == 0:
            return {}, None
        if length > self.config.max_body_bytes:
            return None, (413, {"error": "body_too_large", "retryable": False})
        try:
            raw = self.rfile.read(length)
        except (OSError, ValueError):
            return None, (400, {"error": "invalid_request", "retryable": False})
        if len(raw) != length:
            return None, (400, {"error": "invalid_request", "retryable": False})
        if not raw.strip():
            return {}, None
        try:
            payload = json.loads(raw.decode("utf-8"))
        except (ValueError, UnicodeDecodeError):
            return None, (400, {"error": "invalid_json", "retryable": False})
        if not isinstance(payload, dict):
            return None, (400, {"error": "invalid_json", "retryable": False})
        return payload, None

    def _begin(self):
        parsed = urlparse(self.path)
        self._path = parsed.path or "/"
        self._ip = self._client_ip()
        return self._path

    def do_GET(self):
        path = self._begin()
        if path in ("/health", "/healthz"):
            self._send_json(*self.app.health())
            return
        if path.startswith("/oauth/"):
            self._send_json(405, {"error": "method_not_allowed", "retryable": False})
            return
        self._send_json(404, {"error": "not_found", "retryable": False})

    def do_POST(self):
        path = self._begin()
        if path == "/oauth/start":
            payload, error = self._read_json()
            if error:
                self._send_json(*error)
                return
            self._send_json(*self.app.start_session(self._ip))
            return
        if path == "/oauth/status":
            payload, error = self._read_json()
            if error:
                self._send_json(*error)
                return
            self._send_json(*self.app.poll_session(self._ip, payload))
            return
        if path == "/oauth/refresh":
            payload, error = self._read_json()
            if error:
                self._send_json(*error)
                return
            self._send_json(*self.app.refresh(self._ip, payload))
            return
        if path.startswith("/oauth/"):
            self._send_json(405, {"error": "method_not_allowed", "retryable": False})
            return
        self._send_json(404, {"error": "not_found", "retryable": False})

    def _method_not_allowed(self):
        self._begin()
        self._send_json(405, {"error": "method_not_allowed", "retryable": False})

    do_PUT = _method_not_allowed
    do_DELETE = _method_not_allowed
    do_PATCH = _method_not_allowed
    do_OPTIONS = _method_not_allowed


class RelayHTTPServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True
    request_queue_size = 32

    def __init__(self, address, handler, app):
        self.app = app
        super().__init__(address, handler)

    def handle_error(self, request, client_address):
        exc = sys.exc_info()[1]
        LOG.warning("连接处理异常：%s", type(exc).__name__)


def make_server(config, app=None):
    app = app if app is not None else RelayApp(config)
    return RelayHTTPServer((config.host, config.port), RelayHandler, app)


def main(argv=None):
    logging.basicConfig(
        level=os.environ.get("WEARFILE_BAIDU_LOG_LEVEL", "INFO").upper(),
        format="%(asctime)s %(levelname)s %(name)s %(message)s",
        stream=sys.stderr,
    )
    config = RelayConfig.from_env()
    if not config.app_key or not config.app_secret:
        LOG.error("缺少环境变量 BAIDU_APP_KEY / BAIDU_APP_SECRET，拒绝启动")
        return 2

    app = RelayApp(config)
    server = make_server(config, app)
    app.start_background_sweeper()

    def _shutdown(signum, _frame):
        LOG.info("收到信号 %s，准备退出", signum)
        app.stop()
        threading.Thread(target=server.shutdown, name="wearfile-baidu-shutdown", daemon=True).start()

    for sig in (signal.SIGTERM, signal.SIGINT):
        try:
            signal.signal(sig, _shutdown)
        except (ValueError, OSError):
            pass

    LOG.info(
        "wearfile 百度授权中转服务已启动：http://%s:%s（mode=device_code，ttl=%ss）",
        config.host,
        config.port,
        config.session_ttl,
    )
    try:
        server.serve_forever(poll_interval=0.5)
    finally:
        app.stop()
        server.server_close()
        LOG.info("服务已停止")
    return 0


if __name__ == "__main__":
    sys.exit(main())
