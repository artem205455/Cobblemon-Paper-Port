#!/usr/bin/env python3
"""Deploy the built Cobblemon Paper and Velocity plugins to plugged.host."""

from __future__ import annotations

import json
import os
import sys
import time
import uuid
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.parse import quote
from urllib.request import Request, urlopen

PANEL_URL = os.environ.get("PANEL_URL", "https://panel.plugged.host").rstrip("/")
API_KEY = os.environ.get("PANEL_API_KEY", "").strip()
PAPER_JAR = Path("plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar")
VELOCITY_JAR = Path("velocity/build/libs/CobblemonPaperVelocity-0.1.0-SNAPSHOT.jar")
TARGETS = [
    ("PokeLand", PAPER_JAR),
    ("PokeDuel", PAPER_JAR),
]
START_ONLY = ["PokeHub"]
VELOCITY_TARGET = ("PokeVelo", VELOCITY_JAR)
TRANSIENT_STATUSES = {408, 429, 500, 502, 503, 504}


def log(message: str) -> None:
    print(message, flush=True)


def request(
    method: str,
    path: str,
    payload: object | bytes | None = None,
    *,
    content_type: str | None = None,
    timeout: int = 120,
    authenticated: bool = True,
) -> tuple[int, str]:
    url = path if path.startswith(("http://", "https://")) else f"{PANEL_URL}{path}"
    headers = {"Accept": "application/json"}
    if authenticated:
        if not API_KEY:
            raise RuntimeError("PANEL_API_KEY is not set")
        headers["Authorization"] = f"Bearer {API_KEY}"

    data: bytes | None = None
    if isinstance(payload, bytes):
        data = payload
    elif payload is not None:
        if content_type == "application/json" or content_type is None:
            data = json.dumps(payload).encode("utf-8")
            content_type = "application/json"
        else:
            data = str(payload).encode("utf-8")
    if content_type is not None:
        headers["Content-Type"] = content_type
    if data is not None:
        headers["Content-Length"] = str(len(data))

    for attempt in range(1, 7):
        req = Request(url, data=data, headers=headers, method=method)
        try:
            with urlopen(req, timeout=timeout) as resp:
                return resp.status, resp.read().decode("utf-8", "replace")
        except HTTPError as error:
            body = error.read().decode("utf-8", "replace")
            if error.code in TRANSIENT_STATUSES and attempt < 6:
                delay = min(30, 2 ** attempt)
                log(f"  HTTP {error.code} on {method} {path}; retrying in {delay}s")
                time.sleep(delay)
                continue
            raise RuntimeError(
                f"{method} {path} failed with HTTP {error.code}: {body[:800]}"
            ) from error
        except URLError as error:
            if attempt < 6:
                delay = min(30, 2 ** attempt)
                log(f"  Network error on {method} {path}: {error}; retrying in {delay}s")
                time.sleep(delay)
                continue
            raise

    raise RuntimeError(f"{method} {path} failed after retries")


def api_json(method: str, path: str, payload: object | None = None, **kwargs):
    _, body = request(method, path, payload, **kwargs)
    if not body.strip():
        return None
    return json.loads(body)


def list_servers() -> dict[str, dict]:
    data = api_json("GET", "/api/client/servers?page=1&per_page=100&other=false")
    servers = data["servers"]["data"]
    return {server["name"]: server for server in servers}


def stat_file(server_uuid: str, name: str) -> dict | None:
    data = api_json(
        "POST",
        f"/api/client/servers/{server_uuid}/files/stat",
        {"root": "/plugins", "files": [name]},
    )
    for entry in data.get("entries", []):
        if entry.get("name") == name and entry.get("file"):
            return entry
    return None


def delete_file(server_uuid: str, name: str) -> None:
    api_json(
        "POST",
        f"/api/client/servers/{server_uuid}/files/delete",
        {"root": "/plugins", "files": [name], "permanent": True},
    )


def upload_file(server_uuid: str, jar: Path) -> None:
    name = jar.name
    data = api_json("GET", f"/api/client/servers/{server_uuid}/files/upload")
    upload_url = f"{data['url']}&directory={quote('/plugins', safe='')}"

    boundary = f"----CobblemonPaper{uuid.uuid4().hex}"
    header = (
        f"--{boundary}\r\n"
        f'Content-Disposition: form-data; name="files"; filename="{name}"\r\n'
        "Content-Type: application/java-archive\r\n\r\n"
    ).encode("utf-8")
    trailer = f"\r\n--{boundary}--\r\n".encode("utf-8")
    payload = header + jar.read_bytes() + trailer

    log(f"  Uploading {jar.stat().st_size} bytes to /plugins/{name}")
    _, body = request(
        "POST",
        upload_url,
        payload,
        content_type=f"multipart/form-data; boundary={boundary}",
        timeout=600,
        authenticated=False,
    )
    if body.strip() and body.strip() != "{}":
        log(f"  Upload response: {body[:300]}")


def server_resources(server_uuid: str) -> dict:
    data = api_json("GET", f"/api/client/servers/{server_uuid}/resources")
    return data.get("resources", {})


def power(server_uuid: str, action: str) -> None:
    api_json(
        "POST",
        f"/api/client/servers/{server_uuid}/power",
        {"action": action},
    )


def wait_for_running(
    name: str,
    server_uuid: str,
    *,
    previous_uptime: int | None,
    timeout: int = 240,
) -> None:
    deadline = time.monotonic() + timeout
    last_state = None
    while time.monotonic() < deadline:
        resources = server_resources(server_uuid)
        state = resources.get("state")
        uptime = int(resources.get("uptime") or 0)
        if state != last_state:
            log(f"  {name}: {state} (uptime {uptime}s)")
            last_state = state
        if state == "running" and (
            previous_uptime is None or previous_uptime < 60 or uptime < previous_uptime
        ):
            log(f"  {name}: running after restart/start")
            return
        time.sleep(5)
    raise RuntimeError(f"{name} did not reach running state within {timeout}s")


def deploy_target(name: str, jar: Path, servers: dict[str, dict]) -> None:
    server_uuid = servers[name]["uuid"]
    log(f"Deploying {jar.name} to {name} ({server_uuid})")

    before = server_resources(server_uuid)
    previous_uptime = int(before.get("uptime") or 0) if before.get("state") == "running" else None
    action = "restart" if before.get("state") == "running" else "start"

    existing = stat_file(server_uuid, jar.name)
    if existing is not None:
        log(f"  Removing old {jar.name} ({existing.get('size')} bytes)")
        delete_file(server_uuid, jar.name)

    upload_file(server_uuid, jar)

    uploaded = stat_file(server_uuid, jar.name)
    expected_size = jar.stat().st_size
    if uploaded is None or uploaded.get("size") != expected_size:
        raise RuntimeError(
            f"Upload verification failed for {name}: expected {expected_size} bytes, got {uploaded}"
        )
    log(f"  Verified /plugins/{jar.name} ({uploaded['size']} bytes)")

    log(f"  Power action: {action}")
    power(server_uuid, action)

    # Give the container time to stop/restart before polling the new state.
    time.sleep(10)
    wait_for_running(name, server_uuid, previous_uptime=previous_uptime)
    time.sleep(20)

    after = server_resources(server_uuid)
    if after.get("state") != "running":
        raise RuntimeError(f"{name} is not running after deploy: {after.get('state')}")
    log(f"  {name} is running (uptime {after.get('uptime')}s)")


def ensure_started(name: str, server_uuid: str) -> None:
    before = server_resources(server_uuid)
    state = before.get("state")
    if state == "running":
        log(f"{name}: already running (uptime {before.get('uptime')}s)")
        return

    log(f"{name}: {state}; starting lobby server")
    power(server_uuid, "start")
    time.sleep(10)
    wait_for_running(name, server_uuid, previous_uptime=None)
    time.sleep(20)
    after = server_resources(server_uuid)
    if after.get("state") != "running":
        raise RuntimeError(f"{name} is not running after start: {after.get('state')}")
    log(f"  {name} is running (uptime {after.get('uptime')}s)")


def main() -> int:
    if not API_KEY:
        log("PANEL_API_KEY is required")
        return 1
    for jar in (PAPER_JAR, VELOCITY_JAR):
        if not jar.is_file():
            log(f"Missing built JAR: {jar}")
            return 1
        log(f"Built JAR: {jar} ({jar.stat().st_size} bytes)")

    servers = list_servers()
    required = [name for name, _ in TARGETS] + START_ONLY + [VELOCITY_TARGET[0]]
    missing = [name for name in required if name not in servers]
    if missing:
        log(f"Servers missing from panel API: {', '.join(missing)}")
        return 1

    for name, jar in TARGETS:
        deploy_target(name, jar, servers)

    ensure_started(START_ONLY[0], servers[START_ONLY[0]]["uuid"])

    velocity_name, velocity_jar = VELOCITY_TARGET
    deploy_target(velocity_name, velocity_jar, servers)

    log("All four servers deployed/started and running.")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as exc:
        log(f"DEPLOY FAILED: {exc}")
        sys.exit(1)
