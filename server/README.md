# Circle server

A small self-hosted service that gives the Circle tab real accounts and shows
who is online right now. It is one Python file with **no dependencies** beyond
the standard library, and it keeps everything in a single SQLite file.

It stores accounts and presence only. Stories, chat messages and shared songs
stay on the device in this phase — the only thing that leaves your phone is the
username, a password hash and a "still here" heartbeat.

## Run it

```sh
python3 server/circle_server.py
```

That listens on `0.0.0.0:8787` and keeps `server/circle.db` next to the script.
Useful flags:

| Flag | Default | Meaning |
| --- | --- | --- |
| `--host` | `0.0.0.0` | `0.0.0.0` lets phones on your network connect; `127.0.0.1` keeps it local. |
| `--port` | `8787` | Port to listen on. |
| `--db` | `server/circle.db` | SQLite file for accounts and sessions. |

Then find the machine's LAN address (`ipconfig` on Windows, `ip addr` on Linux)
and point the app at it.

## Point the app at it

The base URL is a build-time secret, like the other API keys, so it never ends
up committed:

```properties
# local.properties
CIRCLE_SERVER_URL=http://192.168.1.20:8787/
```

The trailing slash matters: Retrofit needs it to resolve `v1/...` paths. When the
key is absent the app builds normally and the Circle tab says the server is not
configured instead of failing — a fork without a server still works.

Plain `http://` is supported for LAN addresses (`network_security_config.xml`
allows cleartext for private ranges only). For anything reachable from the open
internet, put it behind a TLS-terminating proxy and use `https://`.

## Endpoints

All bodies are JSON. Errors are `{"error": "<code>", "message": "<why>"}` with a
matching HTTP status; the app maps `error` to a localized string.

| Method | Path | Body / auth | Result |
| --- | --- | --- | --- |
| `GET` | `/v1/health` | — | `{"status":"ok","presenceWindow":60}` |
| `POST` | `/v1/auth/register` | `{"username","password"}` | `201 {"token","user","online"}` |
| `POST` | `/v1/auth/login` | `{"username","password"}` | `200 {"token","user","online"}` |
| `POST` | `/v1/auth/logout` | bearer | `204` |
| `GET` | `/v1/me` | bearer | `{"user":{"id","username"}}` |
| `POST` | `/v1/presence/heartbeat` | bearer, empty body | `{"now","count","users","me"}` |
| `GET` | `/v1/presence/online` | bearer | `{"now","count","users"}` |

`users` is a list of `{"id","username","lastSeen"}`, most recently seen first,
capped at 200. A heartbeat both marks the caller online and returns the current
list, so the app needs only one call on its timer.

Error codes: `invalid_username`, `weak_password`, `username_taken`,
`invalid_credentials`, `rate_limited`, `unauthorized`, `not_found`, `bad_json`,
`too_large`, `server_error`.

## How "online" works

Each session row carries `last_seen_at`, refreshed by every authenticated
request. A user is online when their newest `last_seen_at` is within
`PRESENCE_WINDOW` (60 seconds). The app beats every 20 seconds, so two beats can
be missed before a name drops off the list.

That means a phone that is closed, killed or offline simply ages out — there is
no disconnect message to miss and no stale state to clean up.

## Security notes

- Passwords are stored as PBKDF2-SHA256, 210k rounds, per-user random salt. The
  plain password is never written or logged.
- Bearer tokens are 256 bits of `secrets.token_urlsafe(32)`. Only the SHA-256 of
  a token is stored, so a copy of the database cannot be replayed as a login.
- Usernames are unique case-insensitively: `Maya` and `maya` are the same
  account, and login accepts either spelling.
- Failed sign-ins are capped at 8 per username and address per 10 minutes. A
  login for an unknown username still runs a full password hash, so response
  time does not reveal which usernames exist.
- Sessions last 30 days; expired rows are purged at startup and when an expired
  token is presented.
- Requests are capped at 16 KB.

This is a hobby-scale service for a handful of friends, not a hardened identity
provider. It has no email verification, no password reset and no admin UI: to
remove an account, delete its row from `users` (sessions cascade).

## Database

```sql
users(id, username, username_key, password_hash, created_at)
sessions(token_hash, user_id, created_at, expires_at, last_seen_at)
```

`username_key` is the lowercased name and is the unique index. WAL mode is on so
a heartbeat write never blocks another phone's read. `server/*.db*` is
git-ignored — the database holds credentials and must never be committed.

To start over, stop the server and delete `circle.db`, `circle.db-wal`, and
`circle.db-shm`.

## Operating notes

- The server must keep running; there is no daemon mode. Use `systemd`, `nssm`
  or a `tmux` session if it should survive logout.
- Behind a reverse proxy, forward `/v1/` unchanged and keep the host header
  as-is; the server does not inspect it.
- Logs go to stderr, one line per request. No request body or token is logged.
