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

require_entry "com/cobblemon/paper/engine/battles/showdown/GraalShowdownService.class"
require_entry "com/cobblemon/paper/engine/battles/showdown/GraalVmRuntimeLoader.class"
require_entry "com/cobblemon/paper/engine/battles/showdown/ShowdownDiagnostics.class"
require_entry "com/cobblemon/paper/engine/battles/showdown/runtime/GraalShowdownRuntime.class"
require_entry "com/cobblemon/paper/engine/storage/FilePokemonStoreRepository.class"
require_entry "com/cobblemon/paper/plugin/CobblemonPaperPlugin.class"
require_entry "com/cobblemon/paper/plugin/duel/DuelService.class"
require_entry "com/cobblemon/paper/plugin/duel/DuelPayloads.class"
require_entry "com/cobblemon/paper/plugin/duel/DuelScreens.class"
require_entry "com/cobblemon/paper/plugin/duel/DuelGuiListener.class"
require_entry "com/cobblemon/paper/plugin/duel/DuelGuiHolder.class"
require_entry "com/cobblemon/paper/plugin/command/DuelCommands.class"
require_entry "com/cobblemon/paper/duel/protocol/DuelProtocol.class"
require_entry "com/cobblemon/paper/duel/state/DuelStateMachine.class"
require_entry "com/cobblemon/paper/duel/state/DuelSession.class"
require_entry "com/cobblemon/paper/duel/state/DuelBattleStarts.class"
require_entry "plugin.yml"
require_entry "config.yml"
require_entry "META-INF/cobblemon/paper/pokemon-animation-files.txt"
require_entry "META-INF/cobblemon/paper/pokemon-particle-files.txt"
require_entry "META-INF/cobblemon/paper/action-effect-files.txt"
require_entry "META-INF/cobblemon/paper/species-files.txt"
require_entry "META-INF/cobblemon/paper/dex-files.txt"
require_entry "META-INF/cobblemon/paper/dex-entry-files.txt"
require_entry "META-INF/cobblemon/paper/spawn-pool-files.txt"
require_entry "META-INF/cobblemon/paper/spawn-preset-files.txt"
require_entry "META-INF/cobblemon/paper/tm-files.txt"
require_entry "META-INF/cobblemon/paper/berry-files.txt"
require_entry "META-INF/cobblemon/paper/fossil-files.txt"
require_entry "META-INF/cobblemon/paper/poke-rod-files.txt"
require_entry "META-INF/cobblemon/paper/mechanics-files.txt"
require_entry "META-INF/cobblemon/paper/npc-files.txt"
require_entry "META-INF/cobblemon/paper/npc-preset-files.txt"
require_entry "META-INF/cobblemon/paper/tag-files.txt"
require_entry "META-INF/cobblemon/paper/ride-settings-files.txt"
require_entry "META-INF/cobblemon/paper/seasoning-files.txt"
require_entry "META-INF/cobblemon/paper/cooking-recipe-files.txt"
require_entry "data/cobblemon/species/generation1/pikachu.json"
require_entry "data/cobblemon/dexes/kanto.json"
require_entry "data/cobblemon/dex_entries/pokemon/kanto/pikachu.json"
require_entry "data/cobblemon/spawn_pool_world/0025_pikachu.json"
require_entry "data/cobblemon/spawn_detail_presets/natural.json"
require_entry "data/cobblemon/spawning/best-spawner-config.json"
require_entry "data/cobblemon/tms/thunderbolt.json"
require_entry "data/cobblemon/berries/cheri_berry.json"
require_entry "data/cobblemon/fossils/omanyte.json"
require_entry "data/cobblemon/pokerods/poke_rod.json"
require_entry "data/cobblemon/mechanics/potions.json"
require_entry "data/cobblemon/npcs/standard.json"
require_entry "data/cobblemon/npc_presets/battler_test.json"
require_entry "data/cobblemon/tags/worldgen/biome/is_jungle.json"
require_entry "data/cobblemon/ride_settings/horse.json"
require_entry "data/cobblemon/seasonings/egg.json"
require_entry "data/cobblemon/recipe/campfire_pot/mighty_candy_l.json"
require_entry "data/cobblemon/showdown.zip"
require_entry "data/cobblemon/showdown.json"
require_entry "META-INF/cobblemon/paper/original-asset-files.txt"
require_entry "META-INF/cobblemon/paper/pokemon-model-files.txt"
require_entry "data/cobblemon/port-assets/assets/cobblemon/bedrock/pokemon/models/0025_pikachu/pikachu_male.geo.json"
require_entry "data/cobblemon/port-assets/assets/cobblemon/textures/pokemon/0025_pikachu/pikachu.png"
require_entry "data/cobblemon/port-assets/assets/cobblemon/bedrock/npcs/models/trainer.geo.json"
require_entry "data/cobblemon/port-assets/assets/cobblemon/textures/npcs/standard/trainer.png"
require_entry "data/cobblemon/port-assets/assets/cobblemon/textures/gui/pc/wallpaper/basic/wallpaper_basic_01.png"
require_entry "data/cobblemon/port-assets/assets/cobblemon/models/item/tm/electric_tm.json"
require_entry "data/cobblemon/port-assets/assets/cobblemon/models/item/cheri_berry.json"
require_entry "data/cobblemon/port-assets/assets/cobblemon/textures/item/berries/cheri_berry.png"
require_entry "data/cobblemon/port-assets/assets/cobblemon/sounds.json"
require_entry "data/cobblemon/port-assets/assets/cobblemon/sounds/use_item.ogg"
require_entry "data/cobblemon/particle-assets/assets/cobblemon/bedrock/particles/activates/protect/protect-block.particle.json"
require_entry "data/cobblemon/particle-assets/assets/cobblemon/bedrock/particles/moves/ember/ember_actor.particle.json"
require_entry "data/cobblemon/port-assets/assets/cobblemon/textures/particle/moves/protect_block.png"
require_entry "data/cobblemon/port-assets/assets/cobblemon/textures/particle/balls/pokeball/ballsparkle.png"
require_entry "data/cobblemon/action_effects/moves/ember.json"
require_entry "data/cobblemon/action_effects/statuses/burn.json"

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

dex_count="$(unzip -p "$JAR" META-INF/cobblemon/paper/dex-files.txt | grep -c '\.json$' || true)"
dex_entry_count="$(unzip -p "$JAR" META-INF/cobblemon/paper/dex-entry-files.txt | grep -c '\.json$' || true)"
spawn_pool_count="$(unzip -p "$JAR" META-INF/cobblemon/paper/spawn-pool-files.txt | grep -c '\.json$' || true)"
spawn_preset_count="$(unzip -p "$JAR" META-INF/cobblemon/paper/spawn-preset-files.txt | grep -c '\.json$' || true)"
tag_count="$(unzip -p "$JAR" META-INF/cobblemon/paper/tag-files.txt | grep -c '\.json$' || true)"
tm_count="$(unzip -p "$JAR" META-INF/cobblemon/paper/tm-files.txt | grep -c '\.json$' || true)"
berry_count="$(unzip -p "$JAR" META-INF/cobblemon/paper/berry-files.txt | grep -c '\.json$' || true)"
fossil_count="$(unzip -p "$JAR" META-INF/cobblemon/paper/fossil-files.txt | grep -c '\.json$' || true)"
rod_count="$(unzip -p "$JAR" META-INF/cobblemon/paper/poke-rod-files.txt | grep -c '\.json$' || true)"
mechanics_count="$(unzip -p "$JAR" META-INF/cobblemon/paper/mechanics-files.txt | grep -c '\.json$' || true)"
npc_count="$(unzip -p "$JAR" META-INF/cobblemon/paper/npc-files.txt | grep -c '\.json$' || true)"
npc_preset_count="$(unzip -p "$JAR" META-INF/cobblemon/paper/npc-preset-files.txt | grep -c '\.json$' || true)"
ride_count="$(unzip -p "$JAR" META-INF/cobblemon/paper/ride-settings-files.txt | grep -c '\.json$' || true)"
seasoning_count="$(unzip -p "$JAR" META-INF/cobblemon/paper/seasoning-files.txt | grep -c '\.json$' || true)"
cooking_recipe_count="$(unzip -p "$JAR" META-INF/cobblemon/paper/cooking-recipe-files.txt | grep -c '\.json$' || true)"
if [ "$dex_count" -lt 10 ]; then
  echo "ERROR: expected at least 10 dex files, found $dex_count" >&2
  exit 1
fi
if [ "$dex_entry_count" -lt 1000 ]; then
  echo "ERROR: expected at least 1000 dex entry files, found $dex_entry_count" >&2
  exit 1
fi
if [ "$spawn_pool_count" -lt 850 ]; then
  echo "ERROR: expected at least 850 spawn pool files, found $spawn_pool_count" >&2
  exit 1
fi
if [ "$spawn_preset_count" -lt 15 ]; then
  echo "ERROR: expected at least 15 spawn detail preset files, found $spawn_preset_count" >&2
  exit 1
fi
if [ "$tag_count" -lt 450 ]; then
  echo "ERROR: expected at least 450 tag files, found $tag_count" >&2
  exit 1
fi
if [ "$tm_count" -lt 330 ]; then
  echo "ERROR: expected at least 330 TM files, found $tm_count" >&2
  exit 1
fi
if [ "$berry_count" -lt 70 ]; then
  echo "ERROR: expected at least 70 berry files, found $berry_count" >&2
  exit 1
fi
if [ "$fossil_count" -lt 15 ]; then
  echo "ERROR: expected at least 15 fossil files, found $fossil_count" >&2
  exit 1
fi
if [ "$rod_count" -lt 48 ]; then
  echo "ERROR: expected at least 48 poké rod files, found $rod_count" >&2
  exit 1
fi
if [ "$mechanics_count" -lt 5 ]; then
  echo "ERROR: expected at least 5 mechanics files, found $mechanics_count" >&2
  exit 1
fi
if [ "$npc_count" -lt 4 ]; then
  echo "ERROR: expected at least 4 NPC files, found $npc_count" >&2
  exit 1
fi
if [ "$npc_preset_count" -lt 1 ]; then
  echo "ERROR: expected at least 1 NPC preset file, found $npc_preset_count" >&2
  exit 1
fi
if [ "$ride_count" -lt 13 ]; then
  echo "ERROR: expected at least 13 ride settings files, found $ride_count" >&2
  exit 1
fi
if [ "$seasoning_count" -lt 84 ]; then
  echo "ERROR: expected at least 84 seasoning files, found $seasoning_count" >&2
  exit 1
fi
if [ "$cooking_recipe_count" -lt 116 ]; then
  echo "ERROR: expected at least 116 campfire pot recipe files, found $cooking_recipe_count" >&2
  exit 1
fi
asset_index_count="$(unzip -p "$JAR" META-INF/cobblemon/paper/original-asset-files.txt | grep -c . || true)"
asset_item_model_count="$(unzip -p "$JAR" META-INF/cobblemon/paper/original-asset-files.txt | grep -c '^assets/cobblemon/models/item/.*\.json$' || true)"
asset_texture_count="$(unzip -p "$JAR" META-INF/cobblemon/paper/original-asset-files.txt | grep -c '^assets/cobblemon/textures/.*' || true)"
asset_particle_texture_count="$(unzip -p "$JAR" META-INF/cobblemon/paper/original-asset-files.txt | grep -c '^assets/cobblemon/textures/particle/.*\.png$' || true)"
asset_sound_count="$(unzip -p "$JAR" META-INF/cobblemon/paper/original-asset-files.txt | grep -c '^assets/cobblemon/sounds/.*\.ogg$' || true)"
particle_count="$(unzip -p "$JAR" META-INF/cobblemon/paper/pokemon-particle-files.txt | grep -c '\.particle\.json$' || true)"
action_effect_count="$(unzip -p "$JAR" META-INF/cobblemon/paper/action-effect-files.txt | grep -c '\.json$' || true)"
if [ "$asset_index_count" -lt 500 ]; then
  echo "ERROR: expected at least 500 original asset entries, found $asset_index_count" >&2
  exit 1
fi
if [ "$asset_item_model_count" -lt 200 ]; then
  echo "ERROR: expected at least 200 original item model entries, found $asset_item_model_count" >&2
  exit 1
fi
if [ "$asset_texture_count" -lt 100 ]; then
  echo "ERROR: expected at least 100 original texture entries, found $asset_texture_count" >&2
  exit 1
fi
if [ "$asset_particle_texture_count" -lt 400 ]; then
  echo "ERROR: expected at least 400 original particle textures, found $asset_particle_texture_count" >&2
  exit 1
fi
if [ "$asset_sound_count" -lt 50 ]; then
  echo "ERROR: expected at least 50 original sound entries, found $asset_sound_count" >&2
  exit 1
fi
if [ "$particle_count" -lt 1000 ]; then
  echo "ERROR: expected at least 1000 original particle effects, found $particle_count" >&2
  exit 1
fi
if [ "$action_effect_count" -lt 150 ]; then
  echo "ERROR: expected at least 150 original action effects, found $action_effect_count" >&2
  exit 1
fi
showdown_bytes="$(unzip -p "$JAR" data/cobblemon/showdown.zip | wc -c)"
if [ "$showdown_bytes" -lt 100000 ]; then
  echo "ERROR: data/cobblemon/showdown.zip is too small ($showdown_bytes bytes)" >&2
  exit 1
fi

if ! unzip -p "$JAR" plugin.yml | grep -q "version: '0.1.0-SNAPSHOT'"; then
  echo "ERROR: plugin.yml version was not expanded" >&2
  exit 1
fi

if unzip -p "$JAR" plugin.yml | grep -q '^libraries:'; then
  echo "ERROR: plugin.yml must not declare GraalVM libraries; the plugin loads them into plugins/Cobblemon/graaljs" >&2
  exit 1
fi

if grep -q "^org/graalvm/" "$ENTRIES"; then
  echo "ERROR: GraalVM classes must not be bundled in the plugin JAR" >&2
  exit 1
fi

if ! unzip -p "$JAR" META-INF/services/java.sql.Driver | grep -qx "com.cobblemon.paper.libs.mysql.cj.jdbc.Driver"; then
  echo "ERROR: MySQL JDBC driver service file was not relocated correctly" >&2
  exit 1
fi

echo "Shadow JAR verification passed: $JAR ($species_count species JSON files, $dex_count dexes, $dex_entry_count dex entries, $spawn_pool_count spawn pools, $tag_count tags, $tm_count TMs, $berry_count berries, $fossil_count fossils, $rod_count poké rods, $npc_count NPCs, $npc_preset_count NPC presets, $ride_count ride settings, $seasoning_count seasonings, $cooking_recipe_count cooking recipes, $asset_item_model_count original item models, $asset_texture_count original textures, $asset_particle_texture_count original particle textures, $asset_sound_count original sounds, $particle_count original particle effects, $action_effect_count original action effects, $showdown_bytes-byte showdown.zip)"
