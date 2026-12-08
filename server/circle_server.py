#!/usr/bin/env python3
# Copyright (C) 2026 The Spartial Music Authors.
# Licensed under GPL-3.0-or-later. See LICENSE.
"""Circle server: accounts and online presence for the Circle tab.

Only the Python 3 standard library is used, so there is nothing to install:

    python3 server/circle_server.py --db circle.db --port 8787

What it stores
  * accounts: a username and a PBKDF2-SHA256 password hash (never the password);
  * sessions: the SHA-256 of each bearer token (never the token itself), so a
    copy of the database cannot be replayed as a login;
  * presence: when a session was last seen. "Online" is derived from that
    timestamp, so a phone that is killed simply stops being online after
    PRESENCE_WINDOW seconds. Nothing has to be cleaned up.

What it does not store: stories, chat messages, songs, listening history. Those
stay on the device in this phase; only the username leaves it.

Self-hosted, plain HTTP on purpose (a LAN address rarely has a certificate), so
run it on a network you trust or put it behind a TLS-terminating proxy. Point
the app at it with CIRCLE_SERVER_URL, see server/README.md.
"""

import argparse
import hashlib
import hmac
import json
import os
import re
import secrets
import sqlite3
import sys
import threading
import time
import traceback
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse

# --------------------------------------------------------------------------
# Tunables
# --------------------------------------------------------------------------

#: How long a heartbeat keeps somebody "online". The app beats every 20s, so
#: two missed beats are tolerated before a name disappears from the list.
PRESENCE_WINDOW = 60

#: How long a bearer token stays valid without signing in again.
SESSION_TTL = 30 * 24 * 60 * 60

#: Password hashing cost. 210k PBKDF2-SHA256 rounds is roughly 100ms on a
#: modest laptop: enough to make an offline attack expensive, cheap enough for
#: an interactive login.
PBKDF2_ROUNDS = 210_000

#: Request body cap. Every endpoint takes a tiny JSON object.
MAX_BODY = 16 * 1024

#: The online list is capped so one busy server cannot produce a huge response.
MAX_ONLINE = 200

USERNAME_RE = re.compile(r"^[A-Za-z0-9_.-]{3,24}$")
MIN_PASSWORD = 8
MAX_PASSWORD = 200

# Verified against when a username does not exist, so a miss costs the same
# time as a wrong password and the endpoint cannot be timed to enumerate users.
_DUMMY_HASH = None


# --------------------------------------------------------------------------
# Errors
# --------------------------------------------------------------------------


class ApiError(Exception):
    """A failure with a stable machine-readable code the app maps to a string."""

    def __init__(self, status, code, message):
        super().__init__(message)
        self.status = status
        self.code = code
        self.message = message


# --------------------------------------------------------------------------
# Database
# --------------------------------------------------------------------------


def connect(db_path):
    conn = sqlite3.connect(db_path, timeout=10)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA foreign_keys = ON")
    return conn


def init_db(db_path):
    global _DUMMY_HASH
    conn = connect(db_path)
    try:
        # WAL keeps a heartbeat write from blocking another phone's read.
        conn.execute("PRAGMA journal_mode = WAL")
        conn.executescript(
            """
            CREATE TABLE IF NOT EXISTS users (
                id            TEXT PRIMARY KEY,
                username      TEXT NOT NULL,
                username_key  TEXT NOT NULL UNIQUE,
                password_hash TEXT NOT NULL,
                created_at    INTEGER NOT NULL
            );

            CREATE TABLE IF NOT EXISTS sessions (
                token_hash   TEXT PRIMARY KEY,
                user_id      TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                created_at   INTEGER NOT NULL,
                expires_at   INTEGER NOT NULL,
                last_seen_at INTEGER NOT NULL
            );

            CREATE INDEX IF NOT EXISTS sessions_user ON sessions(user_id);
            """
        )
        conn.execute("DELETE FROM sessions WHERE expires_at <= ?", (int(time.time()),))
        conn.commit()
    finally:
        conn.close()
    _DUMMY_HASH = hash_password(secrets.token_urlsafe(16))


def hash_password(password):
    salt = os.urandom(16)
    digest = hashlib.pbkdf2_hmac("sha256", password.encode("utf-8"), salt, PBKDF2_ROUNDS)
    return "pbkdf2_sha256${}${}${}".format(PBKDF2_ROUNDS, salt.hex(), digest.hex())


def verify_password(password, stored):
    try:
        scheme, rounds, salt_hex, digest_hex = stored.split("$")
        if scheme != "pbkdf2_sha256":
            return False
        digest = hashlib.pbkdf2_hmac(
            "sha256", password.encode("utf-8"), bytes.fromhex(salt_hex), int(rounds)
        )
    except (ValueError, TypeError):
        return False
    return hmac.compare_digest(digest.hex(), digest_hex)


def new_token():
    return secrets.token_urlsafe(32)


def token_key(token):
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def validate_credentials(username, password):
    if not isinstance(username, str) or not USERNAME_RE.match(username):
        raise ApiError(
            400,
            "invalid_username",
            "Use 3 to 24 letters, numbers, dots, dashes or underscores.",
        )
    if not isinstance(password, str) or not (MIN_PASSWORD <= len(password) <= MAX_PASSWORD):
        raise ApiError(
            400, "weak_password", "Use a password of at least 8 characters."
        )


def online_users(conn, now):
    cutoff = now - PRESENCE_WINDOW
    rows = conn.execute(
        """
        SELECT u.id AS id, u.username AS username, MAX(s.last_seen_at) AS last_seen
          FROM sessions s
          JOIN users u ON u.id = s.user_id
         WHERE s.expires_at > ? AND s.last_seen_at >= ?
         GROUP BY u.id
         ORDER BY last_seen DESC, u.username ASC
         LIMIT ?
        """,
        (now, cutoff, MAX_ONLINE),
    ).fetchall()
    return [
        {"id": row["id"], "username": row["username"], "lastSeen": row["last_seen"]}
        for row in rows
    ]


# --------------------------------------------------------------------------
# Login throttling
# --------------------------------------------------------------------------


class RateLimiter:
    """Caps failed sign-ins per username+address.

    Deliberately in memory: a restart forgives everyone, which is the right
    trade for a small self-hosted box, and it keeps the schema to what the
    feature needs.
    """

    def __init__(self, max_failures=8, window=600):
        self.max_failures = max_failures
        self.window = window
        self._lock = threading.Lock()
        self._failures = {}

    def _prune(self, now):
        if len(self._failures) < 5000:
            return
        stale = [key for key, (_, first) in self._failures.items() if now - first > self.window]
        for key in stale:
            self._failures.pop(key, None)

    def blocked(self, key, now):
        with self._lock:
            entry = self._failures.get(key)
            if entry is None:
                return False
            count, first = entry
            if now - first > self.window:
                self._failures.pop(key, None)
                return False
            return count >= self.max_failures

    def note_failure(self, key, now):
        with self._lock:
            self._prune(now)
            count, first = self._failures.get(key, (0, now))
            if now - first > self.window:
                count, first = 0, now
            self._failures[key] = (count + 1, first)

    def clear(self, key):
        with self._lock:
            self._failures.pop(key, None)


# --------------------------------------------------------------------------
# HTTP
# --------------------------------------------------------------------------


class CircleServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def __init__(self, address, db_path):
        super().__init__(address, Handler)
        self.db_path = db_path
        self.limiter = RateLimiter()


class Handler(BaseHTTPRequestHandler):
    server_version = "CircleServer/1.0"
    protocol_version = "HTTP/1.1"

    # ---- responses -------------------------------------------------------

    def send_json(self, status, payload):
        body = json.dumps(payload, separators=(",", ":")).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def send_empty(self, status):
        self.send_response(status)
        self.send_header("Content-Length", "0")
        self.send_header("Cache-Control", "no-store")
        self.end_headers()

    def log_message(self, fmt, *args):
        # BaseHTTPRequestHandler's default line includes the full request line
        # and nothing about the outcome; keep it short and greppable.
        sys.stderr.write("%s %s\n" % (self.log_date_time_string(), fmt % args))

    # ---- request plumbing ------------------------------------------------

    def read_json(self):
        try:
            length = int(self.headers.get("Content-Length") or 0)
        except ValueError:
            raise ApiError(400, "bad_json", "Bad Content-Length.")
        if length <= 0:
            raise ApiError(400, "bad_json", "A JSON object is required.")
        if length > MAX_BODY:
            raise ApiError(413, "too_large", "That request is too large.")
        raw = self.rfile.read(length)
        try:
            payload = json.loads(raw.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError):
            raise ApiError(400, "bad_json", "A JSON object is required.")
        if not isinstance(payload, dict):
            raise ApiError(400, "bad_json", "A JSON object is required.")
        return payload

    def bearer_token(self):
        header = self.headers.get("Authorization") or ""
        if not header.lower().startswith("bearer "):
            raise ApiError(401, "unauthorized", "Sign in first.")
        token = header[7:].strip()
        if not token:
            raise ApiError(401, "unauthorized", "Sign in first.")
        return token

    def soft_bearer_token(self):
        header = self.headers.get("Authorization") or ""
        if not header.lower().startswith("bearer "):
            return None
        return header[7:].strip() or None

    def client_address_key(self):
        return self.client_address[0] if self.client_address else "?"

    def authenticated_user(self, conn, touch=True):
        """Resolves the bearer token to a user row, or raises 401.

        Also refreshes last_seen_at, which is what presence is made of.
        """
        token = self.bearer_token()
        now = int(time.time())
        row = conn.execute(
            """
            SELECT s.token_hash AS token_hash, s.expires_at AS expires_at,
                   u.id AS id, u.username AS username
              FROM sessions s
              JOIN users u ON u.id = s.user_id
             WHERE s.token_hash = ?
            """,
            (token_key(token),),
        ).fetchone()
        if row is None:
            raise ApiError(401, "unauthorized", "Sign in first.")
        if row["expires_at"] <= now:
            conn.execute("DELETE FROM sessions WHERE token_hash = ?", (row["token_hash"],))
            conn.commit()
            raise ApiError(401, "unauthorized", "That session has expired.")
        if touch:
            conn.execute(
                "UPDATE sessions SET last_seen_at = ? WHERE token_hash = ?",
                (now, row["token_hash"]),
            )
            conn.commit()
        return {"id": row["id"], "username": row["username"]}

    def dispatch(self, routes):
        try:
            path = urlparse(self.path).path.rstrip("/") or "/"
            route = routes.get(path)
            if route is None:
                raise ApiError(404, "not_found", "No such endpoint.")
            route()
        except ApiError as err:
            self.send_json(err.status, {"error": err.code, "message": err.message})
        except (BrokenPipeError, ConnectionResetError):
            return
        except Exception:  # noqa: BLE001 - a handler bug must not kill the thread
            traceback.print_exc()
            try:
                self.send_json(
                    500, {"error": "server_error", "message": "Something went wrong."}
                )
            except Exception:  # noqa: BLE001
                pass

    # ---- routing ---------------------------------------------------------

    def do_GET(self):
        self.dispatch(
            {
                "/v1/health": self.handle_health,
                "/v1/me": self.handle_me,
                "/v1/presence/online": self.handle_online,
            }
        )

    def do_POST(self):
        self.dispatch(
            {
                "/v1/auth/register": self.handle_register,
                "/v1/auth/login": self.handle_login,
                "/v1/auth/logout": self.handle_logout,
                "/v1/presence/heartbeat": self.handle_heartbeat,
            }
        )

    # ---- endpoints -------------------------------------------------------

    def handle_health(self):
        self.send_json(200, {"status": "ok", "presenceWindow": PRESENCE_WINDOW})

    def handle_register(self):
        payload = self.read_json()
        username = payload.get("username")
        password = payload.get("password")
        validate_credentials(username, password)

        now = int(time.time())
        user_id = secrets.token_hex(8)
        token = new_token()
        conn = connect(self.server.db_path)
        try:
            try:
                conn.execute(
                    """
                    INSERT INTO users (id, username, username_key, password_hash, created_at)
                    VALUES (?, ?, ?, ?, ?)
                    """,
                    (user_id, username, username.lower(), hash_password(password), now),
                )
            except sqlite3.IntegrityError:
                raise ApiError(409, "username_taken", "That username is already taken.")
            conn.execute(
                """
                INSERT INTO sessions (token_hash, user_id, created_at, expires_at, last_seen_at)
                VALUES (?, ?, ?, ?, ?)
                """,
                (token_key(token), user_id, now, now + SESSION_TTL, now),
            )
            conn.commit()
            online = online_users(conn, now)
        finally:
            conn.close()

        self.log_message("new account %s", username)
        self.send_json(
            201,
            {
                "token": token,
                "user": {"id": user_id, "username": username},
                "online": online,
            },
        )

    def handle_login(self):
        payload = self.read_json()
        username = payload.get("username")
        password = payload.get("password")
        if not isinstance(username, str) or not isinstance(password, str):
            raise ApiError(400, "bad_json", "Username and password are required.")

        now = int(time.time())
        limit_key = "%s|%s" % (username.lower(), self.client_address_key())
        if self.server.limiter.blocked(limit_key, now):
            raise ApiError(429, "rate_limited", "Too many attempts. Try again later.")

        conn = connect(self.server.db_path)
        try:
            row = conn.execute(
                "SELECT id, username, password_hash FROM users WHERE username_key = ?",
                (username.lower(),),
            ).fetchone()
            stored = row["password_hash"] if row is not None else _DUMMY_HASH
            if row is None or not verify_password(password, stored):
                self.server.limiter.note_failure(limit_key, now)
                raise ApiError(401, "invalid_credentials", "Wrong username or password.")
            self.server.limiter.clear(limit_key)

            token = new_token()
            conn.execute(
                """
                INSERT INTO sessions (token_hash, user_id, created_at, expires_at, last_seen_at)
                VALUES (?, ?, ?, ?, ?)
                """,
                (token_key(token), row["id"], now, now + SESSION_TTL, now),
            )
            conn.commit()
            online = online_users(conn, now)
            user_id = row["id"]
            display = row["username"]
        finally:
            conn.close()

        self.send_json(
            200,
            {
                "token": token,
                "user": {"id": user_id, "username": display},
                "online": online,
            },
        )

    def handle_logout(self):
        token = self.soft_bearer_token()
        if token is None:
            self.send_empty(204)
            return
        conn = connect(self.server.db_path)
        try:
            conn.execute("DELETE FROM sessions WHERE token_hash = ?", (token_key(token),))
            conn.commit()
        finally:
            conn.close()
        self.send_empty(204)

    def handle_me(self):
        conn = connect(self.server.db_path)
        try:
            user = self.authenticated_user(conn, touch=False)
        finally:
            conn.close()
        self.send_json(200, {"user": user})

    def handle_heartbeat(self):
        """Marks the caller online and returns the whole online list.

        One round trip per beat, so a client poll and a heartbeat are the same
        request: the app never needs a second call to find out who is there.
        """
        conn = connect(self.server.db_path)
        try:
            user = self.authenticated_user(conn)
            now = int(time.time())
            users = online_users(conn, now)
        finally:
            conn.close()
        self.send_json(
            200, {"now": now, "count": len(users), "users": users, "me": user}
        )

    def handle_online(self):
        conn = connect(self.server.db_path)
        try:
            self.authenticated_user(conn)
            now = int(time.time())
            users = online_users(conn, now)
        finally:
            conn.close()
        self.send_json(200, {"now": now, "count": len(users), "users": users})


# --------------------------------------------------------------------------
# Entry point
# --------------------------------------------------------------------------


def main(argv=None):
    parser = argparse.ArgumentParser(
        description="Accounts and online presence for the Spartial Music Circle tab."
    )
    parser.add_argument(
        "--db",
        default=os.path.join(os.path.dirname(os.path.abspath(__file__)), "circle.db"),
        help="SQLite file to keep accounts in (default: circle.db next to this script).",
    )
    parser.add_argument(
        "--host",
        default="0.0.0.0",
        help="Address to listen on; 0.0.0.0 lets phones on your network reach it "
        "(default), 127.0.0.1 keeps it local.",
    )
    parser.add_argument("--port", type=int, default=8787, help="Port to listen on.")
    args = parser.parse_args(argv)

    init_db(args.db)
    server = CircleServer((args.host, args.port), args.db)
    print("Circle server listening on http://%s:%d" % (args.host, args.port))
    print("Database: %s" % os.path.abspath(args.db))
    print("Presence window: %ds, session lifetime: %dd" % (PRESENCE_WINDOW, SESSION_TTL // 86400))
    print("Point the app at it with CIRCLE_SERVER_URL, see server/README.md")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nStopping.")
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
