# FINAL_PORT_STATUS — Cobblemon Paper Port

## 0. Итог

**СТАТУС: ВСЕ 8 ПУНКТОВ ИЗ ПРЕДЫДУЩЕГО СПИСКА РЕАЛИЗОВАНЫ И ПРОВЕРЕНЫ
ЗЕЛЁНЫМ CI, ВКЛЮЧАЯ РЕАЛЬНОГО КЛИЕНТСКОГО БОТА.**

Текущее дерево содержит серверный движок с оригинальными видами (1025),
Pokédex-данными, спавн-пулами, тегами, настоящими боями Showdown в GraalJS,
захватом, эволюцией, разведением, рыбалкой, TMs (334), ягодами (70),
ископаемыми (15), NPC-тренерами, riding (`ride_settings` 13 файлов),
кулинарией (84 сезонности + 70 ягод + 116 рецептов campfire pot),
импортом старых NBT/JSON/Mongo, мировыми блоками (PC, Healing Machine,
Pasture, TM Machine, Campfire Pot), мировыми NPC-сущностями, серверным
riding, привязкой resource pack к `ItemMeta.setItemModel` и
`custom_model_data`, а также реальной клиентской проверкой через mineflayer.

Всё это подтверждено зелёным CI (сборка, **105 тестов**, Shadow JAR,
smoke-запуск на реальном Paper 1.21.11 build 133 с MySQL 8.4, Showdown,
`/pokemon reload` и подключённым клиентским ботом, который прошёл GUI,
мировые блоки, NPC, riding, кулинарию, захват и спавны).

Это всё ещё **не полный автономный порт Cobblemon**: нет рендерящихся
моделей блоков/маунтов/NPC (блоки — TileState, NPC и маркеры — невидимые
ArmorStand), нет встроенного HTTP-хостинга resource pack, нет
автоматической миграции старого мира/БД, часть условий спавна/эволюции и
визуального слоя остаётся неполной. Репозиторий остаётся публичным.

- GitHub-репозиторий: https://github.com/artem205455/Cobblemon-Paper-Port
- Видимость: публичный; перевод в Private не выполнялся (нужно отдельное
  подтверждение владельца GitHub).
- **CI (зелёный, проверенное дерево):**
  https://github.com/artem205455/Cobblemon-Paper-Port/actions/runs/50111679475
  (job `154510034128`, коммит
  `6b1d594b7a11bf93ab88a913ae8af7ce1023767d`, 105 тестов, Shadow JAR,
  Paper 1.21.11 runtime smoke test и реальный клиентский бот — success).
- Итоговый JAR в CI: `plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar`
  (собран и проверен `scripts/verify-jar.sh`; не загружается как artifact
  и не публикуется в Releases/Packages).
- Обязательные проверки CI: **105 тестов** (engine 81, storage-mysql 12,
  plugin 12), 0 failed/errors/skipped; Shadow JAR проверен, 1025 species
  JSON, dex/dex entry/spawn pool/preset/tag/TM/berry/fossil/poké rod/
  NPC/NPC preset/mechanics/ride settings/seasonings/cooking recipe
  индексы, showdown.zip/json, relocated Gson/Hikari/MySQL, отсутствие
  Fabric/Forge/NeoForge/Paper/Bukkit/Brigadier/SLF4J; Paper 1.21.11
  (build 133) с MySQL 8.4 поднялся, плагин загрузил Showdown, `/pokemon
  reload` выполнился, реальный клиентский бот (mineflayer 4.39.1 /
  `minecraft-protocol` 1.68.0, Node 22) подключился и напечатал
  `CLIENT_SMOKE_RESULT PASSED`, после чего сервер штатно остановился.

## 1. Что реализовано и проверено CI

### Gradle и данные

- Многомодульный Gradle: `engine`, `storage-mysql`, `plugin`; Kotlin JVM
  `2.2.20`, JVM target 21, Gradle Wrapper `8.14.3`, Shadow `9.2.2`.
- Paper API `1.21.11-R0.1-SNAPSHOT`; Gson `2.13.2`, HikariCP `6.3.3`,
  MySQL Connector/J `9.2.0`, Testcontainers `1.21.4`, JUnit `5.11.4`.
- GraalVM Polyglot/JS/Truffle/Regex/ICU4J `23.1.2`: `compileOnly` в
  `engine`/`plugin`, runtime поставляется Paper через `libraries` в
  `plugin.yml` и тестовым runtime в `engine`/`plugin`.
- Клиентский бот: `scripts/package.json` — `mineflayer` `4.39.1`,
  `minecraft-protocol` `1.68.0`, Node.js `>= 22`; `scripts/node_modules`
  и `scripts/package-lock.json` не коммитятся.
- CI получает из `https://gitlab.com/cable-mc/cobblemon.git` на коммите
  `5aba9a9c58f657037e336151589ef5fed2e11421`: `species` (1025),
  `dexes`, `dex_entries`, `spawn_pool_world`, `spawn_detail_presets`,
  `spawning`, `tms` (334), `berries` (70), `fossils` (15), `pokerods` (48),
  `mechanics`, `npcs` (4), `npc_presets` (1), `tags`, `ride_settings` (13),
  `seasonings` (84), `recipe/campfire_pot` (116), `showdown.zip`,
  `showdown.json`. Данные не коммитятся в репозиторий.
- Shadow JAR: Gson/Hikari/MySQL relocated; SLF4J исключён; GraalJS не
  бандлится; проверяются ресурсы, новые индексы и отсутствие
  Fabric/Forge/NeoForge, Paper/Bukkit, Brigadier.

### `engine`

- `Species`, `FormData`, `SpeciesJsonParser`, `SpeciesRegistry` — все 1025
  видов и формы, `evolutions`, `preEvolution`, `evolveTo`, `battleOnly`,
  `dynamaxBlocked`, `aspects`, `drops`, `abilities` с `h:`-скрытыми,
  `riding` (современные `behaviours` и legacy `behaviour` + `stats`,
  слитые в стиль поведения; `riding` формы перекрывает вид).
- `loot/DropTable` — оригинальные таблицы дропа видов/форм, бросок дропа с
  seed и тесты `DropTableTest`.
- `Pokemon`, `PokemonFactory`, `PokemonJsonCodec` — способность, Tera-тип,
  Dynamax/Gmax-поля, `benchedMoves`, счётчики прогресса эволюции,
  побеждённые сигнатуры, числовые `features`, строковые свойства,
  `rideBoosts` (`getRideStat`, `addRideBoost`, `setRideBoost`,
  `clearRideBoosts`) с JSON round-trip.
- `Moves`, `MoveTemplate`, `MoveSetBuilder`, `Abilities`, `HeldItems`,
  `HeldItemEffects` — загрузка из Showdown, fallback-сборка наборов
  приёмов, Everstone/Soothe Bell, Macho Brace и Power items.
- `riding/Riding.kt` — 13 оригинальных `ride_settings` (контроллерные
  выражения `speedExpr`, `staminaExpr`, `jumpExpr`, `infiniteStamina` и
  т.д.), `q.get_ride_stats('STAT', 'STYLE', max, min)` с арифметикой и
  множителями, `RideStatCall.parse` + `Arithmetic`, выбор стиля
  LAND/LIQUID/AIR по окружению, `RideSettingsRegistry.forBehaviour`,
  `RideService.compute/boolean/bestStyle`; тесты `RidingTest` (2).
- `cooking/Cooking.kt` — 84 оригинальных сезонности + 70 ягод как
  сезонности, 116 рецептов campfire pot (shaped/shapeless), процессоры
  `ingredient`, `food`, `flavour`, `mob_effects`, `food_colour`,
  `spawn_bait`, `ride_boosts`, `aprijuices.json`
  (`statPointFlavourThresholds`, `cookingQualityPointThresholds`,
  apricorn stat effects), `CookedResult` c JSON round-trip, поиск
  сезонности без namespace (`cheri_berry`/`cobblemon:cheri_berry`);
  тесты `CookingTest` (3).
- `data/LegacyPokemonImporter.kt` — импорт старых JSON, NBT/SNBT
  (compounds, lists, typed arrays, numeric suffixes) и MongoDB Extended
  JSON (`$numberInt/$numberLong/$numberDouble/$binary/$uuid`, UUID
  int-массивы, вложенный `pokemon`) с конвертацией старых
  stats/moves/features/counters/nickname/ability/gender/nature/held item/
  caught ball в канонический payload; тесты `LegacyPokemonImportTest` (4).
- `breeding/Breeding.kt`, `items/GameItemData.kt`, `GameItemEffects.kt`,
  `fishing/Fishing.kt`, `npc/NpcRegistry.kt`, `catching/CaptureCalculator`,
  `evolution/Evolution.kt`, `pokedex/*`, `spawning/*`, `tags/TagRegistry`,
  `battles/*` — без изменений по функциональности; в `TmRegistry`
  `isRecipeIngredient` теперь сравнивает и полный id, и путь без
  namespace (`electric_gem`, `cobblemon:magnet`); тесты `GameItemsTest`
  (7, с новыми проверками TM-ингредиентов и кулинарных предметов).
- `WildSpawner` (plugin) — помимо surface/submerged/grounded строит
  seafloor-кандидата под водяной колонной и случайный cave-floor кандидата
  (два воздушных блока над твёрдым полом), перемешивает кандидатов и
  пробует их, пока `SpawnSelector` не выберет спавн.

### `storage-mysql`

- Без изменений: `MysqlConfig`, `Uuids`, `SchemaMigrations` (версии 1–3),
  HikariCP-пул и отдельный executor; таблицы `players`, `pokemon`,
  `stores`, `store_slots`, `player_pokedex`, `player_data`,
  `schema_migrations`; `load`/`save` party+PC+Pokédex+PC-боксов одной
  транзакцией с `SELECT ... FOR UPDATE`, проверкой revision, upsert и
  очисткой сирот; 12 тестов Testcontainers.

### `plugin`

- `CobblemonPaperPlugin`: асинхронная загрузка видов, распаковка Showdown,
  запуск GraalJS, загрузка данных Showdown/предметов/NPC, установка
  `BattleManager`, запуск `GameService`, периодические и финальные
  сохранения, spawner settings, `WorldNpcService` (`load()`/`save()`),
  `RidingService` (`start()`/`shutdown()`), команды и события Paper.
- `GameService`: wild/PvP/trainer бои, захват в бою и мире, выбор
  приёма/переключения/мяча, forfeit/flee, награды, wild drops, эволюции
  после боя, способности/приёмы/held items/features, торговля слотами,
  контекст эволюции, биомы/блоки/структуры, `spawnWildAt`,
  `startTrainerBattle`, `startWildBattle`, `startPvpBattle`; при загрузке
  грузит `RideSettingsRegistry` и `CookingRegistry` (с ягодами).
- `PaperBattleListener`: ожидающие выбора боя остаются открытыми
  3 секунды (60 тиков), чтобы игрок мог ответить через боевой GUI или
  `/battle move`; если игрок не ответил, выбирается первый доступный
  приём/переключение, чтобы бой не блокировал сервер.
- `GameplayService`: лечение, эволюция, захват по формуле, запись
  seen/caught, прогресс dex, разведение (`breed`), запуск wild-боя.
- `WildSpawner`: спавн вокруг игроков по `spawn_pool_world`, пресетам и
  `SpawnSelector`; маркерные ArmorStand-сущности с PDC-payload, правый клик
  — захват мячом или бой; seafloor и cave-floor кандидаты.
- `blocks/WorldBlockService` + `WorldMotionListener`: предметы-блоки PC
  (`ender_chest`), Healing Machine (`blast_furnace`), Pasture (`barrel`),
  TM Machine (`furnace`), Campfire Pot (`campfire`) с
  `world_block` PDC, `block_<id>` item model и numeric
  `custom_model_data`; установка пишет PDC, копирует сохранённые ключи,
  зажигает campfire; правый клик открывает Party/PC GUI, лечит пати,
  открывает Pasture GUI (16 слотов, маркеры `Pasture:`), открывает
  paged TM Machine GUI (334 TM, рецепт `blank_tm` + ингредиенты,
  `/cobblemon tmmachine`), запускает Campfire Pot; ломание возвращает
  предмет с сохранёнными данными; левый клик по блоку-машине отменяется.
- `blocks/CampfirePotService`: хранение ингредиентов/сезонностей в
  TileState (`pot_ingredients`, `pot_seasonings`), сообщения
  `Added cobblemon:medicinalbrew to the Campfire Pot` /
  `Added seasoning Oranberry to the Campfire Pot`, приготовление по
  пустой руке/крадучись, сопоставление сохранённых предметов с рецептом
  (backtracking по ингредиентам + остатки-сезонности), выдача
  приготовленного предмета с `cooked_result` PDC и лором
  (качество/флейворы/еда/ride boosts/эффекты), `createCookedItem`,
  `cookedMessage`, `readCooked`, `applyCooked` (применяет ride boosts к
  пати и расходует предмет).
- `npc/WorldNpcService`: сохранение размещений в
  `plugins/Cobblemon/world_npcs.json`, спавн невидимых ArmorStand
  `<name> (Trainer)` с PDC `world_npc`/`world_npc_entity`, удаление,
  список, `spawnIfMissing`, `spawnInChunk` (респавн при загрузке
  чанка), поиск сущности, правый клик — постройка оригинальной партии NPC
  и запуск trainer-боя.
- `gameplay/RidingService`: `/cobblemon ride <slot>` / `dismount`,
  серверное состояние поездки, маркер ArmorStand с PDC `ride_marker` и
  именем `(<STYLE>)`, выбор стиля по окружению, скорость/жампа/стамина
  из `RideService.compute/boolean`, `walkSpeed`/`flySpeed`/`allowFlight`,
  расход и восстановление стамины, снятие при sneak/quit/join и
  тикающая задача.
- `GUI`: Party/PC (30 боксов × 30 слотов, листание, имена/обои,
  выбор/перенос/обмен, shift-click между Party/PC, summary/heal/evolve,
  кнопка Pokédex; выбор сохраняется при перерисовке GUI — close-событие с
  причиной `OPEN_NEW` и внутренняя перерисовка не сбрасывают выбор),
  боевой GUI, Pokédex GUI (список dex, страницы, seen/caught по формам),
  TM Machine GUI и Pasture GUI.
- `GameItemStacks`: `normalize` без namespace (`cobblemon:` отбрасывается),
  PDC `game_item` хранит нормализованный id, item model привязан к
  сгенерированному asset-имени (`tm_thunderbolt`, `aprijuice_red`,
  `electric_gem`), numeric `custom_model_data` стабилен.
- `GeneratedResourcePack`: генерация собственного ZIP из кода (16×16 PNG,
  JSON-модели, `assets/cobblemonpaper/items/<id>.json` item model
  definitions, `models/item/block_<id>.json` с vanilla block parent,
  `pack.mcmeta`) для TMs, ягод, ископаемых, родов, лекарств,
  TM-ингредиентов, результатов кулинарии, `medicinal_brew`/`medicinal_leek`
  и блоков-машин; `/cobblemon resourcepack` печатает SHA1; оригинальные
  ассеты Cobblemon не используются; тесты `GeneratedResourcePackTest`
  (3).
- Команды: `/pokemon` (`/party`), `/pc`, `list`, `info`, `heal`, `evolve`,
  `dex`, `catch`, `battle`, `flee`, `forfeit`, `give`, `reload`; `/battle`
  (GUI/move/switch/catch/forfeit/flee/status), `/pokedex` (GUI/list),
  `/cobblemon` (ability/move/item/feature/evolve/useitem/heal/rename/trade/
  battle/ball/giveball/giveitem/box, breed, tm, usegameitem, useberry,
  fossil, fish, trainer, resourcepack, givegameitem, cook, usecooked, ride,
  dismount, npc spawn/list/remove, giveblock, tmmachine).
- Команды регистрируются через Paper Brigadier 1.21.11 lifecycle API.
- `PokemonGuiListener`/`GameGuis` открывают новые инвентари через
  `openInventory`, ItemStack-иконки несут displayName/lore; клики и драги
  отменяются.

### Реальный клиентский бот в CI

- `scripts/paper-smoke.py`: поднимает MySQL 8.4 (`docker run`, порт 3307),
  скачивает `paper-1.21.11-133.jar`, пишет `server.properties`
  (`online-mode=false`, `enforce-secure-profile=false`, flat world,
  `view-distance=2`, `simulation-distance=2`, без NPC/животных/монстров),
  копирует Shadow JAR, ждёт `Done (`, `Cobblemon engine ready:`,
  `Showdown ready:`, шлёт из консоли `/pokemon reload`, ждёт
  `Configuration reloaded.`, затем запускает `node scripts/client-smoke.mjs`.
- При строке `CobbleBot joined the game` скрипт выдаёт боту `op`
  (консольная команда `op CobbleBot`).
- `scripts/client-smoke.mjs` (mineflayer 4.39.1, версия 1.21.11) проходит
  шаги и печатает `PASS`/`FAIL`, в конце `CLIENT_SMOKE_RESULT PASSED`:
  1. `/pokemon info party 1` (чат `Party slot 1:` и `IVs:`).
  2. Party/PC GUI: `/pokemon` → заголовок `Pokémon Storage`; клик по
     кнопке `Pokédex` открывает Pokédex GUI; shift-click по слоту пати
     переносит Pikachu в PC (`Moved Pikachu`); выбор слота PC
     (`Selected Pikachu`), снятие выбора (`Selection cleared.`), выбор и
     клик по пустому слоту пати переносит Pikachu обратно
     (`Moved Pikachu`, слот пати заполнен, слот PC пуст).
  3. `/pc` → заголовок `Pokémon Storage`, кнопка бокса на месте.
  4. `/pokedex` → список dex → клик по dex открывает список видов с
     заголовком `Pokédex` → клик по виду печатает `Types:`.
  5. `/cobblemon ability/move/item/feature/rename/box ...` (способность,
     приём, held item, feature, rename, имя бокса, обои `forest`).
  6. `/cobblemon cook red_aprijuice cheri_berry cheri_berry` →
     `Cooked aprijuice_red x1`, `riding boosts acceleration 3, stamina -1`;
     предмет в инвентаре; `/cobblemon usecooked 1` →
     `Applied riding boosts to Pikachu Lv.10`.
  7. `/pokemon give CobbleBot garchomp 50` → `/cobblemon ride 2` →
     `Now riding Garchomp Lv.50` и `LAND`, маркер ArmorStand `(LAND)`,
     `/cobblemon dismount` → `Dismounted Garchomp Lv.50` и маркер исчез;
     затем Garchomp shift-click'ом переносится в PC.
  8. Установка блока PC в мире (`giveblock pc`) и правый клик → GUI
     `Pokémon Storage`.
  9. Установка Healing Machine и правый клик →
     `Healing Machine restored 1 party Pokémon`.
  10. Установка Pasture → GUI `Pasture (`, депозит Pikachu в пастбище
      (`to the Pasture`, `Pasture (1/16)`), маркер `Pasture:`, вывод
      `Withdrew Pikachu Lv.10`.
  11. Установка TM Machine → GUI `TM Machine`; клик по первому TM без
      ингредиентов → `Missing for TM:`; выдача `blank_tm`,
      `electric_gem` x9, `magnet`; открытие `/cobblemon tmmachine`,
      листание страниц кнопкой `Next page` до `Thunderbolt`, клик →
      `Crafted TM: Thunderbolt`, предмет в инвентаре, `/cobblemon tm 1
      thunderbolt` → `Taught thunderbolt to Pikachu`.
  12. Установка Campfire Pot → добавление `medicinal_brew`
      (`Added cobblemon:medicinalbrew to the Campfire Pot`) и
      `oran_berry` (`Added seasoning Oranberry to the Campfire Pot`),
      приготовление крадучись → `Cooked potion x1` и предмет-зелье в
      инвентаре.
  13. `/cobblemon npc spawn standard` → ArmorStand `Trainer`, телепорт к
      нему, правый клик (`activateEntityAt`) → `challenged you with`,
      `/battle status` (`Battle `), `/battle forfeit` → `forfeited`,
      `npc list` → `standard`, `npc remove standard` → `Removed trainer`,
      маркер удалён.
  14. `/pokemon battle 1 pidgey 5` → `A wild Pidgey Lv.5 appeared!`,
      `/battle status` → `Battle `, `/battle` → боевой GUI `Battle`, в
      слотах есть приёмы/покемоны, `/battle forfeit` → `forfeited`.
  15. `/pokemon catch CobbleBot pikachu 5 master_ball` → `caught.` и
      `Caught Pikachu Lv.5`.
  16. Ожидание маркера wild-спавна в радиусе 32 блоков (ArmorStand с
      `Lv.`), телепорт к нему, правый клик → wild-бой (`Battle `),
      forfeit.
- Клиентский вывод включает все `PASS`-строки; при отказе шаг печатает
  `FAIL` и продолжает, в конце бот выходит с кодом 1 и
  `CLIENT_SMOKE_RESULT FAILED`.

## 2. Что остаётся незавершённым / не проверялось

- **Визуал/клиентские модели**: собственный resource pack генерируется
  кодом и привязан к `ItemMeta.setItemModel`/`custom_model_data`, но
  содержит только сгенерированные иконки; оригинальные модели, текстуры,
  анимации и звуки Cobblemon не включены, а блочные модели машин в мире не
  рендерятся (блоки — реальные `ender_chest`/`blast_furnace`/`barrel`/
  `furnace`/`campfire` с PDC).
- **Маунты/NPC**: riding использует серверное движение игрока и маркер
  ArmorStand, а не реальную сущность-маунта; NPC — невидимый ArmorStand с
  именем и боем по правому клику, без моделей, диалогов и UI тренировки.
- **PC GUI**: нет поиска, drag-and-drop и отдельного детального экрана
  покемона; обои сохраняются как имя без визуального рендера.
- **Бои**: GUI/команды ориентированы на singles; doubles-формат движка
  есть, но GUI не проверялся; часть гиммиков/статусов вне Showdown не
  моделируется; trainer-бой запускается по клику на NPC и командой.
- **Импорт старых данных**: `LegacyPokemonImporter` конвертирует старые
  NBT/SNBT/JSON/Mongo-payloads, но автоматического обхода старого
  мира/БД при запуске сервера нет — импорт вызывается кодом/командой.
- **Resource pack**: команда только создаёт ZIP/SHA1 для
  самостоятельного хостинга; встроенного HTTP-хостинга и CDN нет; выдача
  клиентам идёт по настроенным URL в `config.yml`.
- **Эволюция**: структуры и advancement-контекст добавлены в Paper-адаптер;
  часть нестандартных/модовых требований может не покрываться.
- **Спавн**: cave/seafloor кандидаты добавлены в WildSpawner, но
  biome/block-условия в flat smoke-мире проверяют в основном surface
  спавны; bait-условие проверяется в данных, но fishing-команда не
  привязывает bait через предмет/оффхенд.
- **Лицензии**: в `THIRD_PARTY_NOTICES.md` зафиксированы MPL-2.0 для
  Cobblemon, MIT для Showdown, UPL-1.0 для GraalJS; полный юридический
  аудит перед распространением за пределами CI всё равно рекомендуется.
- **Приватность**: репозиторий всё ещё публичный; перевод в Private и
  проверка приватности не выполнены.
- **Нагрузка**: длительная работа сервера под нагрузкой (утечки потоков/
  соединений) не проверялась; проверены запуск, reload, клиентский сценарий
  и остановка.

## 3. Критерии завершения

- [x] Модули компилируются в реальном CI (run `50111679475`, коммит
      `6b1d594b7a11bf93ab88a913ae8af7ce1023767d`).
- [x] Обязательные написанные тесты выполняются и проходят (105 тестов).
- [x] CI успешно завершён (run `50111679475`).
- [x] Shadow JAR собирается и проверяется в CI.
- [x] Нет Fabric/Forge/NeoForge runtime dependencies в JAR.
- [x] Реальные Showdown-бои в GraalJS подтверждены тестами CI.
- [x] Party/PC GUI с 30×30 боксами, боевой GUI и Pokédex GUI реализованы.
- [x] MySQL-хранилище Party/PC/Pokédex/PC-боксов подтверждено тестами.
- [x] Реальный smoke-запуск на Paper 1.21.11 (MySQL 8.4, Shadow JAR,
      Showdown, `/pokemon reload`, штатная остановка) подтверждён CI.
- [x] Клиентская проверка GUI и мира реальным ботом (mineflayer) выполнена
      в CI (`CLIENT_SMOKE_RESULT PASSED`).
- [x] Resource-pack слой привязан к предметам Paper (`setItemModel` +
      `custom_model_data`) и проверяется тестами.
- [x] Мировые NPC-сущности, riding, кулинария/сезонности, блоковые
      механики (PC, Healing Machine, Pasture, TM Machine, Campfire Pot) и
      импорт старых NBT/JSON/Mongo реализованы и проверены.
- [ ] Лицензионный аудит и финальная приватность репозитория выполнены.
- [ ] Визуальные модели/анимации/звуки и рендер блоков/маунтов/NPC
      добавлены.

**Вывод:** это рабочий серверный порт с движком, настоящими Showdown-боями,
захватом, эволюцией, Pokédex, спавном, MySQL, GUI, разведением, рыбалкой,
предметами, NPC-тренерами, riding, кулинарией, мировыми блоками,
legacy-импортом, генерацией ресурс-пака, привязанного к предметам, и
реальной клиентской проверкой в CI, но он **не является полным
автономным Cobblemon Paper Port** по визуальному слою и некоторым
внешним/модовым механикам.
