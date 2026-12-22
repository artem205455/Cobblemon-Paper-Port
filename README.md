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
  `<Pokémon> (<STYLE>)` and a `ride_mount` PDC key). Each mount has a visible
  Pokémon `ItemDisplay` model (`PokemonDisplay.spawnVisual/syncVisual/
  removeById`) following its position and rotation. The style is re-selected
  from the environment and the entity is swapped when it changes; sneak,
  `/cobblemon dismount`, quit or join dismounts and removes the mount and
  its visual model.
  `move_vehicle` is accepted by Paper within its per-tick movement limits;
  the client bot sends real `vehicle_move` packets and verifies the horse
  entity moved server-side.
- **Caught Pokémon followers** — the original species/form `behaviour.moving`
  data (`walkSpeed`, `swimSpeed`, `flySpeedHorizontal`, `canWalk`,
  `avoidsLand`, `avoidsWater`, `canSwimInWater`, `canWalkOnWater`,
  `canSwimInLava`, `canWalkOnLava`, `canBreatheUnderwater`, `canFly`, etc.)
  is parsed with the original defaults and speed formula
  (`0.7 * 0.4 * mediumSpeed * 2.5 * sqrt(effectiveScale)`). `/pokemon send
  <slot>` (alias `/pokemon follow <slot>`, `/cobblemon send <slot>`) sends a
  non-fainted party Pokémon out of its Poké Ball at a safe spot in front of
  the owner, with the original send-out particles/sound and its original rig;
  `/pokemon recall` (also `/cobblemon recall`) returns it to the ball and
  removes its carrier and displays. The follower is a server-side follower,
  not an ItemDisplay-driven entity: one invisible persistent marker ArmorStand
  is the carrier/hitbox, while the rig's ItemDisplays only render it. An
  engine A* controller (`FollowerController`/`FollowerPathfinder`) follows the
  original `pokemon_follows_owner` behaviour: starts beyond 5 blocks, stops
  within 3, avoids walls/hazards, steps/jumps one-block ledges, takes bounded
  drops, walks/runs at species speed, swims or floats in water/lava when the
  species can, flies/hovers for flying species, faces its movement direction,
  and only teleports near the owner beyond 32 blocks (or after a long stuck
  period). A released follower is persisted on its carrier's PDC, restored
  when the chunk loads/server restarts, relocated on owner world changes,
  paused during battles/riding, and recalled automatically if its Pokémon is
  fainted or leaves the party; state is removed on recall/shutdown.
- **Wild Pokémon behaviour** — the original species/form
  `behaviour.combat`, `behaviour.herd` and `behaviour.resting` blocks and the
  species `ai` task list are parsed with the original defaults (`willFlee`
  true, `willDefendSelf` false, `fightsMelee` true, tolerated herd leaders,
  Alpha +9001 leadership priority, resting time/light/block/biome/fluid/sky
  conditions, `drowsyChance`/`rouseChance`). `WildBehaviourService` and the
  engine `WildController` run wild marker Pokémon server-side: autonomous
  land wandering, hover wandering with the original `hover_wander_*` heights,
  water/land/flying medium selection, obstacle/step/drop pathfinding, species
  movement speeds, movement-direction yaw, walk/run/swim/fly/hover/sleep/attack
  rig poses, looking at nearby players (and Nosepass `point_to_spawn`), night
  resting with resting-place search and normal/comatose sleep depth, tolerated
  herd-leader following, and the original passive/neutral/aggressive split.
  Passive species (`willFlee=true`, `willDefendSelf=false`) flee for the
  original 600-tick avoid duration; aggressive species (`willDefendSelf=true`
  or Alpha) retaliate and melee with the original 20-tick cooldown and
  health/damage curves; neutral species ignore attacks. Species-specific
  `ai` rules drive Zangoose/Seviper mutual hate and Pidgeotto targeting
  airborne Magikarp (with the original 0.05 predation chance default when no
  chance is set). A wild marker is paused while its Showdown battle is active
  and returns to normal behaviour afterwards; hitting an aggressive wild
  Pokémon with a usable party starts its Showdown battle (respecting existing
  battles, spectator mode and peaceful difficulty), while non-aggressive
  species only start battles on interaction as before. Wild state is restored
  when chunks/entities reload, is removed with capture/defeat, and far-away
  wild Pokémon skip AI work until a player is within 48 blocks. The original
  species `features` lists are parsed and flag species features (`sheared`,
  `has_nectar`) are persisted as `flags` in the canonical Pokémon payload;
  their enabled aspects feed movement expressions, rig queries and follower
  speed variables. Right-clicking a shearable wild Pokémon with shears uses
  the original `sheared` flag, shear sound, 2–4 wool drops and `color`
  feature; eating grass clears `sheared` so wool regrows. Grazing species
  (`pokemon_eats_grass`) eat valid grass at their feet or below after the
  original 40-tick timer, destroying the block or replacing it with dirt,
  with the 400-tick cooldown and `eat` animation. Foxes (`pokemon_fox`) scan
  for mature sweet berry bushes/cave vines every 40 ticks, move to them,
  wait 40 ticks, harvest the original 1–4 berry roll (one fewer when stored
  in an empty held-item slot; glow berries replace the bush branch), put
  sweet berries in an empty held-item slot and restore bush age 1, with the
  original 100-tick stop/300-tick disable memory. Bees (`pokemon_bee`) scan
  flowers/hives/saccharine leaves at their original intervals, change into
  `POLLINATION`, path to flowers/hives/leaves, play the original pollination
  and hive drip sounds, complete 600–625-tick flower pollination (>400 valid
  ticks grants `has_nectar`), place honey in hive/leaves (hives track
  timed occupants and increment honey level; saccharine leaves advance
  age 0→1→2 after 300–400 ticks with >250 valid), respect night/rain,
  hive cooldown/blacklist/open sides and the original speeds. Alpha wild
  Pokémon run the 20-tick, 32-block level-matching sensor: a new nearby
  player triggers the species cry and `statup_actor` particle, then the
  strongest party level maps through the original brackets (or the
  pre-evolution's minimum level requirement, capped at 100), preserving the
  health ratio. Thrown Poké Ball hits set the original 600-tick thrower
  anger memory. The saccharine leaves block item uses its original model and
  persists age in TileState PDC, with glass-bottle honey collection,
  honey-bottle application and bone-meal growth.
- **Stage 5 owned/pasture/follower AI and environment** — the original
  `behaviours/**` and `molang/**` data are copied into the JAR and indexed.
  `BehaviourData`/`BehaviourRegistry` parse every original behavior JSON
  (`apply_behaviours`, `add_tasks_to_activity`, `add_memories_and_sensors`,
  scripts, variables and inline conditional tasks) and resolve the
  auto/owned task graph with Molang conditions; `MolangScripts` loads the
  original MoLang scripts. Pastured Pokémon run the original owned/pasture AI
  on their marker entities with the shared pathfinder: the original 32-block
  tether box, rescue behind the pasture block when outside it, conflict
  targeting and melee attacks on hostile mobs (excluding creepers, slimes and
  piglins), item pickup/eating (including foxes' original fox-food,
  regular-food and generic-item list), `mobGriefing`, eat cooldowns,
  pose/animation updates and persistence through block/marker payloads.
  Party followers defend their owner from the mob that hurt them (original
  nearest-visible-attacker filter and melee cooldown), walk to the owner's
  bed and sleep when the owner sleeps within 12 blocks and the species has
  `willSleepOnBed`. Slathered saccharine logs (`saccharine_log` and
  `saccharine_log_slathered` block items with original models, axis, facing
  and honey type) apply the original 32-block detector: `honey_drenched`
  aspect, 5% hidden-ability roll, 1-in-4000 shiny and 1-in-100 alpha rolls,
  safe-move teleport with original block/honey particles and player burp
  sound, and restore a normal log with the same axis; water or lava touching
  the facing side reverts it. Saccharine leaves simulate the original
  random-tick honey movement down to lower leaf blocks, waterlogging that
  resets honey with destroy particles, and age-dependent ambient
  `DRIPPING_HONEY` particles. Mareep/Wooloo/Dubwool rigs hide and restore the
  original wool bones while `sheared`, Wooloo/Dubwool play `eat`, and
  Dubwool `sleep`/`faint` fall back to the original named clips.
- **Final stage — full MoLang, generic behaviour brain and Pokémon lifecycle**
  — the Kotlin MoLang engine now implements values (`MoNumber`, `MoString`,
  `MoNull`, `MoArray`, `MoObject`), objects with methods and zero-argument
  property getters, `q`/`query`, `c`/`context`, `v`/`variable` and `t`/`temp`
  scopes, strings/escapes/comments, full operator precedence, ternary
  expressions and blocks, member/index assignments and compound assignments,
  `loop`, `for_each`, `return`, `break`/`continue`, dotted method calls,
  standard math/string/array/variable functions, `run_script`, `run_molang`,
  dates, sounds, pickup-item creation and execution limits while keeping the
  legacy flat-map API. `BehaviourData` resolves original conditions with the
  full MoLang scope, tracks `executeEarly` scripts and resolves original
  script identifiers by namespace/file name as well as inline script entries.
  `BehaviourBrain` executes the original `apply_species_properties`,
  `apply_fox_properties`, `apply_bee_properties`, `onAdd`, `onRemove`/`undo`
  and task scripts, keeps expiring memories with the original query
  functions (`has_memory_value`, `lacks_memory_value`, `set_uuid_memory`,
  `erase_memory`, `get_position_memory`, `get_wander_control_memory`,
  `is_doing_activity`), resolves activities by core/current priority and
  dispatches built-in `activity_change`, `run_script`/`script` and
  `memory_aspect` tasks plus host task handlers. `PokemonBehaviourQuery`
  builds the real `q.entity` config/behaviour/movement/resting/combat/herd/
  blockInteract/world/biome/owner query object and converts script-created
  `config.pickup_items` back into engine items. Pasture, wild and released
  party follower services create and tick these brains, re-apply on state
  changes, persist aspect changes and clean up on removal. Pokémon now has
  the original persisted `currentFullness`, `metabolismCycle`,
  `interactionCooldowns`, `canDropHeldItem`/`swapHeldItem`, `faintedTimer`/
  `healTimer`, `feedPokemon`/`loseFullness`/`isFull`, grass-knot
  `getMaxFullness`, metabolism rate, passive heal/fainted awakening,
  `didSleep` half-health/half-PP recovery and `heal`/`canBeHealed`; party
  second ticks run from `PlayerSessionService.tickSecond` every second outside
  battle, sleeping at dawn heals the party, and Pasture eating now checks
  fullness, feeds the Pokémon and uses `swapHeldItem`/`canDropHeldItem`.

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
  battle (built from the NPC JSON party) on right-click. Each stand shows a
  converted original NPC model (`trainer`/`sacchi`/`steve`/`alex`) through a
  visible `ItemDisplay`.
- **Legacy data import and migration** — `LegacyPokemonImporter` accepts old
  JSON, NBT/SNBT (compounds, lists, typed arrays, numeric suffixes) and
  MongoDB Extended JSON (`$numberInt`, `$numberLong`, `$numberDouble`,
  `$binary`, `$uuid`, UUID int arrays and nested `pokemon` payloads) and
  converts legacy stats, moves, features, counters, nickname, ability,
  gender, nature, held item and caught ball into the canonical Pokémon
  payload. `LegacyStoreImporter` reads old `playerpartystore`/`pcstore`
  files (`SlotCount`/`SlotN`, `BoxCount`/`BoxN`/`SlotN`, `Boxes`) plus Mongo
  extended JSON/NDJSON documents (single, array, wrapper, party/PC arrays);
  binary `.dat`/`.nbt` files (gzip or raw NBT) are read by
  `LegacyBinaryNbt` and imported as PartyStore/PCStore or single Pokémon
  files. `LegacyMigrationService` applies them through the online session or
  the MySQL repository, skips Pokémon whose UUID is already stored, marks
  them caught and records the source path order. Commands: `/cobblemon
  migrate world <dir>`, `migrate db <player> <path>` and `migrate file
  <player> <path>`. Optional `migration.autoWorldDirectory`,
  `migration.autoDatabaseDirectory` and `migration.autoDatabasePlayer` run
  the same import on startup.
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
  `textures/block`, `textures/pokemon`, `textures/npcs`,
  `textures/gui/pc/wallpaper`, `sounds` and `sounds.json` from the pinned
  sibling data into the engine JAR under
  `data/cobblemon/port-assets/assets/cobblemon/...` and lists them in
  `META-INF/cobblemon/paper/original-asset-files.txt`; the original
  `bedrock/pokemon/models` and `bedrock/npcs/models` geometry is copied for
  conversion into the JAR under the same root and indexed in
  `META-INF/cobblemon/paper/pokemon-model-files.txt` (not shipped in the
  pack). The original assets are never committed to this repository.
  `GeneratedResourcePack` embeds the pack assets verbatim and binds item
  models to the original models (`cobblemon:item/...`, TMs to
  `cobblemon:item/tm/<type>_tm` with the `cobblemon:item/tm/tm` fallback,
  block items to `cobblemon:block/...`). `PokemonModels` converts the
  original species geometry (box UVs and per-face UVs, male/female/neutral,
  form and Gigantamax geometry) into vanilla Java item models: it selects
  geometry and textures with a gender/form token score (`alolan`→`alola`,
  `galarian`→`galar`, `hisuian`→`hisui`, `paldean`→`paldea`,
  `gigantamax`→`gmax`), emits
  `assets/cobblemonpaper/models/poke/<model>.json` models and matching
  `items/poke_<model>.json` definitions, uses an `__shiny` suffix for shiny
  textures (`poke/pikachu_male__shiny`), prunes geometry/texture pairs that
  the resolver cannot select, and converts the original NPC models
  (`trainer`, `alex`, `steve`, `sacchi`) into `models/npc/<name>.json` and
  `items/npc_<name>.json`. `PokemonModels` also parses the original bone
  hierarchy (pivots, bind rotations, cube rotations and parents) and emits
  per-bone models/definitions
  (`models/poke/<model>__bone_<bone>.json`,
  `items/poke_<model>__bone_<bone>.json`) for every cube-bearing bone,
  including form and shiny variants. Cubes whose rotation cannot be expressed
  by one Java model element (multiple axes or beyond ±45°) are emitted as
  separate per-cube models (`__cube_<bone>_<index>`) and rendered by extra
  server-composed `ItemDisplay` transforms; Bedrock `mirror` flags are baked
  into mirrored geometry/UVs, and representable cube rotations use Java element
  rotations. The original
  `bedrock/pokemon/animations` and `bedrock/pokemon/posers` JSON trees are
  copied into the JAR under `data/cobblemon/animation-assets/...` and indexed
  in `META-INF/cobblemon/paper/pokemon-animation-files.txt`.
  `GeneratedResourcePack` also generates original
  wallpaper preview models (`models/item/wallpaper_<path>.json` and
  `items/wallpaper_<path>.json`) used by the box-info slot of the PC GUI.
  `PokemonDisplay` and `PokemonRigRuntime` render wild, pasture, riding mount
  and NPC models with vanilla `ItemDisplay` entities. For every Pokémon with
  original poser/animation data one `ItemDisplay` is created per cube-bearing
  bone plus extra displays for non-representable cube rotations; every server
  tick the original poser selects pose clips and
  `q.look` bones, the original Bedrock animation clips are sampled with
  Molang (keyframes, `pre`/`post`, `lerp_mode`, `q.anim_time`), bind and
  animated rotations/positions/scales are composed through the original bone
  hierarchy, and each display receives the resulting transformation matrix.
  Idle, walk, run (walk fallback), sleep, attack and faint states, look-at,
  send-out/cry and form/shiny scaling work this way without procedural
  bobbing; action effect animation names (`ember`, `physical`, `special`, …)
  are resolved to the first matching original clip (`PosableState.addFirstAnimation`
  order), falling back to the attack pose. Species without an original rig
  fall back to the converted static model (representable cube rotations and
  mirror flags are baked; hierarchical bind pose is applied by the rig);
  their static fallback `ItemDisplay` is synchronized to the moving wild,
  pasture or follower marker ArmorStand every server tick (position and
  rotation, with removal when the stand disappears), so the model follows
  the marker instead of staying at the spawn point. Marker ArmorStands stay
  the invisible hitboxes/payload holders.
  `WorldBlockService` shows the original
  `cobblemon:block/<id>` model over each placed machine block.
  `CobblemonSounds` plays the original `sounds.json` events
  (`pc.on/off/grab/drop/release/click`, `block.tm_machine.open/craft`,
  `item.tm.use`, `block.campfire_pot.*`, `block.healing_machine.active`,
  `poke_ball.throw/hit/open/shut/shake/capture_succeeded/break/send_out/recall`,
  species `pokemon.<species>.cry`/`ambient`, move `move.<id>.actor*`/
  `.target*`, `gui.click`, `ride.loop.*`) as `cobblemon:<event>` sound
  events. Poké Ball throws, send-out (`sendflash` → `ballsparks`/
  `ballsendsparkle` → `ballsparkle`), capture success (`capturesparks`/
  `capturestar`/`afterspark` and Hisuian variants), battle move action
  effect timelines (`data/cobblemon/action_effects`), status timelines and the
  generic damage effect are played by `SnowstormEffects`: the original
  Snowstorm JSON (`data/cobblemon/particle-assets/...`) is simulated
  server-side (emitter lifetime, instant/steady rates, shapes, directions,
  dynamic/parametric motion, rotation, flipbook UVs and random/age UV, tint,
  collision, particle/emitter events) and drawn with the original particle
  textures through generated billboard item models on `ItemDisplay` entities.
  `entity_sound`/`q.sound` and `q.particle` expressions trigger the original
  sounds and effects; action effects without an original file fall back to the
  old vanilla bursts (original Snowstorm JSON and particle textures are
  copied into the JAR/indexed by the build at
  `data/cobblemon/particle-assets/...`, `data/cobblemon/action_effects/...`
  and `data/cobblemon/port-assets/assets/cobblemon/textures/particle/...`).
  Material alpha blending, per-pixel shaders, entity model locator matrices
  and moving-emitter travel-distance events are approximated as documented
  below.
- **Generated resource pack and built-in host** — `/cobblemon resourcepack`
  builds `cobblemon-paper-generated.zip` from the original assets, converted
  original Pokémon/NPC/form/shiny models and textures, generated particle
  region models/definitions (flat billboard quads with the original particle
  textures, UV rectangles, `tintindex: 0` and `custom_model_data` tints),
  item model definitions
  (`assets/cobblemonpaper/items/<id>.json`), generated 16×16 PNG fallback
  icons, JSON models, wallpaper previews and `pack.mcmeta` for every original
  game item (TMs, berries, fossils, Poké Rods, medicines, TM recipe
  ingredients, cooking results and `medicinal_brew`/`medicinal_leek`), machine
  block items and every original species' converted Pokémon models; raw
  bedrock geometry is converted into Java models instead of being copied into
  the pack. Paper item stacks are bound with `ItemMeta.setItemModel(...)` and
  keep a stable numeric `custom_model_data` value. Assets are streamed
  straight from the JAR into the ZIP (with deterministic entry timestamps and
  fastest deflate) so the large pack is not held in memory twice. A
  fingerprint of the original commit, game items and block definitions lets
  the built-in `ResourcePackHost` (JDK `HttpServer`, enabled by default,
  also auto-started for older configs with no external URL) reuse the ZIP
  across `/pokemon reload` and server restarts. Preparation, model/ZIP
  generation, archive packing and publication run on a single background
  executor (`ResourcePackBuildService`, thread `CobblemonPaper-PackBuild`);
  the Paper main thread only schedules the build and is never blocked by it.
  `GeneratedResourcePack.prepare/prepareForItems` normalizes the inputs,
  `generatePrepared` writes to a unique sibling staging file
  `.<zip>.<uuid>.tmp`, reports progress every 4096 entries and checks
  cancellation, computes SHA-1 after closing the ZIP and publishes it with
  an atomic move (`ATOMIC_MOVE` with a `REPLACE_EXISTING` fallback); a failed
  or cancelled build deletes its staging file and keeps the previous archive.
  Only one build can be active at a time (duplicate submissions are
  rejected), the fingerprint is written atomically only after generation
  succeeds, and a valid fingerprint + archive is reused after verifying its
  SHA-1 on the worker. The host binds and starts its HTTP server only after
  the complete archive is published, guards callbacks with a lifecycle
  generation, keeps an in-flight build on `/pokemon reload` when the host
  settings are unchanged and restarts only when they change. It serves
  `/cobblemon-paper-generated.zip` at `resourcePack.host.bind:port` (default
  `0.0.0.0:8123`) or `resourcePack.host.publicUrl` with
  `Content-Type: application/zip`, `X-Pack-SHA1` and `Cache-Control`; joining
  players receive the host URL/SHA1 when no URL is configured, and online
  players are notified on the main thread when a fresh pack becomes ready.
  `/cobblemon resourcepack` runs the build in the background and reports
  stages/progress (`Resource pack: preparing/checking cache/generating/
  publishing`, entry counts and failures) in the log. CI runs
  `scripts/verify-integrity.py` on the Shadow JAR (ZIP CRC, duplicate
  entries, exact port-assets inventory against both indexes, required raw
  files and counts, `JAR` and `PORT_ASSETS_SHA256` digests) and
  `scripts/paper-smoke.py` validates the generated pack ZIP (CRC, duplicate
  names, required entries, every `cobblemonpaper:` item definition model,
  parent and texture reference, and prints its size and SHA-256).
- **Storage** — MySQL 8/HikariCP persistence of party, PC, PC box
  configuration and Pokédex (`player_pokedex`, `player_data`) with
  revision-checked transactions; Testcontainers integration tests. Startup
  validates the connection, runs schema migrations 1–3 and retries transient
  connection failures (`startupAttempts`/`startupRetryDelay`; transient
  SQLState `08`, connect/socket timeouts and DNS errors; bad credentials and
  schema errors are not retried). The pool has bounded connection, socket and
  validation timeouts, keepalive, max-lifetime and idle eviction (the JDBC URL
  adds `connectTimeout`, `socketTimeout` and `tcpKeepAlive=true`). A local
  JSON file backend (`plugins/Cobblemon/playerdata/<uuid>.json`, atomic
  writes, same revision checks) is used automatically when MySQL is not
  reachable (`storage.type: auto`), so the plugin starts on hosts without a
  database; `storage.type: mysql` requires MySQL and `storage.type: file`
  skips the database connection entirely. When MySQL is opened, existing
  local JSON files are copied into MySQL with a read-back integrity check
  (store slots and payloads, Pokédex and PC boxes), players already present
  in MySQL are skipped and the source JSON files are kept as a backup.
- **Starter Poké Ball** — on the first completed join (when the player's
  Party and PC are empty) the plugin chooses a random common implemented
  species from the original species data (legendary, mythical, restricted,
  Paradox, Ultra Beast and undiscovered/low-catch-rate species excluded),
  gives one ordinary Poké Ball containing that Pokémon at Lv.5 and marks the
  player's persistent data so a restart never gives a second starter.
  Right-clicking the occupied ball opens it into Party or PC. Existing
  players with stored Pokémon are marked without receiving a new starter.
- **Spawn eggs and creative menus** — `/pokemon eggs [page]` opens a paged
  creative-inventory style menu with a spawn egg for every implemented
  species; clicking an egg puts it in the inventory and right-clicking a block
  spawns that wild Pokémon at Lv.5. Egg textures are deterministic
  minimalist 16x16 cube/egg sprites coloured by the original species types
  (the original repository has no spawn egg textures). `/pokemon creative`
  (alias `/pokemon balls`) opens the "Creative Inventory — Poké Balls" menu
  with all 46 original Poké Ball items and their original Cobblemon sprites;
  `/cobblemon ball <ball> [count]` and `/cobblemon giveball <player>
  <ball> [count]` give real Poké Ball items directly. `/pokemon give
  <player> <species> [level]` uses the separate `cobblemon.command.give`
  permission, so it works for OP and through LuckPerms without restricting
  it to OP-only players. Paper 1.21.11 has no writable item registry in
  `RegistryEvents`, so custom Cobblemon item IDs cannot be added to the
  vanilla Creative inventory without a client mod; the plugin's
  `/pokemon creative` menu and `/cobblemon ball` are the in-game source of
  the original Poké Ball items (verified in a graphical Minecraft 1.21.11
  client, including the hotbar, inventory and held-item view).
- **Poké Balls** — all original Poké Ball items (including Ancient balls)
  are packaged with their original Cobblemon item models/textures in the
  generated pack; world and battle throws animate the original ball model in
  an arc, play the original `poke_ball.*` sounds, show shakes/capture
  success/break-free, and a successful catch is added to Party/PC with
  persistence.
- **World animation** — server-side original skeletal rigs: per-bone
  `ItemDisplay` models driven by the original poser controllers and Bedrock
  Molang animation clips each tick, plus original `q.look` head tracking.
- **Paper plugin** — async startup of Showdown/data/storage, Paper scheduling of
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
  and Close; the box-info slot previews the box wallpaper through the original
  wallpaper texture model. `pc.on/off/click/grab/drop/release` sounds play on
  the actions.
- **Doubles trainer battles** — `/cobblemon trainer <npc> [doubles]` and the
  battle GUI support `GEN_9_DOUBLES`: two active move rows (slots 0–3 and
  9–12), active info icons 8/17, six party slots 18–23, target buttons 27–30
  using Showdown target locators (`+1` Foe 1, `+2` Foe 2, `-1` Ally a, `-2`
  Ally b), per-active choices (with a prompt for active 2), and a 60-tick
  auto-choice fallback; active Pokémon are seated from the request's side
  data so the GUI is complete even when Showdown sends the first request
  before the switch lines.
- **Duels and Velocity routing** — `/duel <player>` on Paper validates the
  opponent, keeps both players out of battles and checks both loaded sessions,
  then sends an invitation. The challenged player gets an invitation screen
  with Accept/Decline buttons (closing it declines); the requester waits for
  the answer. After acceptance both players open the existing `PokemonGui`
  party/PC selection GUI in duel mode (the same inventory layout, party/PC
  slots, search and box navigation remain available): the first click
  highlights a non-fainted Pokémon, the second click on the highlighted
  Pokémon confirms the choice, and a confirmed choice is locked. While one
  player has confirmed and the other is still choosing, the confirmed player
  sees the shared waiting screen (own head in the bottom centre slot 49,
  opponent head in the top slot 4; each head shows `Confirmed: <summary>` or
  `Waiting for selection...`) and the opponent sees the confirmed summary in
  chat. The pure `duel-protocol` state machine (`DuelStateMachine`,
  `DuelPhase`, `DuelSession`) starts a shared 5-second countdown only after
  both players confirmed; both waiting screens show the same
  `Duel — Starting in Ns` timer. When it finishes, the final `REQUEST` with
  both locked Pokémon (canonical `PokemonJsonCodec` JSON, slot type/index
  and summaries for requester and target) is sent through
  `cobblemonpaper:duel`; invitations, selections and countdowns cancel on
  quit, decline, closing the selection without confirming or critical
  errors. The separate `velocity` Kotlin module
  (`CobblemonPaperVelocity-0.1.0-SNAPSHOT.jar`) validates both selections,
  rejects duplicate requests/deliveries, redirects both players to the
  registered `Duels` server with `createConnectionRequest`, waits for both
  `ServerPostConnectEvent`s and forwards a `START` message with both
  selections to Duels; disconnects cancel pending duels and notify the
  opponent. Its `/duels` proxy command connects a player directly to
  `Duels`. On the Duels server the Paper plugin listens on the same channel,
  claims one start per request, waits for both players and data, and starts
  the existing Showdown PvP battle (`GameService.startPvpBattle`) with
  exactly the Pokémon selected by each player; the existing battle GUI and
  battle system are reused. The proxy server name is `Duels`
  (`[servers] Duels = "..."` in `velocity.toml`).
- **Real client verification** — CI starts `scripts/paper-smoke.py` (Paper
  1.21.11 build 133 + MySQL 8.4 + the Shadow JAR) and then runs
  `scripts/client-smoke.mjs`, a real mineflayer 4.39.1 bot for Minecraft
  1.21.11 (`minecraft-protocol` 1.68.0 on Node 22). The bot joins the live
  server, is op'ed by the smoke script and verifies in order:
  1. the built-in pack host offers the pack at
     `http://127.0.0.1:8123/cobblemon-paper-generated.zip`, the bot accepts
     it and downloads a >50 MB ZIP containing the original models, textures,
     sounds, converted Pokémon form/shiny models
     (`poke/pikachu_male.json`, `poke/pikachu_male__shiny.json`,
     `poke_pikachu_male__shiny.json` definition, Partner and Gigantamax
     definitions), converted NPC model, original wallpaper texture and
     wallpaper preview model, generated item model definitions, and checks
     that raw bedrock Pokémon/NPC geometry is not shipped;
  2. `/pokemon info`, follower `send`/follow/recall smoke (carrier and visible
     ItemDisplay spawned, owner teleported 10 blocks, marker moved toward the
     owner, recall removed the carrier), Pokédex GUI (list, detail click,
     `gui.click` sound), `/cobblemon ability/move/item/feature/rename/box`,
     cooking (`red_aprijuice`) + `usecooked` with the campfire pot take-item
     sound;
  3. `/pokemon give garchomp 50` + `/cobblemon ride 2` → real horse mount
     (`Horse Garchomp Lv.50 (LAND)`) with a visible Pokémon `ItemDisplay`
     model, 24 `vehicle_move` packets moving the horse 3 blocks server-side,
     `/cobblemon dismount` removing the horse and its ItemDisplay, then
     Garchomp shift-clicked to PC slot 1;
  4. the Party/PC GUI: selection, swap, drag (QUICK_CRAFT), shift-click,
     search (`pikachu`), detailed screen (HP, ability, Back) and the
     `pc.on/grab/drop/off` sounds;
  5. placed PC / Healing Machine / Pasture / TM Machine / Campfire Pot
     blocks with their sounds, deposit/withdraw, paging to Thunderbolt and
     crafting/teaching it, and cooking a potion; the Pasture marker and wild
     markers must have visible Pokémon `ItemDisplay` models;
  6. NPC spawn with a visible trainer `ItemDisplay` model, right-click
     trainer battle, list/remove, `/pokemon battle` + `/battle catch
     master_ball`, `/pokemon catch`, a wild spawner marker battle, and
     capturing a wild marker by throwing a Master Ball;
  7. `/cobblemon migrate world` (old party/PC JSON plus a binary `.dat`
     under the player party store: `3 files, 3 Pokémon found, 2 imported`,
     duplicate UUID skipped on the second run: `0 imported`), `migrate db`
     Mongo export, placement in party slots 5–6 and PC slot 2;
  8. the doubles trainer battle GUI: `(Doubles)` title, both active rows and
     info icons, party row, target button `+2` re-rendering the move names,
     choosing a move for each active, `Choose a move for active Pokémon 2.`,
     Showdown accepting both choices and resolving the turn, then forfeit;
  9. `/duel DuelBot` with a second mineflayer bot: the requester gets
     `Duel invitation sent to DuelBot`, DuelBot receives the invitation
     screen (`Duel invitation from CobbleBot`) and challenge message, accepts
     it, both bots open the existing `Pokémon Storage` selection GUI, each
     clicks a party Pokémon twice (highlight, then confirm), the requester
     first sees `Duel — Waiting` while DuelBot chooses, then both see the
     shared `Duel — Starting in Ns` countdown, `Both players confirmed!`
     and `Teleporting both players to Duels...` when it finishes; the
     actual Velocity redirect is covered by `DuelCoordinatorTest` and the
     Velocity plugin JAR check;
  10. **restart persistence**: the smoke script stops Paper, starts it again
     on the same world and MySQL database, checks that the pack host reused
     the fingerprinted ZIP, validates the generated pack ZIP (`testzip`,
     duplicate names, required entries, item-definition/model/parent/texture
     references) and a second mineflayer bot verifies the restored party
     (`Party (6/6)`, Pikachu Lv.10), PC slot 2 (Squirtle Lv.9), nickname
     `Sparky`, Pokédex progress, `/pokemon heal` and absence of saved-data
     load errors.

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
- `/pokemon eggs [page]` — open the paged spawn egg menu for every
  implemented species.
- `/pokemon creative [page]` (alias `/pokemon balls [page]`) — open the
  "Creative Inventory — Poké Balls" menu with all 46 original Poké Ball
  items; clicking a ball puts it in the inventory.
- `/pokemon send <slot>` (`/pokemon follow <slot>`) — send a party Pokémon
  out as a world follower; `/pokemon recall` returns it to its Poké Ball.
- `/pokemon reload` — reload configuration (database settings require a
  restart).
- `/duel <player>` — send a duel invitation; the challenged player accepts
  or declines, both choose a Pokémon with two clicks in the existing
  Party/PC GUI, wait for the shared countdown and then both are redirected
  to the `Duels` server.
- `/duels` — Velocity proxy command that connects the player directly to the
  `Duels` server.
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
  holding a Poké Rod), Poké Balls (`ball <ball> [count]`, admin
  `giveball <player> <ball> [count]`), NPC trainer battles (`trainer <npc>` or `trainer <npc>
  doubles`), riding (`ride <slot>`, `dismount`), followers (`send <slot>`,
  `recall`), cooking (`cook <recipe>
  [seasonings]`, `usecooked <slot>`), world NPCs (`npc spawn <npc>`, `npc
  list`, `npc remove <trainer>`), machine block items (`giveblock <block>
  [count]`, `tmmachine`), generated resource pack (`resourcepack`), legacy
  migration (`migrate world <dir>`, `migrate db <player> <path>`, `migrate
  file <player> <path>`) and admin item giving (`givegameitem <player>
  <item> [count]`).

## Duels setup

1. Register the duel backend in `velocity.toml` under `[servers]` as
   `Duels = "host:port"` (the Velocity plugin looks up this exact name,
   case-insensitively). Keep the main Paper server as the player's initial
   backend.
2. Install `velocity/build/libs/CobblemonPaperVelocity-0.1.0-SNAPSHOT.jar`
   in Velocity's `plugins/`.
3. Install `plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar` on the main
   Paper server and on the `Duels` Paper server (the Paper side opens the
   selection GUI on the main server, sends `cobblemonpaper:duel` requests to
   Velocity, and consumes the forwarded `START` message on Duels to start
   the existing PvP battle).
4. Players run `/duel <nickname>` on the main server; the challenged player
   accepts or declines, both choose a Pokémon in the existing storage GUI
   (first click highlights, second click confirms), the shared countdown
   runs, and both players are redirected through Velocity to `Duels`.
   `/duels` on Velocity connects a player directly to the `Duels` server.

## Modules

- `engine` — Pokémon model, species/form/evolution/Pokédex/spawn/tag loading,
  capture/evolution/spawn logic, Showdown protocol models and the GraalJS
  Showdown service.
- `storage-mysql` — MySQL schema migrations and MySQL/HikariCP repository.
- `duel-protocol` — shared binary `cobblemonpaper:duel` wire protocol used by
  both Paper and Velocity (REQUEST/START messages with both selected Pokémon
  payloads, UUID/slot validation and size limits) and the pure duel state
  machine (`DuelStateMachine`: invitation, two-click selection, shared
  countdown, cancellation and redirect, plus one-shot battle-start claims).
- `plugin` — Paper plugin lifecycle, Showdown/data bootstrapping, commands,
  `/duel` invitation/selection/waiting/countdown integration, duel message
  listener, session saving and Shadow JAR packaging
  (`CobblemonPaper-0.1.0-SNAPSHOT.jar`).
- `velocity` — separate Kotlin Velocity plugin
  (`CobblemonPaperVelocity-0.1.0-SNAPSHOT.jar`): duel channel listener,
  pending duel router, redirects to the `Duels` server, duel data forwarding
  and the `/duels` proxy command.

## Build requirements

- JDK 21
- Gradle Wrapper 8.14.3
- Velocity 3.4+ proxy for the separate Velocity plugin; register the duel
  backend as `Duels` in `velocity.toml` and install
  `velocity/build/libs/CobblemonPaperVelocity-0.1.0-SNAPSHOT.jar` in the
  proxy's `plugins/` directory. Install the Paper plugin on both the main
  Paper server and the `Duels` Paper server so the forwarded duel data is
  consumed and the existing PvP battle is started there.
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
        textures/pokemon/ textures/npcs/ textures/gui/pc/wallpaper/
        bedrock/pokemon/models/ bedrock/npcs/models/
        sounds/ sounds.json
    cobblemon-paper/
  ```

  Data is not committed to this repository. CI fetches it from
  `https://gitlab.com/cable-mc/cobblemon.git` at pinned commit
  `5aba9a9c58f657037e336151589ef5fed2e11421`.
- At runtime the plugin loads GraalJS 25.0.0 from `plugins/Cobblemon/graaljs`
  (the same folder as `plugins/Cobblemon/config.yml`). When those JARs are
  missing it downloads the pinned set (`polyglot`, `js-language`,
  `truffle-runtime`, `truffle-api`, `truffle-compiler`, `regex`,
  `shadowed:icu4j`, `sdk:collections`, `sdk:nativeimage`, `sdk:word`,
  `sdk:jniutils`) from Maven Central into that folder and loads them through
  an isolated classloader; `plugin.yml` `libraries` is not used and the
  GraalVM classes are not bundled in the Shadow JAR. GraalJS 25 fixes the
  `sun.misc.Unsafe.ensureClassInitialized` failure on Java 25 hosts.
- If `plugins/Cobblemon/config.yml` has a YAML syntax error (for example an
  unclosed quote on the line before the password), the plugin logs a warning
  and reads `database.*`, `storage.*` and the other settings with the
  tolerant parser (`ConfigText`) instead of disabling itself; the 4
  `ConfigTextTest` cases cover this exact broken-YAML scenario.
- Storage is configured in `plugins/Cobblemon/config.yml`: `storage.type`
  (`auto` by default, or `mysql` / `file`), `storage.directory`
  (`playerdata` under `plugins/Cobblemon`), `database.host/port/name/username`
  and `database.password` (or `COBBLEMON_DB_*` environment variables; the
  password is never logged). With `auto`, an unreachable MySQL logs a short
  warning and the plugin continues with local JSON files; no database server
  is needed for the plugin to start, while `mysql` requires it.
  `database.host` accepts a host name with letters and digits
  (`mysql123.hosting.example.com`), an IP address, or `host:port`; MySQL
  connections prefer TLS (`sslMode=PREFERRED`) and allow public key retrieval
  for `caching_sha2_password`, and the queries work on MySQL 5.7/8 and MariaDB.
  `database.pool` supports `maximumPoolSize` (10), `minimumIdle` (2),
  `connectionTimeout` (10000 ms), `socketTimeout` (30000 ms),
  `validationTimeout` (5000 ms), `keepaliveTime` (300000 ms),
  `maxLifetime` (1800000 ms), `idleTimeout` (600000 ms), `startupAttempts`
  (3) and `startupRetryDelay` (2000 ms). Transient startup failures are
  retried (transient SQL exceptions, SQLState `08`, connect/socket timeouts
  and DNS errors; authentication and schema errors fail immediately), the
  pool is validated before use and closed on shutdown. Opening MySQL while
  local JSON files exist runs a safe migration: players already in MySQL are
  skipped, new rows start at revision 0, every copied slot/payload, Pokédex
  and PC box is read back and compared (revisions ignored), and the original
  JSON files are never modified or deleted.

## Local verification

```bash
cd cobblemon-paper
./gradlew clean build
bash scripts/verify-jar.sh
bash scripts/verify-velocity-jar.sh
python3 scripts/verify-test-results.py
python3 scripts/verify-integrity.py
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

The expected Shadow JAR paths are
`plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar` and
`velocity/build/libs/CobblemonPaperVelocity-0.1.0-SNAPSHOT.jar`.

## CI

`.github/workflows/ci.yml` runs on Ubuntu with JDK 21 and Node.js 22, fetches
the pinned Cobblemon data (including `ride_settings`, `seasonings` and
`recipe/campfire_pot`, `textures/pokemon`, `textures/npcs`,
`textures/gui/pc/wallpaper`, `bedrock/pokemon/models` and
`bedrock/npcs/models`), installs the real client bot (`npm install --prefix
scripts`), builds all modules with the Gradle Wrapper, runs engine tests
(including real Showdown battles in GraalJS), MySQL Testcontainers tests,
plugin tests, duel protocol tests and Velocity router tests, verifies that
the mandatory suites actually executed (**253 tests**: engine 182,
storage-mysql 19, plugin 30, duel-protocol 14, velocity 8, including the
`MysqlConfigTest` pool/timeouts/retry cases (local-JSON-to-MySQL migration
read-back is verified live on PokeLand), the `ResourcePackBuildServiceTest`
async/cache/cancellation cases and the `GeneratedResourcePackTest`
staging/atomic-publish case), and verifies the
resulting Shadow JAR (relocations, original data resources and indexes,
converted Pokémon/NPC geometry index, Showdown archive, no
Fabric/Forge/NeoForge classes, no server-provided Paper/SLF4J classes) and
the Velocity plugin JAR (`velocity-plugin.json`, main/coordinator/command/
protocol classes, no bundled Velocity/Paper/SLF4J classes). `scripts/verify-integrity.py`
then checks the JAR ZIP CRC, duplicate entries, exact port-assets inventory
against both indexes, required raw files and counts and prints the JAR
SHA-256 and `PORT_ASSETS_SHA256`. The Paper smoke step boots Paper 1.21.11
build 133 with MySQL 8.4, sends `/pokemon reload` after `Done`, waits for
the background resource pack build's actual `Built-in resource pack host
started at ...` line (not the earlier informational `wait for ...` message)
(`resourcePack.host.enabled: true`, bind `127.0.0.1`, port `8123`), and then
starts the mineflayer client bot against the live server. It checks
`CLIENT_SMOKE_RESULT PASSED` (pack download with original assets and
converted Pokémon form/shiny/NPC/wallpaper models, visible Pokémon/mount/NPC/
block displays, GUIs, PC search/drag/detail, doubles battle GUI, blocks,
NPCs, real entity riding, cooking, capture, wild spawns with the
`cobblemonpaper_wild` behaviour marker, world JSON/binary
NBT and MongoDB migration, and a second bot verifying the `/duel`
invitation, two-click selection, waiting screen and shared countdown), then validates the generated pack ZIP (`testzip`,
duplicate names, required entries, item-definition/model/parent/texture
references and its SHA-256), restarts Paper on the same world/MySQL and
checks `RESTART_SMOKE_RESULT PASSED` (reused pack fingerprint, restored
party, PC, nickname, Pokédex progress, healing and no load errors). The CI
log confirms background pack generation without main-thread blocking and
0 Watchdog / `has not responded` lines. CI uploads
the verified JARs as the workflow artifact `cobblemon-paper-jars` (kept 7 days)
and, on pushes to `main`, publishes them to the `ci-latest` prerelease so the
owner's servers can pull the exact verified build. The live deployment to
`panel.plugged.host` used those release assets through the panel file-pull API.

Latest green run (253 tests: engine 182, storage-mysql 19, plugin 30,
duel-protocol 14, velocity 8, including the MySQL pool/timeout/retry tests
and the riding smoke nearest-horse selection fix; the local-JSON-to-MySQL
migration read-back was verified live on PokeLand; final stage full Kotlin
MoLang runtime, generic
BehaviourBrain executing original scripts, Pokémon fullness/metabolism/sleep/
cooldowns lifecycle, Stage 5 owned/pasture/follower AI, slathered saccharine
logs, saccharine leaves environment ticks and wool visibility, plus Stage 4
wild behaviour, Shadow JAR and Velocity plugin JAR, resource
integrity/SHA-256 checks, Paper 1.21.11 runtime smoke test on JDK 25 with
GraalJS 25.0.0 and the resource pack generated/published on a background
thread, real client bot including starter ball, spawn egg menu, Poké Ball
models, caught Pokémon follower send/follow/10-block owner teleport/recall
with persistent carrier and visible ItemDisplay, original skeletal rig
animation with rig-scale correction, locator origins, pose conditions and
quirk playback/far-rig throttling, `cobblemonpaper_wild` wild behaviour
marker with static fallback display synchronization, `/duel` invitation,
two-click selection, waiting screen and shared countdown, real riding mount
(the bot selects the horse under the rider so a wild horse in the smoke
world cannot be picked), and restart persistence with cached pack reuse;
the generated pack includes the saccharine leaves and log/slathered log block
item models):
https://github.com/artem205455/Cobblemon-Paper-Port/actions/runs/50979728732
(job `157384659482`, commit `dbfa595`, success 4m 0s; Paper smoke step
2m 44s with `CLIENT_SMOKE_RESULT PASSED` (the riding mount moved from
`5.5` to `7.625` with 17 `vehicle_move` packets) and
`RESTART_SMOKE_RESULT PASSED`, 0 Watchdog / `has not responded` lines;
Paper JAR `105785330` bytes, SHA-256
`d74b5ec2d81c7fa95cb147b6256105bf98e94fdb25b2b53e9d832c65e3e69286`;
Velocity JAR SHA-256
`ff6658eb1d4895f121495e88820bf99704d6ed4fa7f8c44f18c52d6a4f2ab0c0`;
generated pack `169237450` bytes, SHA-256
`18d24e70ba9c025048cabb14df25061a4f4af24403fdcd71e3cce5d3f3fdc563`,
`files=248817 item_definitions=118189 models=117637`).

### Live servers

The currently deployed verified `ci-latest` build is
https://github.com/artem205455/Cobblemon-Paper-Port/actions/runs/50979728732
(job `157384659482`, commit `dbfa595`, Paper JAR `105785330` bytes, SHA-256
`d74b5ec2d81c7fa95cb147b6256105bf98e94fdb25b2b53e9d832c65e3e69286`); all
four servers are running. PokeLand and PokeDuel now use the panel MySQL
database instead of the local-file fallback:

- **MySQL database**: created through the panel under PokeVelo (only
  PokeVelo exposed the database host): `db.plugged.host:3306`, database
  `s90c21cb8_cobblemon_port`, username `u90c21cb8_eowpKv2qnl` (UUID
  `4ab4dfe7-4c92-4094-a4a4-0e5f51cd7a5a`, host UUID
  `96ba1fce-d6fc-4fe3-9721-bf7e3d1714ee`, DNS `45.90.98.181`). The password
  is stored only in `config.yml` on PokeLand and PokeDuel (mode `-rw-------`,
  `600`, owner-only) and in the panel's database details; it is not in this
  repository, logs or reports. Both game servers connected successfully to
  `db.plugged.host:3306`.
- **PokeLand** (`main`, `gb1:20002`) and **PokeDuel** (`duels`, `gb1:20001`):
  `/plugins/CobblemonPaper-0.1.0-SNAPSHOT.jar` is `105785330` bytes (SHA-256
  `d74b5ec2d81c7fa95cb147b6256105bf98e94fdb25b2b53e9d832c65e3e69286`);
  previous builds are kept on both as
  `/plugins/CobblemonPaper-0.1.0-SNAPSHOT.jar.before-mysql.bak`
  (`105774114` bytes), `...jar.before-async.bak` (`105741130` bytes) and
  `...jar.before-display-sync.bak` (`105773181` bytes). The pre-MySQL
  configuration is kept on both as
  `/plugins/Cobblemon/config.yml.before-mysql.bak`. `spigot.yml`
  `timeout-time` remains `60`.
- **Connection and migration settings** on both servers: host
  `db.plugged.host`, port `3306`, name `s90c21cb8_cobblemon_port`,
  username `u90c21cb8_eowpKv2qnl`; `database.pool`: `maximumPoolSize: 10`,
  `minimumIdle: 2`, `connectionTimeout: 10000`, `socketTimeout: 30000`,
  `validationTimeout: 5000`, `keepaliveTime: 300000`,
  `maxLifetime: 1800000`, `idleTimeout: 600000`, `startupAttempts: 3`,
  `startupRetryDelay: 2000`; `storage.type` was switched from `auto` to
  `mysql` after the migration. The public Resource Pack Host settings are
  listed below; all other sections are unchanged.
- **PokeDuel deployment** (`storage.type: auto` first, then `mysql`):
  `CobblemonPaper-MySQL - Starting...` at 05:29:00 and `Start completed.`
  at 05:29:05; schema migrations `1`, `2` and `3` applied at 05:29:05;
  engine ready at 05:29:27 with `MySQL storage connected` and
  `Showdown ready=true`; no local-fallback warning; the cached pack ZIP was
  reused. After switching to `storage.type: mysql` and restarting, MySQL
  connected again at 05:31:56 and engine ready at 05:32:17 with
  `MySQL storage connected`; no migration was needed because PokeDuel had no
  local player data.
- **PokeLand deployment** (`storage.type: auto` first): MySQL connected at
  05:30:15; at 05:30:16 the migrator logged
  `Local storage migration: copied 96ffa7af-23e2-33a4-accf-129b1c8e78bc to MySQL (2 Pokémon); source file kept`
  and `Local storage migration: copied 1 player(s) to MySQL; original JSON files kept`;
  engine ready at 05:30:22 with `MySQL storage connected`. After switching
  to `storage.type: mysql` and restarting, MySQL connected at 05:31:31 and at
  05:31:32 the migrator logged
  `MySQL already has data for 96ffa7af-23e2-33a4-accf-129b1c8e78bc; database data kept and local file left untouched`;
  engine ready at 05:31:38 with `MySQL storage connected`. The original
  local file
  `/plugins/Cobblemon/playerdata/96ffa7af-23e2-33a4-accf-129b1c8e78bc.json`
  is still `2935` bytes (modified 2026-12-20T16:05:03Z), its
  `.before-mysql.bak` is `2935` bytes and the pre-MySQL config backup is
  `3217` bytes.
- **MySQL data verification** (read-only panel database explorer on
  PokeVelo's database): `schema_migrations` has versions `1`, `2`, `3`
  (applied 2026-12-22 05:29:05); tables `players`, `pokemon`, `stores`,
  `store_slots`, `player_pokedex`, `player_data`, `schema_migrations`;
  `players=1`, `pokemon=2`, `stores=2`, `store_slots=2`, `player_data=1`,
  `player_pokedex=1`. The slots contain `PARTY` slot `0` →
  `cobblemon:pikachu` Lv.100 (`form Normal`) and `PC` slot `0` →
  `cobblemon:pikachu` Lv.1 (`form Normal`); store and Pokémon revisions
  are `1`. Payload versions are `1`, payload sizes: Pokémon `826`/`1137`
  bytes, `player_data` `12` bytes, `player_pokedex` `269` bytes. The
  migrator's read-back integrity check covered store slots/payloads, Pokédex
  and PC boxes, and the restart kept the database rows without re-copying or
  overwriting them from the local JSON file.
- **Network and allocations**: primary game allocations are unchanged and
  remain locked: PokeHub `0.0.0.0:20000`, PokeDuel `0.0.0.0:20001`, PokeLand
  `0.0.0.0:20002`, PokeVelo `0.0.0.0:30014`. Two dedicated HTTP allocations
  were added through the panel: PokeLand `20005` (UUID
  `f50e9bc9-20e7-43ea-a300-eeefdb54c75b`) and PokeDuel `20004` (UUID
  `6785773e-475c-495e-bf91-dabcaf58abe0`), both `0.0.0.0` /
  `gb1.plugged.host`, note `Cobblemon Resource Pack Host HTTP`. The panel
  first auto-assigned `20003` to PokeLand; that allocation was released, so
  `20003` is free and not occupied. DNS: `gb1.plugged.host` →
  `66.51.120.246`, `fr2.plugged.host` → `51.159.221.195`,
  `db.plugged.host` → `45.90.98.181`. `velocity.toml` (unchanged) binds
  `0.0.0.0:30014` and routes `poke = "66.51.120.246:20002"`,
  `Duels = "66.51.120.246:20001"`, `lobby = "66.51.120.246:20000"`,
  `try = ["lobby"]`. Fresh logs: PokeVelo `Duel router ready (channel
  cobblemonpaper:duel, server Duels)`, `Listening on ...:30014`, `Done`;
  PokeHub loads FancyNpcs 2.13.0 and MCKotlin-Paper 1.5.1 and starts on
  `0.0.0.0:20000` with `Done`; PokeLand and PokeDuel fresh logs report
  `Cobblemon engine ready: 1025 species loaded, MySQL storage connected,
  Showdown ready=true.`, with no MySQL fallback warnings and no Watchdog.
- **Public Resource Pack Host**: both live configs (`config.yml`, mode
  `-rw-------`/`600`) now have `resourcePack.host.enabled: true`,
  `bind: "0.0.0.0"`, `publicUrl` set, and the other `resourcePack` URLs
  empty:
  - PokeLand: port `20005`, `publicUrl:
    "http://66.51.120.246:20005/cobblemon-paper-generated.zip"`; fresh log
    at 08:26:11: `Built-in resource pack host started at
    http://66.51.120.246:20005/cobblemon-paper-generated.zip
    (0.0.0.0:20005, 248817 files, SHA1
    492181cf8ecd0771144388a0ec52d4bb71bcd640)`.
  - PokeDuel: port `20004`, `publicUrl:
    "http://66.51.120.246:20004/cobblemon-paper-generated.zip"`; fresh log
    at 08:26:49: `Built-in resource pack host started at
    http://66.51.120.246:20004/cobblemon-paper-generated.zip
    (0.0.0.0:20004, 248817 files, SHA1
    492181cf8ecd0771144388a0ec52d4bb71bcd640)`.
  - **External download verified**: PokeVelo (separate `fr2` host) downloaded
    both public URLs through the panel `files/pull` endpoint; both ZIPs were
    exactly `169237450` bytes and SHA-1 of the downloaded bytes was
    `492181cf8ecd0771144388a0ec52d4bb71bcd640` (matching the CI/log
    archive). The temporary PokeVelo test files were deleted afterwards.
  - Clients receive the URL and hash through the existing plugin mechanism:
    `PlayerConnectionListener.sendResourcePack` calls
    `ResourcePackHost.urlFor()` (which returns the configured `publicUrl`
    when non-blank) and `player.setResourcePack(url,
    resourcePackHostSha1)`; the HTTP host still serves
    `/cobblemon-paper-generated.zip` with `X-Pack-SHA1`.
- **Rig/display deployment and graphical verification (current)**: the
  D-space rig fix JAR from commit `8763dc9` (`105793097` bytes, SHA-256
  `b3b803d4b60fb1d0a7148be34f3d9e0920b493fc6905de316720430e7eb4920d`,
  CI job `157551495572` passed) was pulled to PokeDuel
  (`/plugins/CobblemonPaper-0.1.0-SNAPSHOT.jar`; the old `105785330`-byte
  JAR and the config/server.properties/ops are kept as backups). PokeDuel
  generated the new pack (`cobblemon-paper-generated.zip`, 265,992 files,
  174,966,581 bytes, SHA-1
  `f37dcb9c6237a52471d93efc934f52f35dbe25e5`, fingerprint
  `fe34c4b6cb737b0b1e2350b0c4f9e0012b2e0a0c1f4d1ad6dd245af46c51d645`)
  and its host now serves it at `http://66.51.120.246:20004/...` (the host
  reuses the ZIP after restarts). The graphical verification workflow
  (`Visual client verification`) uses this PokeDuel deployment through
  PokeVelo. A temporary `VisualCheck` OP was added for the graphical runs
  and removed afterwards (`/ops.json` restored from
  `/ops.json.before-visual-check.bak` and verified to contain only
  `artem205455`; PokeDuel restarted and reused the same pack at 12:06:59).
  The same JAR was then deployed to PokeLand: the old `105785330`-byte JAR
  is kept as `.before-rig-dspace.bak`, `config.yml`/`server.properties`
  are backed up, JAR `105793097` was pulled from `ci-latest` at 12:13:52,
  PokeLand reached `Done (19.962s)` at 12:14:14, engine ready with `MySQL
  storage connected` at 12:14:21, generated the same 265,992-file pack in
  the background and published it at 12:15:47 (`Built-in resource pack
  host started at http://66.51.120.246:20005/cobblemon-paper-generated.zip`,
  SHA1 `f37dcb9c6237a52471d93efc934f52f35dbe25e5`). `VisualCheck`'s MySQL
  test data (shiny Pikachu, Galar Slowpoke, Sealeo in Party, Slaking in PC)
  remains as test data for that test player only.
- **Earlier deployments (history)**: the PokeDuel fresh-cache test and the
  `fedc46c` deployment ran before the MySQL migration with local file
  storage (MySQL `127.0.0.1:3306` was not available); those logs and JARs
  are kept below as history.
- **Earlier PokeDuel fresh-cache test** (async pack build `62c4d31`, JAR `105773181`
  bytes, SHA-256
  `3a32811a7633088b9075e4956f7ad0d091377a8585c5170446377c4f3f9fedf4`):
  with the old JAR and pack cache backed up,
  `cobblemon-paper-generated.zip` and its fingerprint were deleted and that
  JAR was pulled from `ci-latest` before start. The server reached
  `Done (49.623s)`, `Showdown ready` at 22:23:15 and engine ready with 1025
  species, local file storage and Showdown ready=true; the pack build then
  ran on the background thread from 22:23:16 to 22:24:58 (248817 files, SHA1
  `492181cf8ecd0771144388a0ec52d4bb71bcd640`) and published the
  `169237450`-byte ZIP and its fingerprint before the built-in host started.
  The fresh log has 0 `Watchdog` / `The server has not responded` lines;
  only the expected MySQL fallback warning is present. `/pokemon reload`
  succeeded at 22:26:34 without cancelling the host, and
  `/cobblemon resourcepack` at 22:27:12–22:27:13 reused the cached ZIP
  (`Reusing generated resource pack ...`), restarted the host and reported
  `Generated ... 248817 files for 1586 items. SHA1 ...`. The server stayed
  running with no Watchdog lines.
- **Earlier deployment `fedc46c`**: PokeDuel and PokeLand were stopped, their
  previous `105773181`-byte JARs backed up as `.before-display-sync.bak`, the
  new `105774114`-byte JAR pulled from `ci-latest`, and both started with the
  valid pack cache retained. PokeDuel reached `Done (49.185s)`, `Showdown
  ready` and engine ready (1025 species, local file storage, Showdown
  ready=true) at 23:20:28, reused the cached pack at 23:20:29–30 and started
  the built-in host at 23:20:30. PokeLand reached `Done (20.060s)`,
  `Showdown ready` and engine ready at 23:23:14, reused the cached pack and
  started the host at 23:23:14–15. Both fresh logs show 248817 files / SHA1
  `492181cf8ecd0771144388a0ec52d4bb71bcd640`, no Watchdog and no
  `The server has not responded` lines; only the expected MySQL fallback
  warning is present. All four servers remained `running`.
- **PokeHub** (lobby, `gb1:20000`): started without any Cobblemon JAR;
  FancyNpcs 2.13.0 and MCKotlin-Paper 1.5.1 are enabled and the log reaches
  `Done`.
- **PokeVelo** (Velocity proxy, `fr2:30014`):
  `/plugins/CobblemonPaperVelocity-0.1.0-SNAPSHOT.jar` is `1863270` bytes
  (SHA-256
  `ff6658eb1d4895f121495e88820bf99704d6ed4fa7f8c44f18c52d6a4f2ab0c0`);
  the proxy logs `Duel router ready (channel cobblemonpaper:duel, server
  Duels)` and `Done`. `velocity.toml` registers `poke`, `Duels` and `lobby`,
  with `try = ["lobby"]`.

The built-in pack host is now exposed on PokeLand (`0.0.0.0:20005`) and
PokeDuel (`0.0.0.0:20004`) with the public URLs above, and external
downloads of both ZIPs were verified (size and SHA-1). The host still uses
plain HTTP without CDN/HTTPS termination. Live checks were done through the
panel API (`/resources`, `/logs`, `/files/stat`, `/files/contents`,
`/files/copy`, `/files/delete`, `/files/download`, `/files/pull`, `/power`,
`/command`, `/allocations`, `/files/chmod` and read-only
`/explorer/schema` + `/explorer/query`) and DNS over HTTPS. A real graphical
Minecraft 1.21.11 client is also launched by the `Visual client verification`
GitHub Actions workflow (`scripts/visual/`): it runs Minecraft under Xvfb
with Mesa llvmpipe, connects to PokeVelo, moves to PokeDuel with `/duels`,
accepts the server resource pack prompt, runs in-game commands and saves
screenshots and client logs to the `visual-verify` release.

## Known remaining work

- Original Cobblemon item/block models, textures, sounds, Pokémon/NPC
  geometry, `sounds.json`, native animation clips and posers are copied or
  converted from the pinned data at build time. The original Snowstorm
  particle JSON, action effect JSON and particle textures are copied into the
  JAR and played by `SnowstormEffects` through generated `ItemDisplay` region
  models. Wild/pasture/riding/follower Pokémon render with a server-side
  skeletal rig: one vanilla `ItemDisplay` per cube-bearing bone plus separate
  displays for cubes whose rotation cannot be represented by one Java element,
  per-bone converted item models, and transformation matrices computed each
  tick from the original poser controllers
  (`IDLE`/`WALK`/`RUN`/`SWIM`/`FLOAT`/`FLY`/`HOVER`/`SLEEP`/`ATTACK`/`FAINT`,
  `q.look`, original `isTouchingWater`/`isBattle`/sand/dusk and `conditions`
  pose requirements), original Bedrock Molang animation clips and resolve-first
  named animations (pose-specific named animations and top-level `cry`/faint/
  physical animations are preferred, with clip-length playback). Display matrix
  translations use block units while mesh scale uses the 16× larger item-model
  scale, and original geometry locators are parsed and evaluated from the
  current animated bone matrices for particle origins (height-based fallback
  remains only when a model has no such locator). No client mod is required
  for this, and unit tests parse/sample the real Slowpoke/Slaking/Bulbasaur/
  Chikorita/Garchomp/Pikachu posers/clips, check locator parsing, verify the
  generated per-bone/extra-cube pack entries and verify the generated
  Snowstorm particle region models and mirror adaptation.
  Remaining limitations: the original Snowstorm renderer is client-side, so
  the standalone server runtime approximates what vanilla `ItemDisplay` and
  item models cannot express — material `ADD`/`BLEND` alpha blending and
  per-pixel shaders, alpha in tints (vanilla item model tints are RGB only),
  locator positions are exact origins but locator orientations are not
  exposed to vanilla commands, full voxel/AABB collision (a point collision
  check with bounce/friction/expire is used), source velocity transfer for
  `particle_with_velocity` events, moving-emitter travel-distance event
  triggers (stationary anchor emitters are used), and the stale original
  action-effect references that have no particle JSON (`cobblemon:anger`,
  `cobblemon:anger_steaming`, `cobblemon:bubble_target`,
  `cobblemon:intestation_targetsmallhits`, `cobblemon:leechlife_targetdrain`)
  are skipped just as on the original client. Two original particle textures
  (`textures/particle/flash`, `cobblemon:textures/particle/charge_orb`) are
  missing in the pinned data and use the original generic fallback texture.
  Animation quirks (`q.bedrock_quirk` such as blink) are scheduled on their
  own timeline (3 s first delay, ~7 s interval) and are paused while a named
  animation or one-shot state plays. Static GUI/fallback item models can only
  express one Java element rotation (one axis within ±45°): exact quarter
  turns are baked into geometry and other non-representable cube rotations
  are approximated there, while rigged Pokémon render the full three-axis
  rotation exactly on separate displays. Static fallback models do not bake
  the hierarchical bone bind pose (rigs do); form/shiny selection is a
  token-based resolver over the original geometry/texture names, so a form
  without matching tokens can fall back to the closest original model. Box
  wallpapers are visually previewed in the box-info slot of the PC GUI, not
  rendered as the full box background. The graphical verification workflow
  ran a real Minecraft 1.21.11 client under Xvfb + llvmpipe (run 4, commit
  `918de33`, release `visual-verify`): it joined PokeDuel through PokeVelo,
  accepted the generated 265,992-file pack (SHA-1
  `f37dcb9c6237a52471d93efc934f52f35dbe25e5`) and produced 1280x800
  screenshots showing the 16384x8192 item atlas, the original Poké Ball
  textures in the hotbar/inventory/held view and the `/pokemon creative`
  menu, the assembled textured NPC trainer, and followers of six species on
  a clean sky platform — Inkay, shiny Pikachu (orange shiny texture),
  Garchomp, Bulbasaur, Slowpoke (Galar, pink/yellow texture) and Sealeo —
  sent and recalled with `/cobblemon send`/`recall`. What the screenshots do
  not yet prove: the third-person front screenshots put the camera inside
  or right behind the follower, so those frames are not usable close-ups;
  the Slowpoke (Galar) first-person frame fills the view at very close
  range (whether the cause is the release spot distance or the form's scale
  still needs checking); Pikachu and Inkay are small at the crosshair
  distance; a distant
  wild Lechonk nameplate was visible off the platform; bone animation
  smoothness, particle timing, scales of every form and sounds still need
  further graphical checks.
- Followers use a server-side A* grid controller over a custom terrain
  sampler, not the original Minecraft/Paper `OmniPathNavigation` mob physics.
  They follow the owner (5-block start, 3-block stop, 32-block teleport,
  obstacle/steps/drops/water/lava/flying rules and species speeds) but do not
  reproduce every original Mob collision, knockback, swimming buoyancy,
  navigation jump arc or slab/partial-block height; flying followers use
  controlled path movement rather than the original flight controller. Each
  active follower uses one persistent invisible ArmorStand plus its rig
  displays; recall removes both. Follower/riding/battle interactions
  automatically recall the follower to avoid duplicate entities, and a
  follower is recalled when its Pokémon is fainted or moves out of the party.
  The six-species clean-platform screenshots confirm followers render with
  original textures and assembled rigs (Garchomp, Bulbasaur, Sealeo, shiny
  Pikachu, Galar Slowpoke, Inkay); smoothness of follower motion/animation
  and close-up views of every species/form are still open.
- Wild Pokémon use the same server-side grid controller for autonomous
  movement, wandering, hovering/water movement, obstacle avoidance, resting
  and herd following, not the original Minecraft `OmniPathNavigation`/Mob
  physics. Their `ai` runtime covers the original combat temperament, flee /
  retaliation / melee cooldown, official species hate/target rules, herds,
  sleep/wake conditions, hover heights and `point_to_spawn`, plus shearing,
  `pokemon_eats_grass` (block destruction/grass→dirt and `sheared`
  regrowth), fox berry harvesting, bee flower/hive/saccharine leaves
  pollination, Alpha party level matching and thrown-ball anger memory.
  Hive occupants expire after the original 2400/600-tick timers and update
  honey level, but stored wild Pokémon are not re-created as release
  entities. Hive occupants expire after the original 2400/600-tick timers and
  update honey level, but stored wild Pokémon are not re-created as release
  entities. Wild, owned/pasture and follower movement still uses the
  server-side A* grid controller over Paper marker entities rather than the
  original Minecraft `OmniPathNavigation`/Mob physics and the full set of
  Minecraft brain sensors. The original `behaviours/**` data and `molang/**`
  scripts are now parsed, resolved and executed by `BehaviourBrain` with the
  full Kotlin MoLang runtime (original auto/species configuration scripts,
  onAdd/onRemove/undo, memory queries and built-in `activity_change`/
  `run_script`/`memory_aspect` tasks), while the existing Paper controllers
  still own movement, attacks, eating, harvesting and other world task
  handlers; task names not handled by the generic brain or a host handler are
  recorded in `unknownTasks` instead of silently pretending to run. Pasture
  pickup items come from the executed original scripts with the parsed
  `PickupRules` list as fallback. `currentFullness`, `metabolismCycle`,
  `interactionCooldowns` and `canDropHeldItem` are persisted; pasture wander
  targets stay within 9 blocks of the current position (inside the original
  32-block tether), and pastured non-party Pokémon still do not run the rare
  `move_to_owner` task. Slathered log fluid reversion checks direct water/lava
  neighbours every second rather than fluid amount >3 flow levels, its vanilla
  particles approximate the original custom packet, and dispenser
  slathering/unsathering is not implemented. Original Java model pose
  customizations beyond the implemented Mareep/Wooloo/Dubwool wool visibility
  and named clips are not applied to the converted JSON rig. The graphical
  verification run captured idle spawned followers of six species (including
  shiny Pikachu and Galar Slowpoke) with their original textures and
  assembled rigs; wild/owned/follower animation smoothness, pose changes
  during movement and close-ups of the remaining forms still need further
  graphical client checks.
- Riding mounts are real controlled entities (`Horse`, `OakBoat`,
  `HappyGhast`) that are invisible themselves and show a separate Pokémon
  `ItemDisplay` model; world NPC trainers show a converted original NPC
  model (`trainer`/`sacchi`/`steve`/`alex`) over an invisible ArmorStand
  hitbox, have a name and right-click battle, but still have no NPC dialogue,
  skins beyond those four original models or training UI.
- PC GUI interactions, search and the detailed screen are server-side
  inventories verified through mineflayer's protocol client; the graphical
  Minecraft client check covered the hotbar, inventory screen, held Poké Ball,
  the `/pokemon creative` Poké Ball menu, the NPC trainer and six follower
  models, but not the PC storage GUI, its search/detailed screen or sounds
  (verified as sound packets, not heard). Exact screen-space rendering of
  every converted Pokémon/NPC/block model, scale and animation still needs
  further graphical checks.
- Duels: the Paper side, invitation/accept/decline, two-click selection,
  waiting/countdown screens, protocol payload with both selections and
  target notifications are verified in real Paper smoke; the pure state
  machine, protocol validation, both-selection coordinator routing and a
  real Showdown PvP battle started with both decoded selections are covered
  by unit/integration tests and the Velocity JAR check. A live Velocity
  proxy is not started in CI, though PokeVelo on the live servers runs the
  Velocity plugin with the real routes, `Duel router ready` and listening
  port; the graphical verification client joined PokeVelo and moved to
  PokeDuel with the proxy `/duels` command and accepted the PokeDuel resource
  pack prompt, but a two-player duel transition was not exercised. On a
  Duels server without the Paper plugin,
  the server owner's plugin must listen to `cobblemonpaper:duel` START
  messages. The Duels-server battle start uses exactly the Pokémon each
  player confirmed (the legacy single-selection API still falls back to the
  opponent's first usable party Pokémon).
- Some gimmicks/statuses outside Showdown and some third-party/moded
  evolution contexts are not modelled. Legacy migration reads old
  JSON/SNBT/MongoDB exports and binary NBT (`.dat`/`.nbt`, gzip or raw) party
  stores, PC stores and Pokémon files; world files whose name/path contains
  no player UUID need `migrate file <player>` (or the world migration
  override), and auto-migration on startup runs only when the `migration.*`
  paths are configured.
- The built-in resource pack host uses `com.sun.net.httpserver.HttpServer`
  with no CDN or HTTPS termination; pack generation runs on the background
  executor and the host binds only after the archive is complete. On the live
  PokeLand/PokeDuel servers it is now exposed on the dedicated public
  allocations (`20005`/`20004`, bind `0.0.0.0`, explicit `publicUrl`), and
  external ZIP downloads with matching size/SHA-1 were verified; other
  deployments still need `publicUrl` or a reachable bind/exposed port.
- Legal notices record Cobblemon (MPL-2.0), Showdown (MIT), GraalJS
  (UPL-1.0) and Velocity API (MIT, compileOnly); a final legal review
  before redistribution outside CI is still recommended, and the repository
  remains public until the owner confirms making it private.

## Licensing

See `LICENSE`, `LICENSE-MPL-2.0.txt` and `THIRD_PARTY_NOTICES.md`. Ported files
carrying the MPL header remain MPL-2.0; original project components are
proprietary All Rights Reserved. Cobblemon assets are not committed to this
repository (CI copies the pinned assets into the JAR and generated pack at
build time). The Showdown bundle and GraalJS runtime are not committed to
this repository.
