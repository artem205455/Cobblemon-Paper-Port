#!/usr/bin/env python3
"""Run the built Shadow JAR on a real Paper 1.21.11 server with MySQL 8.4."""

from __future__ import annotations

import os
from pathlib import Path
import queue
import shutil
import subprocess
import sys
import threading
import time

PAPER_URL = (
    "https://fill-data.papermc.io/v1/objects/"
    "2b1e11c038d4ea44d7932c3bbd00c41b120f7e5b7824dd008fdc4dd18e5e8db1/"
    "paper-1.21.11-133.jar"
)
PLUGIN_JAR = Path("plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar")
WORK_DIR = Path("/tmp/cobblemon-paper-smoke")
MYSQL_NAME = "cobblemon-smoke-mysql"


def log(message: str) -> None:
    print(f"[paper-smoke] {message}", flush=True)


def start_mysql() -> None:
    subprocess.run(
        ["docker", "rm", "-f", MYSQL_NAME],
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )
    subprocess.run(
        [
            "docker", "run", "--rm", "-d", "--name", MYSQL_NAME,
            "-e", "MYSQL_ROOT_PASSWORD=root",
            "-e", "MYSQL_DATABASE=cobblemon",
            "-e", "MYSQL_USER=cobblemon",
            "-e", "MYSQL_PASSWORD=cobblemon",
            "-p", "3307:3306",
            "mysql:8.4",
        ],
        check=True,
        stdout=subprocess.DEVNULL,
    )
    deadline = time.time() + 90
    while time.time() < deadline:
        result = subprocess.run(
            [
                "docker", "exec", MYSQL_NAME, "mysqladmin", "ping",
                "-h", "127.0.0.1", "-ucobblemon", "-pcobblemon", "--silent",
            ],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        if result.returncode == 0:
            log("MySQL 8.4 is ready")
            return
        time.sleep(1)
    raise RuntimeError("MySQL did not become ready within 90 seconds")


def stop_mysql() -> None:
    subprocess.run(
        ["docker", "rm", "-f", MYSQL_NAME],
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )


def run_server() -> int:
    if not PLUGIN_JAR.is_file():
        print(f"ERROR: missing plugin JAR {PLUGIN_JAR}", file=sys.stderr)
        return 1
    if WORK_DIR.exists():
        shutil.rmtree(WORK_DIR)
    (WORK_DIR / "plugins").mkdir(parents=True)
    paper_jar = WORK_DIR / "paper.jar"
    log("Downloading Paper 1.21.11 build 133")
    subprocess.run(
        [
            "curl", "-fsSL", "--retry", "3", "--retry-delay", "2",
            "-A",
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 "
            "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36",
            "-o", str(paper_jar), PAPER_URL,
        ],
        check=True,
    )
    if paper_jar.stat().st_size < 10_000_000:
        raise RuntimeError(
            f"Paper download is too small: {paper_jar.stat().st_size} bytes"
        )
    shutil.copy2(PLUGIN_JAR, WORK_DIR / "plugins" / PLUGIN_JAR.name)
    (WORK_DIR / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    (WORK_DIR / "server.properties").write_text(
        "\n".join(
            [
                "online-mode=false",
                "level-name=smoke",
                "level-type=minecraft:flat",
                "generate-structures=false",
                "spawn-npcs=false",
                "spawn-animals=false",
                "spawn-monsters=false",
                "spawn-protection=0",
                "max-players=1",
                "view-distance=2",
                "simulation-distance=2",
                "motd=Cobblemon Paper smoke test",
                "",
            ]
        ),
        encoding="utf-8",
    )
    env = os.environ.copy()
    env.update(
        {
            "COBBLEMON_DB_HOST": "127.0.0.1",
            "COBBLEMON_DB_PORT": "3307",
            "COBBLEMON_DB_NAME": "cobblemon",
            "COBBLEMON_DB_USER": "cobblemon",
            "COBBLEMON_DB_PASSWORD": "cobblemon",
        }
    )
    log("Starting Paper 1.21.11 server")
    process = subprocess.Popen(
        ["java", "-Xms512M", "-Xmx1G", "-jar", "paper.jar", "--nogui"],
        cwd=WORK_DIR,
        env=env,
        stdin=subprocess.PIPE,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        bufsize=1,
    )
    lines: list[str] = []
    queue_lines: queue.Queue[str | None] = queue.Queue()

    def reader() -> None:
        assert process.stdout is not None
        for line in process.stdout:
            queue_lines.put(line.rstrip("\n"))
        queue_lines.put(None)

    threading.Thread(target=reader, daemon=True).start()

    done = False
    showdown_ready = False
    reloaded = False
    sent_reload = False
    sent_stop = False
    deadline = time.time() + 240
    while time.time() < deadline:
        try:
            line = queue_lines.get(timeout=0.5)
        except queue.Empty:
            if process.poll() is not None and queue_lines.empty():
                break
            continue
        if line is None:
            break
        lines.append(line)
        print(line, flush=True)
        if "Done (" in line:
            done = True
        if "Showdown ready:" in line:
            showdown_ready = True
        if "Configuration reloaded." in line:
            reloaded = True
        if done and not sent_reload and process.stdin is not None:
            try:
                process.stdin.write("pokemon reload\n")
                process.stdin.flush()
                sent_reload = True
                log("Sent /pokemon reload to the live server")
            except Exception:
                pass
        if sent_reload and showdown_ready and reloaded and not sent_stop and process.stdin is not None:
            try:
                process.stdin.write("stop\n")
                process.stdin.flush()
                sent_stop = True
                log("Sent /stop to the live server")
            except Exception:
                pass
        if sent_stop and process.poll() is not None:
            break
    if process.poll() is None:
        try:
            if process.stdin is not None and not sent_stop:
                process.stdin.write("stop\n")
                process.stdin.flush()
        except Exception:
            pass
        try:
            process.wait(timeout=30)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait(timeout=10)

    output = "\n".join(lines)
    failed = False
    if "Cobblemon is disabled" in output:
        print("ERROR: Cobblemon disabled itself during startup", file=sys.stderr)
        failed = True
    if "Done (" not in output:
        print("ERROR: Paper 1.21.11 did not finish startup", file=sys.stderr)
        failed = True
    if "Showdown ready:" not in output:
        print("ERROR: the plugin did not report Showdown ready", file=sys.stderr)
        failed = True
    if "Configuration reloaded." not in output:
        print("ERROR: /pokemon reload did not execute on Paper", file=sys.stderr)
        failed = True
    if not failed:
        log("Paper 1.21.11 runtime smoke test passed")
    return 1 if failed else 0


def main() -> int:
    try:
        start_mysql()
        return run_server()
    finally:
        stop_mysql()


if __name__ == "__main__":
    sys.exit(main())
