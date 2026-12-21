#!/usr/bin/env python3
"""Run the built Shadow JAR on a real Paper 1.21.11 server with MySQL 8.4."""

from __future__ import annotations

import hashlib
import json
import os
from pathlib import Path
import queue
import shutil
import subprocess
import sys
import threading
import time
import zipfile

PAPER_URL = (
    "https://fill-data.papermc.io/v1/objects/"
    "2b1e11c038d4ea44d7932c3bbd00c41b120f7e5b7824dd008fdc4dd18e5e8db1/"
    "paper-1.21.11-133.jar"
)
PLUGIN_JAR = Path("plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar")
GRAAL_VERSION = "25.0.0"
GRAAL_ARTIFACTS = (
    ("org.graalvm.polyglot", "polyglot"),
    ("org.graalvm.js", "js-language"),
    ("org.graalvm.truffle", "truffle-runtime"),
    ("org.graalvm.truffle", "truffle-api"),
    ("org.graalvm.truffle", "truffle-compiler"),
    ("org.graalvm.regex", "regex"),
    ("org.graalvm.shadowed", "icu4j"),
    ("org.graalvm.sdk", "collections"),
    ("org.graalvm.sdk", "nativeimage"),
    ("org.graalvm.sdk", "word"),
    ("org.graalvm.sdk", "jniutils"),
)
WORK_DIR = Path("/tmp/cobblemon-paper-smoke")
MYSQL_NAME = "cobblemon-smoke-mysql"
CLIENT_USER = "CobbleBot"
CLIENT_SCRIPT = Path("scripts/client-smoke.mjs")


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


def run_restart_check(env: dict[str, str]) -> tuple[bool, str, str]:
    log("Restarting Paper 1.21.11 on the same world and MySQL database")
    client_env = env.copy()
    client_env.update(
        {"MC_HOST": "127.0.0.1", "MC_PORT": "25565", "MC_USER": CLIENT_USER}
    )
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
    engine_ready = False
    showdown_ready = False
    host_started = False
    reused = False
    sent_op = False
    started_client = False
    sent_stop = False
    client_process = None
    client_lines: list[str] = []
    client_returncode = None
    deadline = time.time() + 240
    while time.time() < deadline:
        try:
            line = queue_lines.get(timeout=0.5)
        except queue.Empty:
            if process.poll() is not None and queue_lines.empty():
                break
            if client_process is not None and client_process.poll() is not None and not sent_stop:
                if process.stdin is not None:
                    try:
                        process.stdin.write("stop\n")
                        process.stdin.flush()
                        sent_stop = True
                        client_returncode = client_process.returncode
                        log("Restart bot finished; sent /stop to the restarted server")
                    except Exception:
                        pass
            continue
        if line is None:
            break
        lines.append(line)
        print(line, flush=True)
        if "Done (" in line:
            done = True
        if "Cobblemon engine ready:" in line:
            engine_ready = True
        if "Showdown ready:" in line:
            showdown_ready = True
        if "Built-in resource pack host started at " in line:
            host_started = True
        if "Reusing generated resource pack" in line:
            reused = True
        if f"{CLIENT_USER} joined the game" in line and not sent_op:
            if process.stdin is not None:
                try:
                    process.stdin.write(f"op {CLIENT_USER}\n")
                    process.stdin.flush()
                    sent_op = True
                except Exception:
                    pass
        if done and engine_ready and showdown_ready and host_started and not started_client:
            log("Starting restart verification bot")
            client_process = subprocess.Popen(
                ["node", "scripts/restart-smoke.mjs"],
                env=client_env,
                stdin=subprocess.DEVNULL,
                stdout=subprocess.PIPE,
                stderr=subprocess.STDOUT,
                text=True,
                bufsize=1,
            )
            started_client = True

            def client_reader(proc=client_process, collected=client_lines) -> None:
                assert proc.stdout is not None
                for client_line in proc.stdout:
                    clean = client_line.rstrip("\n")
                    collected.append(clean)
                    print(f"[restart-client] {clean}", flush=True)
                proc.wait()

            threading.Thread(target=client_reader, daemon=True).start()
        if client_process is not None and client_process.poll() is not None and not sent_stop:
            if process.stdin is not None:
                try:
                    process.stdin.write("stop\n")
                    process.stdin.flush()
                    sent_stop = True
                    client_returncode = client_process.returncode
                    log("Restart bot finished; sent /stop to the restarted server")
                except Exception:
                    pass
        if sent_stop and process.poll() is not None:
            break
    if client_process is not None and client_process.poll() is None:
        client_process.kill()
        client_process.wait(timeout=10)
    if client_process is not None:
        client_returncode = client_process.returncode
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
    client_output = "\n".join(client_lines)
    ok = True
    if not done or not engine_ready or not showdown_ready or not host_started:
        log("ERROR: restarted Paper did not become ready")
        ok = False
    if not reused:
        log("ERROR: restarted pack host did not reuse the generated resource pack")
        ok = False
    if client_returncode != 0 or "RESTART_SMOKE_RESULT PASSED" not in client_output:
        log(f"ERROR: restart client verification failed (exit {client_returncode})")
        ok = False
    for marker in (
        "Invalid Pokémon payload",
        "Invalid Pokédex payload",
        "Invalid PC box payload",
        "Could not load world NPCs",
    ):
        if marker in output:
            log(f"ERROR: restarted server reported saved data load errors: {marker}")
            ok = False
    return ok, output, client_output


def verify_generated_pack() -> bool:
    path = WORK_DIR / "plugins/Cobblemon/resourcepack/cobblemon-paper-generated.zip"
    if not path.is_file():
        log("ERROR: generated resource pack is missing")
        return False
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    sha256 = digest.hexdigest()
    log(f"Generated pack: bytes={path.stat().st_size} sha256={sha256}")
    required = {
        "pack.mcmeta",
        "COBBLEMON_PAPER_PORT_NOTICE.txt",
        "assets/cobblemon/textures/pokemon/0025_pikachu/pikachu.png",
        "assets/cobblemon/textures/pokemon/0025_pikachu/pikachu_shiny.png",
        "assets/cobblemon/textures/npcs/standard/trainer.png",
        "assets/cobblemonpaper/items/poke_pikachu_male.json",
        "assets/cobblemonpaper/items/poke_pikachu_male__shiny.json",
        "assets/cobblemonpaper/models/poke/pikachu_male.json",
        "assets/cobblemonpaper/models/poke/pikachu_male__shiny.json",
        "assets/cobblemonpaper/items/poke_pikachu_cap_male__cap_partner.json",
        "assets/cobblemonpaper/items/poke_pikachu_male__gigantamax.json",
        "assets/cobblemonpaper/models/npc/trainer.json",
        "assets/cobblemonpaper/items/npc_trainer.json",
        "assets/cobblemon/textures/gui/pc/wallpaper/basic/wallpaper_basic_01.png",
        "assets/cobblemonpaper/items/wallpaper_basic_wallpaper_basic_01.json",
        "assets/cobblemonpaper/models/item/wallpaper_basic_wallpaper_basic_01.json",
        "assets/cobblemonpaper/items/block_pc.json",
        "assets/cobblemonpaper/items/poke_pikachu_male.json",
    }
    try:
        with zipfile.ZipFile(path) as archive:
            bad = archive.testzip()
            if bad is not None:
                log(f"ERROR: corrupted resource pack entry: {bad}")
                return False
            names = archive.namelist()
            if len(names) != len(set(names)):
                log("ERROR: resource pack contains duplicate entry names")
                return False
            name_set = set(names)
            for entry in sorted(required):
                if entry not in name_set:
                    log(f"ERROR: resource pack is missing {entry}")
                    return False
            for entry in names:
                if entry.startswith("assets/cobblemon/bedrock/"):
                    log(f"ERROR: raw bedrock geometry leaked into pack: {entry}")
                    return False
            item_count = 0
            model_count = 0
            for name in names:
                if name.startswith("assets/cobblemonpaper/items/") and name.endswith(".json"):
                    item_count += 1
                    try:
                        data = json.loads(archive.read(name).decode("utf-8"))
                    except Exception as error:
                        log(f"ERROR: invalid item definition {name}: {error}")
                        return False
                    model = data.get("model", {}).get("model") if isinstance(data, dict) else None
                    if isinstance(model, str) and model.startswith("cobblemonpaper:"):
                        expected = "assets/cobblemonpaper/models/" + model.split(":", 1)[1] + ".json"
                        if expected not in name_set:
                            log(f"ERROR: {name} references missing model {expected}")
                            return False
                elif name.startswith("assets/cobblemonpaper/models/") and name.endswith(".json"):
                    model_count += 1
                    try:
                        data = json.loads(archive.read(name).decode("utf-8"))
                    except Exception as error:
                        log(f"ERROR: invalid model {name}: {error}")
                        return False
                    if not isinstance(data, dict):
                        log(f"ERROR: model {name} is not a JSON object")
                        return False
                    parent = data.get("parent")
                    if isinstance(parent, str) and ":" in parent:
                        namespace, parent_path = parent.split(":", 1)
                        base = {
                            "cobblemonpaper": "assets/cobblemonpaper/models/",
                            "cobblemon": "assets/cobblemon/models/",
                        }.get(namespace)
                        if base is not None and base + parent_path + ".json" not in name_set:
                            log(f"ERROR: model {name} references missing parent {parent}")
                            return False
                    textures = data.get("textures", {})
                    if isinstance(textures, dict):
                        for value in textures.values():
                            if not isinstance(value, str) or value.startswith("#"):
                                continue
                            if ":" not in value:
                                continue
                            namespace, texture_path = value.split(":", 1)
                            base = {
                                "cobblemonpaper": "assets/cobblemonpaper/textures/",
                                "cobblemon": "assets/cobblemon/textures/",
                            }.get(namespace)
                            if base is not None and base + texture_path + ".png" not in name_set:
                                log(f"ERROR: model {name} references missing texture {value}")
                                return False
            log(
                f"Resource pack integrity verified: files={len(names)} "
                f"item_definitions={item_count} models={model_count} sha256={sha256}"
            )
            return True
    except zipfile.BadZipFile as error:
        log(f"ERROR: resource pack is not a valid ZIP: {error}")
        return False


def stage_graal_runtime(plugin_config_dir: Path) -> None:
    """Reuse the GraalJS JARs already fetched by Gradle for smoke runs.

    This keeps the runtime smoke test independent of Maven Central rate limits
    (HTTP 429) while the production downloader still works when the cache is
    absent.
    """
    graal_dir = plugin_config_dir / "graaljs"
    graal_dir.mkdir(parents=True, exist_ok=True)
    gradle_home = Path(os.environ.get("GRADLE_USER_HOME", str(Path.home() / ".gradle")))
    cache_root = gradle_home / "caches" / "modules-2" / "files-2.1"
    if not cache_root.is_dir():
        return
    staged = 0
    for group, artifact in GRAAL_ARTIFACTS:
        target = graal_dir / f"{artifact}-{GRAAL_VERSION}.jar"
        if target.is_file() and target.stat().st_size > 1024:
            staged += 1
            continue
        candidates = list((cache_root / group / artifact / GRAAL_VERSION).glob("*/*.jar"))
        if candidates:
            shutil.copy2(candidates[0], target)
            staged += 1
    log(f"Staged {staged}/{len(GRAAL_ARTIFACTS)} GraalJS runtime JARs from the Gradle cache")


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
    plugin_config_dir = WORK_DIR / "plugins" / "Cobblemon"
    plugin_config_dir.mkdir(parents=True, exist_ok=True)
    stage_graal_runtime(plugin_config_dir)
    (plugin_config_dir / "config.yml").write_text(
        "\n".join(
            [
                "database:",
                "  host: \"127.0.0.1\"",
                "  port: 3306",
                "  name: \"cobblemon\"",
                "  username: \"cobblemon\"",
                "  password: \"cobblemon\"",
                "resourcePack:",
                "  host:",
                "    enabled: true",
                "    bind: \"127.0.0.1\"",
                "    port: 8123",
                "",
            ]
        ),
        encoding="utf-8",
    )
    (WORK_DIR / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    (WORK_DIR / "server.properties").write_text(
        "\n".join(
            [
                "online-mode=false",
                "enforce-secure-profile=false",
                "difficulty=peaceful",
                "level-name=smoke",
                "level-type=minecraft:flat",
                "generate-structures=false",
                "spawn-npcs=false",
                "spawn-animals=false",
                "spawn-monsters=false",
                "spawn-protection=0",
                "max-players=2",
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
    sent_op = False
    started_client = False
    client_process = None
    client_lines: list[str] = []
    client_returncode = None
    client_deadline = None
    deadline = time.time() + 480
    engine_ready = False
    host_started = False
    while time.time() < deadline:
        try:
            line = queue_lines.get(timeout=0.5)
        except queue.Empty:
            if process.poll() is not None and queue_lines.empty():
                break
            if client_process is not None and client_process.poll() is not None and not sent_stop:
                if process.stdin is not None:
                    try:
                        process.stdin.write("stop\n")
                        process.stdin.flush()
                        sent_stop = True
                        client_returncode = client_process.returncode
                        log("Client bot finished; sent /stop to the live server")
                    except Exception:
                        pass
            if (client_process is not None and client_process.poll() is None and
                    client_deadline is not None and time.time() > client_deadline):
                log("Client bot timed out; stopping it")
                client_process.kill()
                client_process.wait(timeout=10)
                client_returncode = client_process.returncode
                if process.stdin is not None and not sent_stop:
                    try:
                        process.stdin.write("stop\n")
                        process.stdin.flush()
                        sent_stop = True
                    except Exception:
                        pass
            continue
        if line is None:
            break
        lines.append(line)
        print(line, flush=True)
        if "Cobblemon engine ready:" in line:
            engine_ready = True
        if "Done (" in line:
            done = True
        if "Showdown ready:" in line:
            showdown_ready = True
        if "Built-in resource pack host started at " in line:
            host_started = True
        if "Configuration reloaded." in line:
            reloaded = True
        if f"{CLIENT_USER} joined the game" in line and not sent_op:
            if process.stdin is not None:
                try:
                    process.stdin.write(f"op {CLIENT_USER}\n")
                    process.stdin.flush()
                    sent_op = True
                    log(f"Op'ed the client bot {CLIENT_USER}")
                except Exception:
                    pass
        if done and not sent_reload and process.stdin is not None:
            try:
                process.stdin.write("pokemon reload\n")
                process.stdin.flush()
                sent_reload = True
                log("Sent /pokemon reload to the live server")
            except Exception:
                pass
        if (done and engine_ready and showdown_ready and reloaded and host_started and
                not started_client and client_process is None):
            client_env = env.copy()
            client_env.update(
                {
                    "MC_HOST": "127.0.0.1",
                    "MC_PORT": "25565",
                    "MC_USER": CLIENT_USER,
                }
            )
            log(f"Starting real client verification bot: node {CLIENT_SCRIPT}")
            client_process = subprocess.Popen(
                ["node", str(CLIENT_SCRIPT)],
                env=client_env,
                stdin=subprocess.DEVNULL,
                stdout=subprocess.PIPE,
                stderr=subprocess.STDOUT,
                text=True,
                bufsize=1,
            )
            started_client = True
            client_deadline = time.time() + 340

            def client_reader(proc=client_process, collected=client_lines) -> None:
                assert proc.stdout is not None
                for client_line in proc.stdout:
                    clean = client_line.rstrip("\n")
                    collected.append(clean)
                    print(f"[client] {clean}", flush=True)
                proc.wait()
                collected.append(f"__CLIENT_EXIT__:{proc.returncode}")

            threading.Thread(target=client_reader, daemon=True).start()
        if client_process is not None and client_process.poll() is not None and not sent_stop and process.stdin is not None:
            try:
                process.stdin.write("stop\n")
                process.stdin.flush()
                sent_stop = True
                client_returncode = client_process.returncode
                log("Client bot finished; sent /stop to the live server")
            except Exception:
                pass
        if sent_stop and process.poll() is not None:
            break
    if client_process is not None and client_process.poll() is None:
        client_process.kill()
        client_process.wait(timeout=10)
    if client_process is not None:
        client_returncode = client_process.returncode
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
    if "Built-in resource pack host started at " not in output:
        print("ERROR: the built-in resource pack host did not start", file=sys.stderr)
        failed = True
    if not started_client:
        print("ERROR: the real client verification bot never started", file=sys.stderr)
        failed = True
    client_output = "\n".join(client_lines)
    if client_returncode != 0:
        print(
            f"ERROR: the real client verification bot failed with exit code {client_returncode}",
            file=sys.stderr,
        )
        print("===== Client bot output =====", file=sys.stderr)
        print(client_output, file=sys.stderr)
        print("===== End client bot output =====", file=sys.stderr)
        failed = True
    if "CLIENT_SMOKE_RESULT PASSED" not in client_output:
        print("ERROR: client bot did not report CLIENT_SMOKE_RESULT PASSED", file=sys.stderr)
        if "CLIENT_SMOKE_RESULT" not in client_output:
            print(client_output, file=sys.stderr)
        failed = True
    if not failed:
        restart_ok, _, _ = run_restart_check(env)
        if not restart_ok:
            failed = True
    if not failed and not verify_generated_pack():
        failed = True
    if not failed:
        log("Paper 1.21.11 runtime smoke test passed")
        log(
            "Real client verification passed (GUI, search, drag/drop, detail, doubles, duel invitation/selection/countdown, "
            "world blocks, NPCs, entity riding, cooking, capture, spawns, migration, "
            "original models/textures/sounds, embedded pack host and restart persistence)"
        )
    return 1 if failed else 0


def main() -> int:
    try:
        start_mysql()
        return run_server()
    finally:
        stop_mysql()


if __name__ == "__main__":
    sys.exit(main())
