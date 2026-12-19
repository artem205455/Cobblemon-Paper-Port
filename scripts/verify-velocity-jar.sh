#!/usr/bin/env bash
set -euo pipefail

JAR="velocity/build/libs/CobblemonPaperVelocity-0.1.0-SNAPSHOT.jar"
if [ ! -f "$JAR" ]; then
  echo "ERROR: expected Velocity plugin JAR not found: $JAR" >&2
  exit 1
fi

ENTRIES="$(mktemp)"
trap 'rm -f "$ENTRIES"' EXIT
jar tf "$JAR" | sort -u > "$ENTRIES"

require_entry() {
  if ! grep -qx "$1" "$ENTRIES"; then
    echo "ERROR: missing Velocity JAR entry: $1" >&2
    exit 1
  fi
}

require_entry "velocity-plugin.json"
require_entry "com/cobblemon/paper/velocity/CobblemonVelocityPlugin.class"
require_entry "com/cobblemon/paper/velocity/DuelCoordinator.class"
require_entry "com/cobblemon/paper/velocity/DuelsCommand.class"
require_entry "com/cobblemon/paper/duel/protocol/DuelProtocol.class"
require_entry "com/cobblemon/paper/duel/state/DuelBattleStarts.class"

if ! unzip -p "$JAR" velocity-plugin.json | grep -q '"id": "cobblemonpaper-velocity"'; then
  echo "ERROR: velocity-plugin.json is missing the plugin id" >&2
  exit 1
fi
if ! unzip -p "$JAR" velocity-plugin.json | grep -q '"main": "com.cobblemon.paper.velocity.CobblemonVelocityPlugin"'; then
  echo "ERROR: velocity-plugin.json is missing the main class" >&2
  exit 1
fi
if ! unzip -p "$JAR" velocity-plugin.json | grep -q '"version": "0.1.0-SNAPSHOT"'; then
  echo "ERROR: velocity-plugin.json version was not expanded" >&2
  exit 1
fi
for forbidden in \
  "com/velocitypowered/" \
  "io/papermc/" \
  "org/bukkit/" \
  "org/slf4j/"; do
  if grep -q "^$forbidden" "$ENTRIES"; then
    echo "ERROR: server/proxy-provided package found in Velocity JAR: $forbidden" >&2
    exit 1
  fi
done
if ! unzip -tq "$JAR" > /dev/null; then
  echo "ERROR: Velocity JAR failed the ZIP integrity test" >&2
  exit 1
fi

echo "Velocity plugin JAR verification passed: $JAR"
