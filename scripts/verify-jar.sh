#!/usr/bin/env bash
set -euo pipefail

JAR="plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar"
if [ ! -f "$JAR" ]; then
  echo "ERROR: expected JAR not found: $JAR" >&2
  exit 1
fi

ENTRIES="$(mktemp)"
trap 'rm -f "$ENTRIES"' EXIT
jar tf "$JAR" | sort -u > "$ENTRIES"

require_entry() {
  if ! grep -qx "$1" "$ENTRIES"; then
    echo "ERROR: missing JAR entry: $1" >&2
    exit 1
  fi
}

require_prefix() {
  if ! grep -q "^$1" "$ENTRIES"; then
    echo "ERROR: missing relocated classes under: $1" >&2
    exit 1
  fi
}

forbid_prefix() {
  if grep -q "^$1" "$ENTRIES"; then
    echo "ERROR: forbidden or server-provided package found in JAR: $1" >&2
    exit 1
  fi
}

require_entry "com/cobblemon/paper/plugin/CobblemonPaperPlugin.class"
require_entry "plugin.yml"
require_entry "config.yml"
require_entry "META-INF/cobblemon/paper/species-files.txt"
require_entry "META-INF/cobblemon/paper/dex-files.txt"
require_entry "META-INF/cobblemon/paper/spawn-pool-files.txt"
require_entry "data/cobblemon/species/generation1/pikachu.json"
require_prefix "data/cobblemon/dexes/"
require_prefix "data/cobblemon/spawn_pool_world/"

require_prefix "com/cobblemon/paper/libs/gson/"
require_prefix "com/cobblemon/paper/libs/hikari/"
require_prefix "com/cobblemon/paper/libs/mysql/"

for forbidden in \
  "net/fabricmc/" \
  "net/neoforged/" \
  "net/minecraftforge/" \
  "org/spongepowered/" \
  "org/bukkit/" \
  "io/papermc/paper/" \
  "com/mojang/brigadier/" \
  "org/slf4j/"; do
  forbid_prefix "$forbidden"
done

species_count="$(grep -c '^data/cobblemon/species/.*\.json$' "$ENTRIES" || true)"
if [ "$species_count" -ne 1025 ]; then
  echo "ERROR: expected 1025 species JSON files, found $species_count" >&2
  exit 1
fi

if ! unzip -p "$JAR" plugin.yml | grep -q "version: '0.1.0-SNAPSHOT'"; then
  echo "ERROR: plugin.yml version was not expanded" >&2
  exit 1
fi

if ! unzip -p "$JAR" META-INF/services/java.sql.Driver | grep -qx "com.cobblemon.paper.libs.mysql.cj.jdbc.Driver"; then
  echo "ERROR: MySQL JDBC driver service file was not relocated correctly" >&2
  exit 1
fi

echo "Shadow JAR verification passed: $JAR ($species_count species JSON files)"
