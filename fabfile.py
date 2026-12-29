"""Deploy the appjs services to a remote machine with Fabric.

Run it without installing anything into the repo (there is no root toolchain):

    uvx --from fabric fab -l                      # list tasks
    uvx --from fabric fab check                   # can we reach the server, is Docker there?
    uvx --from fabric fab bootstrap               # first time: clone the repo, create .env files
    uvx --from fabric fab deploy                  # infra + studio + autorev (--no-with-autorev skips autorev)
    uvx --from fabric fab studio --tag 2026-11-24-abc1234

Pick the server with `--target <name>` (a key of TARGETS below, default "prod"), or override it from
the environment: APPJS_HOST, APPJS_USER, APPJS_PORT, APPJS_REPO_DIR, APPJS_BRANCH. `fab -H user@host
<task>` works too.

What runs where (see each service's README):
- infra/                         Postgres, Redis, Caddy (`--profile edge`)
- studio/deploy/                 Studio api/worker/console, built from source on the server
- autorev/                       backend + console, built from source on the server
- autorev/ (worker compose)      Celery worker, beat, flower

Secrets never pass through this file: each service's `.env` lives on the server and is edited there.
"""

from __future__ import annotations

import os
import shlex
from datetime import datetime

from fabric import Connection, task
from invoke import Context
from invoke.exceptions import Exit

# ── Servers ──────────────────────────────────────────────────────────────────────────────────
# Fill in `host` and `user` (or set APPJS_HOST / APPJS_USER). Add more entries for other machines,
# e.g. "staging", and pick one with `fab <task> --target staging`.
TARGETS: dict[str, dict] = {
    "prod": {
        "host": "143.110.178.170",
        "user": "ppathak",
        "port": 22,
        "repo_dir": "~/appjs",
        "branch": "main",
    },
}

REPO_URL = "git@github.com:pradeeppathak9/appjs-studio.git"
# Studio's images (name -> build context). They are built on the server and never pushed to a registry.
STUDIO_IMAGES = {
    "appjs-studio-api": "studio",
    "appjs-studio-web": "studio/web",
}

STUDIO_COMPOSE = "docker compose -f docker-compose.prod.yaml"
AUTOREV_WORKERS_COMPOSE = "docker compose -f docker-compose.worker.yaml"

# .env files created from their examples on first setup (then edited on the server).
ENV_FILES = {
    "infra/.env": "infra/.env.example",
    "studio/deploy/.env": "studio/deploy/env.example",
    "autorev/.env": "autorev/.env.example",
}


# ── Helpers ──────────────────────────────────────────────────────────────────────────────────
def _settings(target: str) -> dict:
    if target not in TARGETS:
        raise Exit(f"Unknown target {target!r}. Known: {', '.join(TARGETS)}")
    cfg = dict(TARGETS[target])
    for key in ("host", "user", "port", "repo_dir", "branch"):
        value = os.environ.get(f"APPJS_{key.upper()}")
        if value:
            cfg[key] = value
    return cfg


def _conn(c, target: str) -> tuple[Connection, dict]:
    """The server to work on: `fab -H ...` if given, else TARGETS[target] (+ APPJS_* overrides)."""
    cfg = _settings(target)
    if isinstance(c, Connection):
        return c, cfg
    if not cfg["host"]:
        raise Exit(
            f"No host for target {target!r}: fill in TARGETS[{target!r}] in fabfile.py, "
            "set APPJS_HOST, or pass -H user@host."
        )
    conn = Connection(host=cfg["host"], user=cfg["user"] or None, port=int(cfg["port"]))
    return conn, cfg


def _repo(cfg: dict, sub: str = "") -> str:
    return f"{cfg['repo_dir'].rstrip('/')}/{sub}".rstrip("/")


def _rsync_repo(conn: Connection, cfg: dict) -> None:
    """Sync the local working copy (including .git, excluding .env/data/caches) to the server."""
    local = Context()
    user_Prefix = f"{conn.user}@" if conn.user else ""
    dest = f"{user_Prefix}{conn.host}:{_repo(cfg)}/"
    local.run(
        f"rsync -az --no-owner --no-group --delete "
        f"-e 'ssh -p {int(conn.port or 22)}' "
        "--include '.env.example' --exclude '.env' --exclude '.env.*' "
        "--exclude 'node_modules' --exclude '.venv' --exclude '__pycache__' "
        "--exclude '.pytest_cache' --exclude 'studio/data' --exclude 'studio/deploy/data' "
        "--exclude 'studio/deploy/logs' --exclude 'autorev/logs' "
        "--exclude 'restyle/build' --exclude 'restyle/app/build' --exclude 'restyle/.gradle' "
        "--exclude 'mirra-android/build' --exclude 'mirra-android/app/build' --exclude 'mirra-android/.gradle' --exclude 'mirra-android/local.properties' "
        "--exclude 'backups' "
        f"./ {shlex.quote(dest)}"
    )


def _update_code(conn: Connection, cfg: dict) -> None:
    branch = shlex.quote(cfg["branch"])
    can_pull = conn.run(
        "GIT_SSH_COMMAND='ssh -o BatchMode=yes -o StrictHostKeyChecking=accept-new' "
        f"git -C {_repo(cfg)} ls-remote origin HEAD >/dev/null 2>&1",
        warn=True,
        hide=True,
    ).ok
    if not can_pull:
        _rsync_repo(conn, cfg)
        with conn.cd(_repo(cfg)):
            conn.run("git log -1 --oneline")
        return
    with conn.cd(_repo(cfg)):
        conn.run("git fetch --prune origin")
        conn.run(f"git checkout {branch}")
        conn.run(f"git pull --ff-only origin {branch}")
        conn.run("git log -1 --oneline")


def _require_env(conn: Connection, cfg: dict, path: str) -> None:
    if conn.run(f"test -f {_repo(cfg, path)}", warn=True, hide=True).failed:
        raise Exit(f"{path} is missing on the server. Run `fab bootstrap`, then edit it there.")


# autorev moves money: refuse to start it with settings that are only safe on a laptop. Each check runs
# on the server and only its exit status comes back, so no secret leaves the machine.
_Q = "[\"']?"  # an optional quote around a .env value


def _env_has(pattern: str, flags: str = "-Eq") -> str:
    return f"grep {flags} {shlex.quote(pattern)} .env"


AUTOREV_PREFLIGHT = [
    (
        _env_has(f"^AUTOREV_SECRET_KEY={_Q}[^\"'[:space:]]{{32,}}")
        + " && ! "
        + _env_has("^AUTOREV_SECRET_KEY=.*change-me"),
        (
            "AUTOREV_SECRET_KEY must be a random string of 32+ characters (openssl rand -hex 32); "
            "it signs console logins"
        ),
    ),
    (
        _env_has(f"^AUTOREV_GATEWAYS={_Q}(razorpay|cashfree|razorpay,cashfree|cashfree,razorpay){_Q}[[:space:]]*$"),
        "AUTOREV_GATEWAYS must be `razorpay`, `cashfree`, or `razorpay,cashfree` (PhonePe isn't approved for production yet)",
    ),
    (
        "! " + _env_has(f"^AUTOREV_WEBHOOK_ALLOW_PRIVATE={_Q}(1|true|yes|on)", "-Eiq"),
        "AUTOREV_WEBHOOK_ALLOW_PRIVATE must not be on in production",
    ),
    (
        _env_has(f"^VITE_API_URL={_Q}https://") + " && " + _env_has(f"^CORS_ORIGINS={_Q}https://"),
        "VITE_API_URL and CORS_ORIGINS must be https://<AUTOREV_DOMAIN> (the console calls the API there)",
    ),
]


def _autorev_preflight(conn: Connection, cfg: dict) -> None:
    problems = []
    with conn.cd(_repo(cfg, "autorev")):
        for check, problem in AUTOREV_PREFLIGHT:
            if conn.run(check, warn=True, hide=True).failed:
                problems.append(problem)
        if conn.run(_env_has("^AUTOREV_SETUP_TOKEN=.+"), warn=True, hide=True).ok:
            print("Note: AUTOREV_SETUP_TOKEN is set in autorev/.env; remove it once the first admin exists.")
    if problems:
        raise Exit("autorev/.env on the server isn't ready for production:\n  - " + "\n  - ".join(problems))


# ── Tasks: checks and first setup ────────────────────────────────────────────────────────────
@task(help={"target": "Server name from TARGETS (default: prod)"})
def check(c, target="prod"):
    """Reach the server and show Docker, Compose and disk space."""
    conn, _ = _conn(c, target)
    conn.run("hostname && uptime")
    conn.run("docker --version && docker compose version")
    conn.run("df -h / | tail -1")


@task(
    help={
        "target": "Server name from TARGETS (default: prod)",
        "sync_local": "Sync local repo over rsync when server has no GitHub deploy key (default: auto)",
    }
)
def bootstrap(c, target="prod", sync_local=None):
    """First setup: clone (or rsync) the repo, create each .env from its example, create Studio's data dir.

    The server needs Docker with the compose plugin, and read access to the GitHub repo (a deploy key)
    or local rsync fallback. Edit the created .env files on the server before the first deploy.
    """
    conn, cfg = _conn(c, target)
    repo = _repo(cfg)
    if conn.run(f"test -d {repo}/.git", warn=True, hide=True).failed:
        if sync_local is None:
            can_clone = conn.run(
                "GIT_SSH_COMMAND='ssh -o BatchMode=yes -o StrictHostKeyChecking=accept-new' "
                f"git ls-remote {REPO_URL} HEAD >/dev/null 2>&1",
                warn=True,
                hide=True,
            ).ok
            sync_local = not can_clone
        if sync_local:
            _rsync_repo(conn, cfg)
        else:
            conn.run(f"git clone --branch {shlex.quote(cfg['branch'])} {REPO_URL} {repo}")
    else:
        _update_code(conn, cfg)

    with conn.cd(repo):
        for env_file, example in ENV_FILES.items():
            created = conn.run(
                f"test -f {env_file} || (cp {example} {env_file} && chmod 600 {env_file} && echo created)",
                hide=True,
            ).stdout.strip()
            print(f"{env_file}: {'created from ' + example if created else 'already there, left alone'}")
        # The Studio image's app user (uid 10001) writes uploads, results and logs here.
        conn.run("mkdir -p studio/deploy/data studio/deploy/logs")
        conn.run(
            "docker run --rm -v \"$PWD/studio/deploy/data:/data\" -v \"$PWD/studio/deploy/logs:/logs\" "
            "alpine chown -R 10001:10001 /data /logs"
        )

    print(
        "\nNext, on the server:\n"
        f"  {repo}/infra/.env          long random passwords, APP_DB_CREATEDB=false, STUDIO_DOMAIN, RESTYLE_DOMAIN\n"
        f"  {repo}/studio/deploy/.env  STUDIO_DB_PASSWORD (= infra's), SECRETS_KEY, OTP_SECRET, SETUP_TOKEN, keys\n"
        f"  {repo}/autorev/.env        AUTOREV_DATABASE_URL (password = infra's AUTOREV_DB_PASSWORD), AUTOREV_SETUP_TOKEN\n"
        "Then: fab deploy"
    )


# ── Tasks: deploy (the server) ───────────────────────────────────────────────────────────────
@task(
    help={
        "target": "Server name from TARGETS (default: prod)",
        "pull": "git pull first (default: yes)",
        "edge": "Also start Caddy for HTTPS domains (default: yes if STUDIO_DOMAIN is set in infra/.env)",
    }
)
def infra(c, target="prod", pull=True, edge=None):
    """Start or update shared Postgres, Redis (and Caddy when domains are set)."""
    conn, cfg = _conn(c, target)
    if pull:
        _update_code(conn, cfg)
    _require_env(conn, cfg, "infra/.env")
    if edge is None:
        has_domain = conn.run(
            f"grep -Eq '^(APPJS_DOMAIN|STUDIO_DOMAIN|RESTYLE_DOMAIN|AUTOREV_DOMAIN|MARKTMAKRS_DOMAIN)=[^[:space:]#]+' {_repo(cfg, 'infra/.env')}",
            warn=True,
            hide=True,
        ).ok
        edge = has_domain
    profile = "--profile edge " if edge else ""
    with conn.cd(_repo(cfg, "infra")):
        conn.run(f"docker compose {profile}pull")
        conn.run(f"docker compose {profile}up -d --remove-orphans")
        if edge:
            conn.run("docker compose exec -T caddy caddy reload --config /etc/caddy/Caddyfile")
        conn.run(f"docker compose {profile}ps")


@task(
    help={
        "target": "Server name from TARGETS (default: prod)",
        "tag": "Image tag to build or run (default: YYYY-MM-DD-<short sha>; with --no-build, TAG from studio/deploy/.env)",
        "pull": "git pull first (default: yes)",
        "build": "Build the images first (default: yes; --no-build runs ones already on the server, e.g. to roll back)",
    }
)
def studio(c, target="prod", tag="", pull=True, build=True):
    """Build and restart Studio (migrate, api, worker, console)."""
    conn, cfg = _conn(c, target)
    if pull:
        _update_code(conn, cfg)
    _require_env(conn, cfg, "studio/deploy/.env")
    if build:
        with conn.cd(_repo(cfg)):
            if not tag:
                sha = conn.run("git rev-parse --short HEAD", hide=True).stdout.strip()
                tag = f"{datetime.now():%Y-%m-%d}-{sha}"
            for name, context in STUDIO_IMAGES.items():
                conn.run(f"docker build -t {name}:{shlex.quote(tag)} -t {name}:latest {context}")
    env = {"TAG": tag} if tag else {}
    with conn.cd(_repo(cfg, "studio/deploy")):
        conn.run("mkdir -p logs && docker run --rm -v \"$PWD/logs:/logs\" alpine chown -R 10001:10001 /logs")
        conn.run(f"{STUDIO_COMPOSE} up -d --remove-orphans", env=env)  # migrate runs before api/worker
        conn.run(f"{STUDIO_COMPOSE} ps", env=env)
    if tag:
        print(f"\nRunning tag {tag}. Set TAG={tag} in studio/deploy/.env so a plain `docker compose up` keeps it.")


@task(
    help={
        "target": "Server name from TARGETS (default: prod)",
        "workers": "Also rebuild the Celery worker, beat and flower (default: yes)",
        "pull": "git pull first (default: yes)",
    }
)
def autorev(c, target="prod", workers=True, pull=True):
    """Build and restart autorev's backend and console (and its Celery workers), after checking its .env."""
    conn, cfg = _conn(c, target)
    if pull:
        _update_code(conn, cfg)
    _require_env(conn, cfg, "autorev/.env")
    _autorev_preflight(conn, cfg)
    with conn.cd(_repo(cfg, "autorev")):
        conn.run("mkdir -p logs")
        conn.run("docker compose up -d --build --remove-orphans")
        if workers:
            conn.run(f"{AUTOREV_WORKERS_COMPOSE} up -d --build --remove-orphans")
        conn.run("docker compose ps")
        if workers:
            conn.run(f"{AUTOREV_WORKERS_COMPOSE} ps")


@task(
    help={
        "target": "Server name from TARGETS (default: prod)",
        "tag": "Studio image tag",
        "build": "Build Studio's images first (default: yes; --no-build runs ones already on the server)",
        "with_autorev": "Also deploy autorev (default: yes; --no-with-autorev skips it)",
    }
)
def deploy(c, target="prod", tag="", build=True, with_autorev=True):
    """Infra, then studio, then autorev (payments; it refuses to start with an unsafe .env)."""
    conn, cfg = _conn(c, target)
    _update_code(conn, cfg)
    infra(conn, target=target, pull=False)
    studio(conn, target=target, tag=tag, pull=False, build=build)
    if with_autorev:
        autorev(conn, target=target, pull=False)
    else:
        print("Skipping autorev (--no-with-autorev). Deploy it with `fab autorev`.")


@task(help={"target": "Server name from TARGETS (default: prod)"})
def autorev_stop(c, target="prod"):
    """Switch autorev off: stop its backend, console and Celery workers. Data stays; `fab autorev` brings it back."""
    conn, cfg = _conn(c, target)
    with conn.cd(_repo(cfg, "autorev")):
        conn.run(f"{AUTOREV_WORKERS_COMPOSE} stop", warn=True)
        conn.run("docker compose stop", warn=True)


# ── Tasks: operate ───────────────────────────────────────────────────────────────────────────
_STACKS = {
    "infra": ("infra", "docker compose --profile edge"),
    "studio": ("studio/deploy", STUDIO_COMPOSE),
    "autorev": ("autorev", "docker compose"),
    "autorev-workers": ("autorev", AUTOREV_WORKERS_COMPOSE),
}


def _stack(name: str) -> tuple[str, str]:
    if name not in _STACKS:
        raise Exit(f"Unknown stack {name!r}. Known: {', '.join(_STACKS)}")
    return _STACKS[name]


@task(help={"target": "Server name from TARGETS (default: prod)"})
def ps(c, target="prod"):
    """Containers of every stack."""
    conn, cfg = _conn(c, target)
    for name, (path, compose) in _STACKS.items():
        print(f"\n== {name}")
        with conn.cd(_repo(cfg, path)):
            conn.run(f"{compose} ps", warn=True)


@task(
    help={
        "stack": f"One of: {', '.join(_STACKS)}",
        "service": "Service in that stack (default: all)",
        "lines": "Lines of history (default: 200)",
        "follow": "Keep following (default: no)",
        "target": "Server name from TARGETS (default: prod)",
    }
)
def logs(c, stack, service="", lines=200, follow=False, target="prod"):
    """Logs of a stack, e.g. `fab logs studio --service api --follow`."""
    conn, cfg = _conn(c, target)
    path, compose = _stack(stack)
    flags = f"--tail {int(lines)}" + (" -f" if follow else "")
    with conn.cd(_repo(cfg, path)):
        conn.run(f"{compose} logs {flags} {shlex.quote(service) if service else ''}", pty=True)


@task(
    help={
        "stack": f"One of: {', '.join(_STACKS)}",
        "service": "Service to restart (default: all in the stack)",
        "target": "Server name from TARGETS (default: prod)",
    }
)
def restart(c, stack, service="", target="prod"):
    """Restart a stack or one of its services."""
    conn, cfg = _conn(c, target)
    path, compose = _stack(stack)
    with conn.cd(_repo(cfg, path)):
        conn.run(f"{compose} restart {shlex.quote(service) if service else ''}")


@task(
    help={
        "download": "Copy the dump to ./backups on this machine (default: yes)",
        "target": "Server name from TARGETS (default: prod)",
    }
)
def backup(c, download=True, target="prod"):
    """Dump the whole `appjs` database (every app's schema) and Studio's data dir on the server."""
    conn, cfg = _conn(c, target)
    stamp = f"{datetime.now():%Y-%m-%d-%H%M%S}"
    remote_dir = _repo(cfg, "../appjs-backups")
    conn.run(f"mkdir -p {remote_dir}")
    db_file = f"{remote_dir}/appjs-{stamp}.dump"
    data_file = f"{remote_dir}/studio-data-{stamp}.tgz"
    with conn.cd(_repo(cfg, "infra")):
        conn.run(f"docker compose exec -T postgres pg_dump -U postgres -Fc appjs > {db_file}")
    conn.run(f"tar czf {data_file} -C {_repo(cfg, 'studio/deploy')} data", warn=True)
    conn.run(f"ls -lh {remote_dir} | tail -5")
    if download:
        os.makedirs("backups", exist_ok=True)
        home = conn.run("echo $HOME", hide=True).stdout.strip()
        remote_path = db_file.replace("~", home, 1)
        conn.get(remote_path, local=f"backups/{os.path.basename(remote_path)}")
        print(f"Downloaded backups/{os.path.basename(remote_path)}")
