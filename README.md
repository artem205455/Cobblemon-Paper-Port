# Cobblemon Paper Port

Standalone Paper 1.21.11 / Java 21 / Kotlin plugin port of Cobblemon server
systems using original Cobblemon JSON data, original formulas and the bundled
Showdown simulator. The repository is a work in progress; see
`docs/FINAL_PORT_STATUS.md` for the exact list of implemented and remaining
features.

## Implemented in the current tree

- **Engine data** — original species and forms (1025 species), Pokédexes and
  dex entries, spawn pools, spawn presets, Cobblemon tags, 334 TMs, 70
  berries, 15 fossils, 48 Poké Rods, 4 NPCs + 1 NPC preset, 5 mechanics
  files, 13 ride settings, 84 seasonings, 116 campfire pot recipes, and
  Showdown `showdown.zip` / `showdown.json`.
- **Stats and Pokémon model** — original stat, IV/EV, nature and experience
  formulas; species/form/ability/moves/evolution progress/defeated snapshots
  and numeric species features; canonical JSON payload codec; held item
  effects for Everstone, Soothe Bell, Macho Brace and Power items.
- **Showdown data and battles** — moves, abilities, held items and the type
  chart are loaded from the real Showdown bundle in GraalJS. Real Showdown
  wild battles, capture during battle, fleeing and forfeiting run through a
  synchronous `BattleStream` bridge (no Node event loop is required); battle
  rewards (experience, EV yields and evolution progress) use Showdown's
  protocol. CI runs real Showdown battles in GraalJS.
- **Wild drops** — original species/form `drops` tables are parsed (amount,
  percentages, quantity ranges); defeating a wild Pokémon rolls its drops and
  gives the items to the winning player.
- **Capture** — the Cobblemon/Gen 9 capture formula with ball condition
  multipliers, status/level/difficulty modifiers, critical capture, and the
  Pokédex seen/caught rules.
- **Evolution** — the original evolution JSON requirements (level, friendship,
  items, held items, time, weather, moon phase, biome, structure, moves,
  move types, abilities, stats, trade, advancements, progress counters,
  negate/any/chance, `property_range`, `attack_defence_ratio`) and their
  application with time-of-day/weather/biome/structure contexts supplied by
  the adapter; Wurmple's `cocoon_species` string property is persisted and
  selects Silcoon or Cascoon.
- **Breeding** — egg-group/Ditto compatibility, undiscovered rules, baby
  species through the original `preEvolution` chain, inherited 3 IVs (5 with
  Destiny Knot), Power items, Everstone nature, hidden/standard ability
  inheritance, egg moves and shared level-up/TM moves, egg step counts and
  Paper egg items that hatch while walking.
- **Pokédex** — original dex and dex-entry loading, aggregate dex resolution
  (`national`), multi-form unlock rules, monotonic seen/caught progress, and
  persistence with the player aggregate.
- **Spawning** — original spawn-pool world details, presets, weight
  multipliers (both `weightMultiplier` and `weightMultipliers` JSON forms),
  bucket weights, spawn selector, fishing/seafloor position types, and Paper
  wild marker entities that can be right-clicked to battle or capture.
  Conditions cover biomes, time, weather, poke snack, sky/block light, Y,
  depth, fluid, sky visibility, lure levels, moon phase, slime chunks, rod
  type, bait, X bounds, blocks, structures and dimensions. The spawner builds
  surface (grounded or surface water), submerged water, seafloor under a water
  column and random cave-floor (two air blocks above a solid floor) candidates
  and tries shuffled candidates until a spawn pick matches.
- **Riding** — the 13 original `ride_settings` controller files and every
  species/form `riding` block are loaded (current `behaviours` maps and the
  legacy singular `behaviour` + top-level `stats` form, merged into the
  behaviour's style). `q.get_ride_stats('STAT', 'STYLE', max, min)` and its
  arithmetic/multipliers are evaluated against species ride stat ranges plus
  stored ride boosts. `/cobblemon ride <slot>` / `dismount` select LAND,
  LIQUID or AIR from the player's environment, apply `speedExpr`,
  `walkSpeed`/`flySpeed` and `jumpExpr`, drain and regenerate stamina
  (`staminaExpr`, `infiniteStamina`), spawn the `(LAND)`/`(AIR)`/`(LIQUID)`
  marker ArmorStand that follows the rider, and dismount on sneak, quit or
  join.
- **Cooking** — original seasonings (84 files + the 70 berries sideloaded as
  seasonings), shape/shapeless campfire pot recipes (116) and
  `aprijuices.json` (`statPointFlavourThresholds`,
  `cookingQualityPointThresholds`, apricorn stat effects). Recipe processors
  (`ingredient`, `food`, `flavour`, `mob_effects`, `food_colour`,
  `spawn_bait`, `ride_boosts`) build cooked results with flavours, food,
  effects, quality and riding boosts; `/cobblemon cook` and
  `/cobblemon usecooked` use them, and the Campfire Pot world block stores
  ingredients/seasonings in its TileState, matches recipes by partitioning the
  stored items into recipe ingredients and leftover seasonings, drops the
  cooked item with quality/flavour/effect lore and applies its ride boosts to
  a party Pokémon.
- **World blocks** — PC, Healing Machine, Pasture, TM Machine and Campfire Pot
  block items with generated `block_<id>` item models and numeric
  custom_model_data. Placed blocks keep their `world_block` PDC: the PC opens
  the Party/PC GUI, the Healing Machine restores the whole party, the Pasture
  opens a 16-slot pasture GUI (deposit/withdraw with `Pasture:` marker
  ArmorStands), the TM Machine opens a paged GUI over all 334 TMs and crafts
  with `blank_tm` plus the original recipe ingredients (`electric_gem` x9 +
  `magnet` for Thunderbolt), and the Campfire Pot runs the cooking recipes.
  Breaking a machine block returns its item with the stored data.
- **World NPC trainers** — `/cobblemon npc spawn <npc>`, `npc list` and
  `npc remove <trainer>` persist placements in
  `plugins/Cobblemon/world_npcs.json`, spawn invisible ArmorStands named
  `<name> (Trainer)` with the trainer id in PDC, respawn them when their
  chunk loads, protect them from damage and start the original NPC trainer
  battle (built from the NPC JSON party) on right-click.
- **Legacy data import** — `LegacyPokemonImporter` accepts old JSON, NBT/SNBT
  (compounds, lists, typed arrays, numeric suffixes) and MongoDB Extended
  JSON (`$numberInt`, `$numberLong`, `$numberDouble`, `$binary`, `$uuid`,
  UUID int arrays and nested `pokemon` payloads) and converts legacy
  stats, moves, features, counters, nickname, ability, gender, nature, held
  item and caught ball into the canonical Pokémon payload.
- **Item effects** — out-of-battle use of original TMs (learnable-move check,
  benching when four slots are full), berries (status cures, healing, PP,
  EV-lowering friendship), medicines (potions, status cures, revives,
  revival herb, remedies, ethers/elixirs), mints, vitamins, feathers, mochi,
  experience candies and fossil revival with the original shiny/alpha rolls.
- **Fishing and NPC trainers** — Poké Rod data and `/cobblemon fish` select
  real fishing spawns with lure levels; original NPC/preset parties (simple
  and weighted pools with level ranges and selectable times) are parsed and
  `/cobblemon trainer` starts an AI-controlled trainer battle with real
  Showdown rewards.
- **Generated resource pack** — `/cobblemon resourcepack` builds a ZIP from
  code-generated 16×16 PNG icons, JSON models, 1.21.4+ item model definitions
  (`assets/cobblemonpaper/items/<id>.json`) and `pack.mcmeta` for all original
  game items (TMs, berries, fossils, Poké Rods, medicines, TM recipe
  ingredients, cooking results and `medicinal_brew`/`medicinal_leek`), prints
  its SHA1 for the `resourcePack` config, and contains no Cobblemon assets.
  Paper item stacks are bound to these definitions with
  `ItemMeta.setItemModel(cobblemonpaper:<id>)` and keep a stable numeric
  `custom_model_data` value for legacy resource packs; machine block items use
  `block_<id>` definitions with vanilla block parents.
- **Storage** — MySQL 8/HikariCP persistence of party, PC, PC box
  configuration and Pokédex (`player_pokedex`, `player_data`) with
  revision-checked transactions; Testcontainers integration tests.
- **Paper plugin** — async startup of Showdown/data/MySQL, Paper scheduling of
  Showdown battles (pending choices stay open for three seconds so players can
  use the battle GUI or `/battle move`, then auto-play), session load/save on
  join/quit/shutdown, Party/PC storage GUI with 30 boxes of 30 slots, battle
  GUI, Pokédex GUI, wild spawner, world machine blocks, world NPC trainers,
  server-side riding and cooking, configured resource pack tier sending on
  join, and commands listed below.
- **Real client verification** — CI starts `scripts/paper-smoke.py` (Paper
  1.21.11 build 133 + MySQL 8.4 + the Shadow JAR) and then runs
  `scripts/client-smoke.mjs`, a real mineflayer 4.39.1 bot for Minecraft
  1.21.11 (`minecraft-protocol` 1.68.0 on Node 22). The bot joins the live
  server, is op'ed by the smoke script and exercises: `/pokemon info`, the
  Party/PC GUI (`/pokemon`, Pokédex button, shift-click party→PC, select,
  clear selection and moving the selected Pokémon back into the empty party
  slot), `/pc`, the Pokédex GUI (dex list + species detail), management
  commands, `/cobblemon cook` + `usecooked` riding boosts, `/cobblemon ride`
  + `(LAND)` marker + dismount, the placed PC / Healing Machine / Pasture /
  TM Machine / Campfire Pot blocks (including paging to Thunderbolt and
  crafting it, and cooking a potion), NPC spawn/right-click trainer battle/
  list/remove, `/pokemon battle` + battle GUI + forfeit, `/pokemon catch`
  with a Master Ball, and a wild spawner marker that starts a wild battle.

## Commands

- `/pokemon` (`/party`) — open the Party/PC storage GUI (30 PC boxes of 30
  slots, box navigation, rename/wallpaper info, selection/move/swap,
  shift-click between Party/PC, summary/heal/evolve); `/pc` opens the PC GUI.
- `/pokemon list`, `/pokemon info party|pc <slot>` — list or inspect Pokémon.
- `/pokemon heal [slot]` — heal the party (or one slot), restoring HP, PP and
  status.
- `/pokemon evolve <slot> [item]` — check and apply an evolution; time of day
  comes from the server world and an optional item is supplied as an argument.
- `/pokemon dex [dex]` — show Pokédex progress for all dexes or one dex.
- `/pokemon catch <player> <species> [level] [ball]` — admin capture using the
  engine capture calculator and ball catalog.
- `/pokemon battle <slot> <species> [level]` — start a wild Showdown battle;
  `/pokemon flee` and `/pokemon forfeit` end it.
- `/pokemon give <player> <species> [level]` — admin Pokémon creation with a
  level-appropriate moveset.
- `/pokemon reload` — reload configuration (database settings require a
  restart).
- `/battle` — open the battle GUI; `/battle move|switch|catch|forfeit|flee|status`
  choose actions (the GUI also chooses moves/switch/catch).
- `/pokedex` — open the Pokédex GUI; `/pokedex list` shows progress.
- `/cobblemon` — manage abilities, moves, held items, numeric features,
  evolutions/item use, healing, renaming, trades, battles, ball/item giving,
  PC box names (`box <box> <name>`) and wallpapers (`box <box> wallpaper
  <name>`), breeding (`breed <slotA> <slotB>`), TMs (`tm <slot> <move>`),
  game items (`usegameitem <slot> <item> [move]`), berries (`useberry <slot>
  <berry>`), fossils (`fossil` with main/off hand), fishing (`fish [lure]`
  holding a Poké Rod), NPC trainer battles (`trainer <npc>`), riding (`ride
  <slot>`, `dismount`), cooking (`cook <recipe> [seasonings]`, `usecooked
  <slot>`), world NPCs (`npc spawn <npc>`, `npc list`, `npc remove
  <trainer>`), machine block items (`giveblock <block> [count]`, `tmmachine`),
  generated resource pack (`resourcepack`) and admin item giving
  (`givegameitem <player> <item> [count]`).

## Modules

- `engine` — Pokémon model, species/form/evolution/Pokédex/spawn/tag loading,
  capture/evolution/spawn logic, Showdown protocol models and the GraalJS
  Showdown service.
- `storage-mysql` — MySQL schema migrations and MySQL/HikariCP repository.
- `plugin` — Paper plugin lifecycle, Showdown/data bootstrapping, commands,
  session saving and Shadow JAR packaging.

## Build requirements

- JDK 21
- Gradle Wrapper 8.14.3
- Node.js 22 and `npm install --prefix scripts` for the real client
  verification bot (`mineflayer` 4.39.1, `minecraft-protocol` 1.68.0)
- Docker for `storage-mysql` Testcontainers tests (`mysql:8.4`)
- The original Cobblemon data as a sibling folder:

  ```text
  workspace/
    cobblemon-main/common/src/main/resources/data/cobblemon/
      species/ dexes/ dex_entries/ spawn_pool_world/
      spawn_detail_presets/ spawning/ tms/ berries/ fossils/
      pokerods/ mechanics/ npcs/ npc_presets/ tags/
      ride_settings/ seasonings/ recipe/campfire_pot/
      showdown.zip showdown.json
    cobblemon-paper/
  ```

  Data is not committed to this repository. CI fetches it from
  `https://gitlab.com/cable-mc/cobblemon.git` at pinned commit
  `5aba9a9c58f657037e336151589ef5fed2e11421`.
- At runtime Paper downloads the GraalJS libraries declared in `plugin.yml`
  (`polyglot`, `js-language`, `truffle-runtime`, `regex`, `shadowed:icu4j`).

## Local verification

```bash
cd cobblemon-paper
./gradlew clean build
bash scripts/verify-jar.sh
python3 scripts/verify-test-results.py
```

Without Docker only part of the checks are possible:

```bash
./gradlew :engine:test
./gradlew :plugin:compileKotlin
```

The real client verification bot needs Node.js 22 and the Paper smoke server:

```bash
npm install --prefix scripts
python3 scripts/paper-smoke.py   # starts MySQL 8.4 + Paper 1.21.11 + the bot
```

The expected Shadow JAR path is
`plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar`.

## CI

`.github/workflows/ci.yml` runs on Ubuntu with JDK 21 and Node.js 22, fetches
the pinned Cobblemon data (including `ride_settings`, `seasonings` and
`recipe/campfire_pot`), installs the real client bot (`npm install --prefix
scripts`), builds all modules with the Gradle Wrapper, runs engine tests
(including real Showdown battles in GraalJS), MySQL Testcontainers tests and
plugin tests, verifies that the mandatory suites actually executed, and
verifies the resulting Shadow JAR (relocations, original data resources and
indexes, Showdown archive, no Fabric/Forge/NeoForge classes, no
server-provided Paper/SLF4J classes). The Paper smoke step then boots Paper
1.21.11 build 133 with MySQL 8.4, runs `/pokemon reload`, starts the
mineflayer client bot against the live server and checks that the bot reports
`CLIENT_SMOKE_RESULT PASSED` (GUIs, blocks, NPCs, riding, cooking, capture
and wild spawns). CI does not upload artifacts or create releases.

Latest green run (105 tests, Shadow JAR, Paper 1.21.11 runtime smoke test
and the real client bot): https://github.com/artem205455/Cobblemon-Paper-Port/actions/runs/50111679475
(commit `6b1d594b7a11bf93ab88a913ae8af7ce1023767d`).

## Known remaining work

- The generated resource pack is produced by `/cobblemon resourcepack` and
  must be hosted by the server owner; there is no built-in HTTP host. Paper
  items are bound to generated item model definitions, but the pack only
  contains code-generated icons (no Cobblemon models, textures or sounds).
- Machine blocks and world NPCs are represented by TileState blocks and
  invisible ArmorStand markers; there are no custom block models in the world,
  rendered riding mounts or NPC skins/dialogue UI. Riding uses server-side
  player movement (speed/fly speed) with a following marker rather than a real
  mounted entity.
- PC GUI search/drag-and-drop and a detailed Pokémon summary screen; box
  wallpapers are stored by name without a visual renderer.
- Showdown doubles GUI coverage; some gimmicks/statuses outside Showdown and
  some third-party/moded evolution contexts are not modelled.
- The legacy importer converts old NBT/SNBT, JSON and MongoDB payloads, but
  there is no automatic migration job that walks an existing Cobblemon world
  or database; callers pass old payloads to `LegacyPokemonImporter`.
- The resource pack is not pushed to clients automatically unless its URL is
  configured; there is no pack CDN in the plugin.
- Legal notices record Cobblemon (MPL-2.0), Showdown (MIT) and GraalJS
  (UPL-1.0); a final legal review before redistribution outside CI is still
  recommended, and the repository remains public until the owner confirms
  making it private.

## Licensing

See `LICENSE`, `LICENSE-MPL-2.0.txt` and `THIRD_PARTY_NOTICES.md`. Ported files
carrying the MPL header remain MPL-2.0; original project components are
proprietary All Rights Reserved. Cobblemon assets are not included. The
Showdown bundle and GraalJS runtime are not committed to this repository.
