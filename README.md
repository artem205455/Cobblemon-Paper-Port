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
  LIQUID or AIR from the player's environment, apply `speedExpr` and
  `jumpExpr` to the mount's `MOVEMENT_SPEED`/`FLYING_SPEED`/`JUMP_STRENGTH`
  attributes, drain and regenerate stamina (`staminaExpr`,
  `infiniteStamina`), and mount the player on a real controlled game entity:
  a saddled, owned, invisible `Horse` for LAND, an invisible `OakBoat` for
  LIQUID and an invisible harnessed `HappyGhast` for AIR (the entity carries
  `<Pokémon> (<STYLE>)` and a `ride_mount` PDC key). The style is re-selected
  from the environment and the entity is swapped when it changes; sneak,
  `/cobblemon dismount`, quit or join dismounts and removes the mount.
  `move_vehicle` is accepted by Paper within its per-tick movement limits;
  the client bot sends real `vehicle_move` packets and verifies the horse
  entity moved server-side.
- **Cooking** — original seasonings (84 files + the 70 berries sideloaded as
  seasonings), shape/shapeless campfire pot recipes (116) and
  `aprijuices.json` (`statPointFlavourThresholds`,
  `cookingQualityPointThresholds`, apricorn stat effects). Recipe processors
  (`ingredient`, `food`, `flavour`, `mob_effects`, `food_colour`,
  `spawn_bait`, `ride_boosts`) build cooked results with flavours, food,
  effects, quality and riding boosts; `/cobblemon cook` and
  `/cobblemon usecooked` use them, and the Campfire Pot world block stores
  accepted ingredients/seasonings together in its TileState (rejecting items
  that match no recipe or seasoning), matches recipes by partitioning the
  stored items into recipe ingredients and leftover seasonings, drops the
  cooked item with quality/flavour/effect lore and Paper `FOOD`/`CONSUMABLE`
  components so it can be eaten (applying its `mobEffects`), and applies its
  ride boosts to a party Pokémon.
- **World blocks** — PC, Healing Machine, Pasture, TM Machine and Campfire Pot
  block items with generated `block_<id>` item models and numeric
  custom_model_data. Placed blocks keep their `world_block` PDC: the PC opens
  the Party/PC GUI, the Healing Machine restores the whole party, the Pasture
  opens a 16-slot pasture GUI (deposit/withdraw with persistent `Pasture:`
  marker ArmorStands and visible Pokémon `ItemDisplay` models), the TM Machine
  opens a paged GUI over all 334 TMs and crafts
  with `blank_tm` plus the original recipe ingredients (`electric_gem` x9 +
  `magnet` for Thunderbolt), and the Campfire Pot runs the cooking recipes.
  Each placed block also shows its original Cobblemon block model through an
  `ItemDisplay`; breaking a machine block returns its item with the stored
  data.
- **World NPC trainers** — `/cobblemon npc spawn <npc>`, `npc list` and
  `npc remove <trainer>` persist placements in
  `plugins/Cobblemon/world_npcs.json`, spawn visible persistent ArmorStands
  named `<name> (Trainer)` with the trainer id in PDC, respawn them when their
  chunk loads, protect them from damage and start the original NPC trainer
  battle (built from the NPC JSON party) on right-click.
- **Legacy data import and migration** — `LegacyPokemonImporter` accepts old
  JSON, NBT/SNBT (compounds, lists, typed arrays, numeric suffixes) and
  MongoDB Extended JSON (`$numberInt`, `$numberLong`, `$numberDouble`,
  `$binary`, `$uuid`, UUID int arrays and nested `pokemon` payloads) and
  converts legacy stats, moves, features, counters, nickname, ability,
  gender, nature, held item and caught ball into the canonical Pokémon
  payload. `LegacyStoreImporter` reads old `playerpartystore`/`pcstore`
  files (`SlotCount`/`SlotN`, `BoxCount`/`BoxN`/`SlotN`, `Boxes`) plus Mongo
  extended JSON/NDJSON documents (single, array, wrapper, party/PC arrays);
  `LegacyMigrationService` applies them through the online session or the
  MySQL repository, skips Pokémon whose UUID is already stored, marks them
  caught and records the source path order. Commands: `/cobblemon migrate
  world <dir>`, `migrate db <player> <path>` and `migrate file <player>
  <path>`; binary `.dat`/`.nbt` files are reported as `binary NBT is not
  supported, export the store as JSON/SNBT` and skipped. Optional
  `migration.autoWorldDirectory`, `migration.autoDatabaseDirectory` and
  `migration.autoDatabasePlayer` run the same import on startup.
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
- **Original assets, sounds and visible Pokémon models** — Gradle copies the
  original Cobblemon `models/item`, `models/block`, `textures/item`,
  `textures/block`, `textures/pokemon`, `sounds` and `sounds.json` from the
  pinned sibling data into the engine JAR under
  `data/cobblemon/port-assets/assets/cobblemon/...` and lists them in
  `META-INF/cobblemon/paper/original-asset-files.txt`; the original
  `bedrock/pokemon/models` geometry is copied for conversion into the JAR
  under the same root and indexed in
  `META-INF/cobblemon/paper/pokemon-model-files.txt` (not shipped in the
  pack). The original assets are never committed to this repository.
  `GeneratedResourcePack` embeds the pack assets verbatim and binds item
  models to the original models (`cobblemon:item/...`, TMs to
  `cobblemon:item/tm/<type>_tm` with the `cobblemon:item/tm/tm` fallback,
  block items to `cobblemon:block/...`). `PokemonModels` converts the
  standard male/female/neutral original species geometry (box UVs and
  per-face UVs) into vanilla Java item models using the original Pokémon
  texture and a shiny texture variant
  (`assets/cobblemonpaper/models/poke/<species>_<variant>.json`,
  `...+_shiny.json` and matching `items/poke_<...>.json` definitions).
  `PokemonDisplay` renders wild and pasture Pokémon with `ItemDisplay`
  entities using those models, scaled to the species/form height, while the
  marker ArmorStand stays the invisible hitbox/payload holder;
  `WorldBlockService` shows the original `cobblemon:block/<id>` model over
  each placed machine block. `CobblemonSounds` plays the original
  `sounds.json` events (`pc.on/off/grab/drop/release/click`,
  `block.tm_machine.open/craft`, `item.tm.use`, `block.campfire_pot.*`,
  `block.healing_machine.active`, `poke_ball.throw/capture_succeeded/shake`,
  `gui.click`, `ride.loop.*`) as `cobblemon:<event>` sound events.
- **Generated resource pack and built-in host** — `/cobblemon resourcepack`
  builds `cobblemon-paper-generated.zip` from the original assets, converted
  original Pokémon models and textures, item model definitions
  (`assets/cobblemonpaper/items/<id>.json`), generated 16×16 PNG fallback
  icons, JSON models and `pack.mcmeta` for every original game item (TMs,
  berries, fossils, Poké Rods, medicines, TM recipe ingredients, cooking
  results and `medicinal_brew`/`medicinal_leek`), machine block items and
  every original species' standard Pokémon models; raw bedrock geometry is
  converted into Java models instead of being copied into the pack. Paper
  item stacks are bound with `ItemMeta.setItemModel(...)` and keep a stable
  numeric `custom_model_data` value. Assets are streamed straight from the JAR
  into the ZIP (with deterministic entry timestamps and fastest deflate) so
  the large pack is not held in memory twice. A fingerprint of the original
  commit, game items and block definitions lets the built-in
  `ResourcePackHost` (JDK `HttpServer`, disabled by default) reuse the ZIP
  across `/pokemon reload` and server restarts; it serves
  `/cobblemon-paper-generated.zip` at `resourcePack.host.bind:port` (default
  `127.0.0.1:8123`) or `resourcePack.host.publicUrl` with
  `Content-Type: application/zip`, `X-Pack-SHA1` and `Cache-Control`; joining
  players receive the host URL/SHA1 when no URL is configured.
- **Storage** — MySQL 8/HikariCP persistence of party, PC, PC box
  configuration and Pokédex (`player_pokedex`, `player_data`) with
  revision-checked transactions; Testcontainers integration tests.
- **Paper plugin** — async startup of Showdown/data/MySQL, Paper scheduling of
  Showdown battles (pending choices stay open for three seconds so players can
  use the battle GUI or `/battle move`, then auto-play), session load/save on
  join/quit/shutdown, Pokédex GUI, wild spawner, world machine blocks, world
  NPC trainers, cooking and commands listed below.
- **Party/PC GUI, search and detailed screen** — 30 PC boxes of 30 slots with
  box navigation, selection/move/swap (including across Party and PC),
  shift-click transfers, vanilla container drag and QUICK_CRAFT handling,
  chat search over the Party and all PC boxes by species, nickname, form,
  type, ability, held item, Tera type, caught ball, gender, nature, OT, moves
  and labels (45 results per page with paging), and a 54-slot detailed
  Pokémon screen (stats with IV/EV/base values, moves with PP/type/power,
  ability, nature/gender/friendship, held item/Tera, caught ball/level/XP,
  HP/status/species, types/OT, nickname/shiny/alpha, benched moves) with Back
  and Close. `pc.on/off/click/grab/drop/release` sounds play on the actions.
- **Doubles trainer battles** — `/cobblemon trainer <npc> [doubles]` and the
  battle GUI support `GEN_9_DOUBLES`: two active move rows (slots 0–3 and
  9–12), active info icons 8/17, six party slots 18–23, target buttons 27–30
  using Showdown target locators (`+1` Foe 1, `+2` Foe 2, `-1` Ally a, `-2`
  Ally b), per-active choices (with a prompt for active 2), and a 60-tick
  auto-choice fallback; active Pokémon are seated from the request's side
  data so the GUI is complete even when Showdown sends the first request
  before the switch lines.
- **Real client verification** — CI starts `scripts/paper-smoke.py` (Paper
  1.21.11 build 133 + MySQL 8.4 + the Shadow JAR) and then runs
  `scripts/client-smoke.mjs`, a real mineflayer 4.39.1 bot for Minecraft
  1.21.11 (`minecraft-protocol` 1.68.0 on Node 22). The bot joins the live
  server, is op'ed by the smoke script and verifies in order:
  1. the built-in pack host offers the pack at
     `http://127.0.0.1:8123/cobblemon-paper-generated.zip`, the bot accepts
     it and downloads a >50 MB ZIP containing the original models, textures,
     sounds, converted Pokémon models (`poke/pikachu_male.json`, shiny
     variant, `poke_pikachu_male.json` definition) and generated item model
     definitions, and checks that raw bedrock geometry is not shipped;
  2. `/pokemon info`, Pokédex GUI (list, detail click, `gui.click` sound),
     `/cobblemon ability/move/item/feature/rename/box`, cooking
     (`red_aprijuice`) + `usecooked` with the campfire pot take-item sound;
  3. `/pokemon give garchomp 50` + `/cobblemon ride 2` → real horse mount
     (`Horse Garchomp Lv.50 (LAND)`), 24 `vehicle_move` packets moving the
     horse 3 blocks server-side, `/cobblemon dismount`, then Garchomp
     shift-clicked to PC slot 1;
  4. the Party/PC GUI: selection, swap, drag (QUICK_CRAFT), shift-click,
     search (`pikachu`), detailed screen (HP, ability, Back) and the
     `pc.on/grab/drop/off` sounds;
  5. placed PC / Healing Machine / Pasture / TM Machine / Campfire Pot
     blocks with their sounds, deposit/withdraw, paging to Thunderbolt and
     crafting/teaching it, and cooking a potion; the Pasture marker and wild
     markers must have visible Pokémon `ItemDisplay` models;
  6. NPC spawn/right-click trainer battle/list/remove, `/pokemon battle` +
     `/battle catch master_ball`, `/pokemon catch`, a wild spawner marker
     battle, and capturing a wild marker by throwing a Master Ball;
  7. `/cobblemon migrate world` (old party/PC JSON + binary `legacy.dat`
     skipped), second run (duplicate skipped), `migrate db` Mongo export,
     placement in party slots 5–6 and PC slot 2;
  8. the doubles trainer battle GUI: `(Doubles)` title, both active rows and
     info icons, party row, target button `+2` re-rendering the move names,
     choosing a move for each active, `Choose a move for active Pokémon 2.`,
     Showdown accepting both choices and resolving the turn, then forfeit;
  9. **restart persistence**: the smoke script stops Paper, starts it again
     on the same world and MySQL database, checks that the pack host reused
     the fingerprinted ZIP, and a second mineflayer bot verifies the restored
     party (`Party (6/6)`, Pikachu Lv.10), PC slot 2 (Squirtle Lv.9),
     nickname `Sparky`, Pokédex progress, `/pokemon heal` and absence of
     saved-data load errors.

## Commands

- `/pokemon` (`/party`) — open the Party/PC storage GUI (30 PC boxes of 30
  slots, box navigation, rename/wallpaper info, selection/move/swap,
  vanilla container drag, shift-click between Party/PC, chat search,
  detailed Pokémon screen, summary/heal/evolve); `/pc` opens the PC GUI.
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
- `/battle` — open the battle GUI; `/battle move <slot> [target]`, `switch`,
  `catch [ball]`, `forfeit`, `flee`, `status` choose actions (targets are
  Showdown locators: `+1`/`+2` foes, `-1`/`-2` allies; the GUI also chooses
  moves/switch/catch and targets).
- `/pokedex` — open the Pokédex GUI; `/pokedex list` shows progress.
- `/cobblemon` — manage abilities, moves, held items, numeric features,
  evolutions/item use, healing, renaming, trades, battles, ball/item giving,
  PC box names (`box <box> <name>`) and wallpapers (`box <box> wallpaper
  <name>`), breeding (`breed <slotA> <slotB>`), TMs (`tm <slot> <move>`),
  game items (`usegameitem <slot> <item> [move]`), berries (`useberry <slot>
  <berry>`), fossils (`fossil` with main/off hand), fishing (`fish [lure]`
  holding a Poké Rod), NPC trainer battles (`trainer <npc>` or `trainer <npc>
  doubles`), riding (`ride <slot>`, `dismount`), cooking (`cook <recipe>
  [seasonings]`, `usecooked <slot>`), world NPCs (`npc spawn <npc>`, `npc
  list`, `npc remove <trainer>`), machine block items (`giveblock <block>
  [count]`, `tmmachine`), generated resource pack (`resourcepack`), legacy
  migration (`migrate world <dir>`, `migrate db <player> <path>`, `migrate
  file <player> <path>`) and admin item giving (`givegameitem <player>
  <item> [count]`).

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
    cobblemon-main/common/src/main/resources/
      data/cobblemon/
        species/ dexes/ dex_entries/ spawn_pool_world/
        spawn_detail_presets/ spawning/ tms/ berries/ fossils/
        pokerods/ mechanics/ npcs/ npc_presets/ tags/
        ride_settings/ seasonings/ recipe/campfire_pot/
        showdown.zip showdown.json
      assets/cobblemon/
        models/item/ models/block/ textures/item/ textures/block/
        sounds/ sounds.json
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
`recipe/campfire_pot`, `textures/pokemon` and `bedrock/pokemon/models`),
installs the real client bot (`npm install --prefix scripts`), builds all
modules with the Gradle Wrapper, runs engine tests (including real Showdown
battles in GraalJS), MySQL Testcontainers tests and plugin tests, verifies
that the mandatory suites actually executed, and verifies the resulting
Shadow JAR (relocations, original data resources and indexes, converted
Pokémon geometry index, Showdown archive, no Fabric/Forge/NeoForge classes,
no server-provided Paper/SLF4J classes). The Paper smoke step then boots
Paper 1.21.11 build 133 with MySQL 8.4, runs `/pokemon reload`, enables the
built-in resource pack host (`resourcePack.host.enabled: true`, bind
`127.0.0.1`, port `8123`), starts the mineflayer client bot against the
live server and checks `CLIENT_SMOKE_RESULT PASSED` (pack download with
original assets and converted Pokémon models, visible Pokémon/block
displays, GUIs, PC search/drag/detail, doubles battle GUI, blocks, NPCs,
real entity riding, cooking, capture, wild spawns, world and MongoDB
migration), then restarts Paper on the same world/MySQL and checks
`RESTART_SMOKE_RESULT PASSED` (reused pack fingerprint, restored party,
PC, nickname, Pokédex progress, healing and no load errors). CI does not
upload artifacts or create releases.

Latest green run (112 tests, Shadow JAR, Paper 1.21.11 runtime smoke test,
real client bot and restart persistence):
https://github.com/artem205455/Cobblemon-Paper-Port/actions/runs/50247366267
(job `154974230567`, commit `c5613ddbd057369dbe4439cfe328f481a5551cf5`,
4m 19s).

## Known remaining work

- Original Cobblemon item/block models, textures, sounds, Pokémon geometry
  and `sounds.json` are copied or converted from the pinned data at build
  time and packaged in the generated resource pack. Wild/pasture Pokémon and
  placed machine blocks now render with vanilla `ItemDisplay` entities using
  those models/textures (the client bot verifies the ZIP entries and that
  the display entities exist), but the models are static bind poses: there
  are no animation files, form variants beyond the standard
  male/female/neutral models fall back to the standard model, ignored
  bedrock mirror flags can flip small details, and box wallpapers are stored
  by name without a visual renderer. Final visual positioning/scale still
  needs a check in a graphical Minecraft client.
- Riding mounts are real controlled entities (`Horse`, `OakBoat`,
  `HappyGhast`) but are invisible; world NPC trainers are visible ArmorStands
  with a name and right-click battle but have no NPC skins, dialogue or
  training UI, and there is no rendered mount model.
- PC GUI interactions, search and the detailed screen are server-side
  inventories verified through mineflayer's protocol client, not a graphical
  Minecraft client; the same applies to sounds (verified as sound packets,
  not heard) and to the exact screen-space rendering of the converted
  Pokémon/block models.
- Some gimmicks/statuses outside Showdown and some third-party/moded
  evolution contexts are not modelled. Legacy migration reads old
  JSON/SNBT/MongoDB exports, skips binary NBT (`.dat`/`.nbt`) with a clear
  diagnostic, and auto-migrates on startup only when the `migration.*`
  paths are configured.
- The built-in resource pack host uses `com.sun.net.httpserver.HttpServer`
  with no CDN or HTTPS termination; for remote players `publicUrl` or a
  reachable bind must be configured, and the host is disabled by default.
- Legal notices record Cobblemon (MPL-2.0), Showdown (MIT) and GraalJS
  (UPL-1.0); a final legal review before redistribution outside CI is still
  recommended, and the repository remains public until the owner confirms
  making it private.

## Licensing

See `LICENSE`, `LICENSE-MPL-2.0.txt` and `THIRD_PARTY_NOTICES.md`. Ported files
carrying the MPL header remain MPL-2.0; original project components are
proprietary All Rights Reserved. Cobblemon assets are not committed to this
repository (CI copies the pinned assets into the JAR and generated pack at
build time). The Showdown bundle and GraalJS runtime are not committed to
this repository.
