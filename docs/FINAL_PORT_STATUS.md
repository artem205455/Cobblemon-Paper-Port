# FINAL_PORT_STATUS — Cobblemon Paper Port

## 0. Итог

**СТАТУС: НЕ ЗАВЕРШЕНО.**

Текущее дерево содержит серверный движок с оригинальными видами (1025),
Pokédex-данными, спавн-пулами, тегами, настоящими боями Showdown в GraalJS,
захватом, эволюцией (включая структуры, `has_move_type`,
`property_range`, `attack_defence_ratio` и Wurmple `cocoon_species`),
Pokédex-прогрессом, MySQL-хранилищем (Party/PC, `player_pokedex`,
`player_data` с 30 PC-боксами по 30 слотов), серверными GUI
(Party/PC с боксами, бой, Pokédex), эффектами held item (Everstone,
Soothe Bell, Macho Brace, Power items), разведением, рыбалкой, TMs (334),
ягодами (70), ископаемыми (15), внебоевыми предметами (лекарства, мяты,
витамины, перья, конфеты), NPC-тренерами (4 NPC + 1 preset) с боями по
команде, генерацией собственного resource pack и командами Paper. Всё это
подтверждено зелёным CI (сборка, **95 тестов**, Shadow JAR, а также
smoke-запуск на реальном Paper 1.21.11 с MySQL 8.4, Showdown и
`/pokemon reload`).

Это всё ещё **не полный автономный порт Cobblemon**: нет клиентской
проверки GUI и мира, нет мировых NPC-сущностей и взаимодействия с ними вне
команды, нет riding, кулинарии/сезонностей, блоковых механик (PC, healing
machine, pasture, TM machine), импорта старых NBT/JSON/Mongo, а также
часть условий спавна/эволюции и визуального слоя остаётся неполной.
Репозиторий остаётся публичным.

- GitHub-репозиторий: https://github.com/artem205455/Cobblemon-Paper-Port
- Видимость: публичный; перевод в Private не выполнялся (нужно отдельное
  подтверждение владельца GitHub).
- **CI (зелёный, текущее дерево):**
  https://github.com/artem205455/Cobblemon-Paper-Port/actions/runs/50069591727
  (job `154361283243`, коммит
  `a4f3d58991419411797ae79fc31df7d8aff59633`, 95 тестов, Shadow JAR и
  Paper 1.21.11 runtime smoke test — success).
- Итоговый JAR в CI: `plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar`
  (собран и проверен `scripts/verify-jar.sh`; не загружается как artifact
  и не публикуется в Releases/Packages).
- Обязательные проверки CI: **95 тестов** (engine 72, storage-mysql 12,
  plugin 11), 0 failed/errors/skipped; Shadow JAR проверен, 1025 species
  JSON, dex/dex entry/spawn pool/preset/tag/TM/berry/fossil/poké rod/
  NPC/NPC preset/mechanics индексы, showdown.zip/json, relocated
  Gson/Hikari/MySQL, отсутствие Fabric/Forge/NeoForge/Paper/Bukkit/
  Brigadier/SLF4J; Paper 1.21.11 (build 133) с MySQL 8.4 поднялся,
  плагин загрузил Showdown (936 moves, 314 abilities, 537 held items,
  29 типов, 334 TMs, 70 ягод, 15 ископаемых, 4 NPC-тренера),
  `/pokemon reload` выполнился и сервер штатно остановился.

## 1. Что реализовано и проверено CI

### Gradle и данные

- Многомодульный Gradle: `engine`, `storage-mysql`, `plugin`; Kotlin JVM
  `2.2.20`, JVM target 21, Gradle Wrapper `8.14.3`, Shadow `9.2.2`.
- Paper API `1.21.11-R0.1-SNAPSHOT`; Gson `2.13.2`, HikariCP `6.3.3`,
  MySQL Connector/J `9.2.0`, Testcontainers `1.21.4`, JUnit `5.11.4`.
- GraalVM Polyglot/JS/Truffle/Regex/ICU4J `23.1.2`: `compileOnly` в
  `engine`/`plugin`, runtime поставляется Paper через `libraries` в
  `plugin.yml` и тестовым runtime в `engine`/`plugin`.
- CI получает из `https://gitlab.com/cable-mc/cobblemon.git` на коммите
  `5aba9a9c58f657037e336151589ef5fed2e11421`: `species` (1025),
  `dexes`, `dex_entries`, `spawn_pool_world`, `spawn_detail_presets`,
  `spawning`, `tms` (334), `berries` (70), `fossils` (15), `pokerods` (48),
  `mechanics`, `npcs` (4), `npc_presets` (1), `tags`, `showdown.zip`,
  `showdown.json`. Данные не коммитятся в репозиторий.
- Shadow JAR: Gson/Hikari/MySQL relocated; SLF4J исключён; GraalJS не
  бандлится; проверяются ресурсы и отсутствие Fabric/Forge/NeoForge,
  Paper/Bukkit, Brigadier.

### `engine`

- `Species`, `FormData`, `SpeciesJsonParser`, `SpeciesRegistry` — все 1025
  видов и формы, `evolutions`, `preEvolution`, `evolveTo`, `battleOnly`,
  `dynamaxBlocked`, `aspects`, `drops`, `abilities` с `h:`-скрытыми.
- `loot/DropTable` — оригинальные таблицы дропа видов/форм (amount,
  percentage, quantityRange), бросок дропа с seed и тесты `DropTableTest`.
- `Pokemon`, `PokemonFactory`, `PokemonJsonCodec` — способность, Tera-тип,
  Dynamax/Gmax-поля, `benchedMoves`, счётчики прогресса эволюции,
  побеждённые сигнатуры, числовые `features`, строковые свойства
  (`properties`, включая Wurmple `cocoon_species`), канонический JSON-payload
  и проверка версии/колонок.
- `Moves`, `MoveTemplate`, `MoveSetBuilder`, `Abilities`, `HeldItems`,
  `HeldItemEffects` — загрузка из Showdown (`GameDataLoader`),
  fallback-сборка наборов приёмов, Everstone/Soothe Bell, Macho Brace и
  Power items (удвоение EV yield и +8 EV к стату).
- `breeding/Breeding.kt` — совместимость по egg groups, Ditto, запрет
  undiscovered/двух Ditto, baby-вид по цепочке `preEvolution`, 3 IV
  (5 с Destiny Knot), Power items, Everstone-природа, скрытая способность
  (60%/80%), egg moves и общие level-up/TM-ходы родителей, яйца с
  `steps = eggCycles * 256`; тесты `BreedingTest`.
- `items/GameItemData.kt`, `GameItemEffects.kt` — загрузка оригинальных
  TMs, ягод, ископаемых, поке-родов; эффекты TM (изучение только
  допустимых ходов, bench при полных слотах), ягод (статусы, лечение,
  PP, снижение EV + дружба), лекарств (Potion/Super/Hyper/Max/Full Restore,
  статусы, Heal Powder, Revive/Max Revive/Revival Herb, Energy Root,
  Remedy/Fine/Superb Remedy, Ether/Max Ether/Elixir/Max Elixir), мят,
  витаминов, перьев, моти, конфет; возрождение ископаемых с shiny/alpha
  броском; тесты `GameItemsTest`.
- `fishing/Fishing.kt` — выбор спавна по `positionType = "fishing"`,
  `isFishing = true`, `lureLevel` и условиям `minLureLevel`/
  `maxLureLevel`; тесты в `GameItemsTest`.
- `npc/NpcRegistry.kt` — загрузка оригинальных NPC и NPC-пресетов, парсер
  строк свойств покемонов (`level`, `ability`, `held_item`, `moves`,
  `nature`, `pokeball`, IV/EV, `shiny`, `gender`, `friendship`, `alpha`,
  Tera/Dmax/Gmax и др.), простые и pool-партии с весами,
  `selectableTimes`, `npcLevels`; тесты `NpcTest`.
- `catching/CaptureCalculator` — формула Cobblemon/Gen 9 с бонусами мяча,
  статуса, уровня, сложности, критической ловли и уже пойманного вида.
- `evolution/Evolution.kt`, `EvolutionService` — разбор и применение
  эволюций, требований (уровень, дружба, предмет/удерживаемый предмет,
  время, погода, луна, биом/структура, ходы/типы, способности,
  статы, обмен, прогресс, победа, negate/any/chance, `has_move_type`,
  `property_range`, `attack_defence_ratio`, `cocoon_species` и др.),
  блокировка Everstone, изучение приёмов; структуры проверяются
  адаптером Paper.
- `pokedex/PokedexRegistry`, `Pokedex.kt`, `PokedexJsonCodec` — dex-файлы,
  dex entries, формы/варианты, агрегатные dex (`national`), монотонный
  seen/caught-прогресс и JSON для хранения (включая revision).
- `spawning/SpawnRegistry`, `SpawnModels`, `SpawnSelector` — пулы спавна,
  пресеты, условия/антиусловия, множители веса (оба формата
  `weightMultiplier` и `weightMultipliers`), bucket-веса, выбор спавна;
  обрабатываются `biomes`, `timeRange`, погода, `isPokeSnack`,
  `minSkyLight`/`maxSkyLight`, `minLight`/`maxLight`, Y, глубина,
  `fluid`, `canSeeSky`, `minLureLevel`/`maxLureLevel`, `moonPhase`,
  `isSlimeChunk`, `rodType`, `bait`, `minX`/`maxX`, блоки, структуры,
  измерения; `positionType` grounded/submerged/surface/fishing/seafloor.
  Неинтерпретированные ключи сохраняются и доступны для отчёта; тест
  проверяет отсутствие необработанных ключей в оригинальных пулах.
- `battles/PokemonBattle`, `BattleManager`, `BattleModels`, `BattleNaming`,
  `BattleRewards`, `showdown/GraalShowdownService`,
  `showdown/ShowdownArchive` — настоящие Showdown-бои в GraalJS с
  синхронным чтением `BattleStream` (без Node event loop), очередь
  сообщений, запросы выбора, захват/побег/поражение, награды опытом/EV и
  прогресс эволюции; wild-, PvP- и trainer-бои с AI-актором; ошибка/
  таймаут завершает только бой. В CI реально проверены загрузка данных
  Showdown, wild-бой до победы, захват Master Ball и побег.
- `tags/TagRegistry` — оригинальные теги блоков/предметов/биомов; внешние
  теги (например, `#minecraft:...`) передаются через resolver адаптера.

### `storage-mysql`

- `MysqlConfig`, `Uuids`, `SchemaMigrations` (версии 1–3), HikariCP-пул и
  отдельный executor.
- Таблицы `players`, `pokemon`, `stores`, `store_slots`, `player_pokedex`,
  `player_data`, `schema_migrations`.
- `load`/`save` party+PC+Pokédex+PC-боксов одной транзакцией с
  `SELECT ... FOR UPDATE`, проверкой revision, upsert покемонов и очисткой
  сирот; конфликт версии откатывает всё.
- 12 тестов: сохранение/загрузка, конфликты ревизий, атомарность переноса,
  отклонение устаревшей ревизии Pokédex и PC-боксов, round-trip payload.

### `plugin`

- `CobblemonPaperPlugin`: асинхронная загрузка видов, распаковка Showdown,
  запуск GraalJS, загрузка данных Showdown/предметов/NPC, установка
  `BattleManager`, запуск `GameService`, периодические и финальные
  сохранения, spawner settings, команды и события Paper.
- `GameService`: отслеживание wild-сущностей, wild/PvP/trainer бои, захват
  в бою и мире, выбор приёма/переключения/мяча, forfeit/flee, награды,
  wild drops с выдачей предметов игроку и эволюции после боя, установка
  способности/приёма/held item/feature, торговля слотами Party, контекст
  эволюции (биом, время, луна, погода, advancement, held item, party,
  структуры), проверка биомов/блоков/структур, спавн wild-покемона в
  заданной точке (`spawnWildAt`).
- `GameplayService`: лечение, эволюция, захват по формуле, запись
  seen/caught, прогресс dex, разведение (`breed`) и запуск wild-боя.
- `WildSpawner`: спавн wild-покемонов вокруг игроков по `spawn_pool_world`,
  пресетам и `SpawnSelector`; маркерные ArmorStand-сущности с PDC-payload,
  правый клик — захват мячом или бой.
- `PlayerSessionService`/`PlayerSession`: загрузка/сохранение сессий,
  очередь quit-save, повторное подключение, shutdown с ожиданием
  сохранений, ревизии Pokédex/PC-боксов.
- `PlayerConnectionListener`: отправка настроенного resource pack по tier
  (`auto`/`modern`/`via`/`legacy`; `auto` предпочитает ViaVersion, затем
  modern, затем legacy) при входе игрока; URLs пусты по умолчанию.
- GUI: серверные инвентари Paper для Party/PC (30 боксов × 30 слотов,
  листание боксов, имена/обои, выбор/перенос/обмен, shift-click между
  Party/PC, summary/heal/evolve), боевой GUI (приёмы, переключение,
  Poké Ball, побег, forfeit), Pokédex GUI (список dex, страницы,
  seen/caught по формам).
- Предметы-маркеры Paper: покеболы (`PokeballItems`), яйца с PDC-payload
  и подсчётом шагов при ходьбе (`PokemonEggItems` + `PokemonEggListener`),
  игровые предметы TMs/ягод/лекарств/ископаемых/мят (`GameItemStacks`).
- Команды: `/pokemon` (`/party`), `/pc`, `list`, `info`, `heal`, `evolve`,
  `dex`, `catch`, `battle`, `flee`, `forfeit`, `give`, `reload`; `/battle`
  (GUI/move/switch/catch/forfeit/flee/status), `/pokedex` (GUI/list),
  `/cobblemon` (ability/move/item/feature/evolve/useitem/heal/rename/trade/
  battle/ball/giveball/giveitem/box, а также breed, tm, usegameitem,
  useberry, fossil, fish, trainer, resourcepack, givegameitem).
- `GeneratedResourcePack`: генерация собственного ZIP-пакета из кода
  (16×16 PNG через `BufferedImage`, JSON-модели, `pack.mcmeta`) для всех
  TMs/ягод/ископаемых/родов/лекарств; команда
  `/cobblemon resourcepack` создаёт
  `plugins/Cobblemon/resourcepack/cobblemon-paper-generated.zip` и печатает
  SHA1; оригинальные ассеты Cobblemon не используются; тесты
  `GeneratedResourcePackTest`.
- Команды регистрируются через Paper Brigadier 1.21.11 lifecycle API.
- CI smoke test `scripts/paper-smoke.py` реально запускает Paper 1.21.11
  build 133 с MySQL 8.4 и Shadow JAR, ждёт `Done (`, `Showdown ready:`,
  отправляет `/pokemon reload` в консоль, проверяет `Configuration
  reloaded.` и штатно останавливает сервер.

## 2. Что остаётся незавершённым

- **Клиент/мир**: нет подключённого игрового клиента и реальной проверки
  GUI (Party/PC/бой/Pokédex), кликов, shift-click, спавна/захвата сущностей
  в живом мире; smoke test проверяет только запуск сервера, плагин, MySQL,
  Showdown, загрузку данных и reload.
- **Визуал**: собственный resource pack теперь генерируется кодом и
  проверяется тестами, но команда только создаёт ZIP/SHA1 для
  самостоятельного хостинга; встроенной выдачи/HTTP-хостинга нет, а
  сгенерированные модели не привязаны к custom-model-data предметов Paper.
  Оригинальные модели/текстуры/анимации/крики Cobblemon не включены.
- **NPC**: данные NPC/пресетов и партии загружаются, `/cobblemon trainer`
  запускает trainer-бой; но нет NPC-сущностей в мире, их сохранения,
  диалогов/взаимодействия правым кликом и визуальных моделей NPC.
- **Мир/блоки**: нет блоковых механик PC, healing machine, pasture,
  TM machine и других блоков Cobblemon; нет торговли через NPC-интерфейс
  (есть только `/cobblemon trade` между игроками).
- **Riding**: настройки `ride_settings` не загружаются и riding не
  реализован; wild-сущности — это ArmorStand-маркеры.
- **Кулинария**: сезонности/рецепты campfire pot не реализованы; ягоды
  используются как предметы, но выращивание/мутации/grove-блоки не
  реализованы.
- **Спавн**: `positionType` fishing/seafloor загружаются, fishing-команда
  выбирает fishing-спавны; но WildSpawner всё ещё выбирает только
  surface/submerged/grounded и не строит пещерные Y-кандидаты; `bait`
  условие не задаётся fishing-командой (только проверяется); seafloor
  спавны не выбираются WildSpawner.
- **Эволюция**: структуры добавлены в контекст Paper; часть
  нестандартных/модовых требований и условий (advancement-контексты,
  торговля, некоторые внешние теги) может не покрываться; проверка
  advancement идёт через Paper API.
- **PC GUI**: нет поиска, drag-and-drop и окна детального просмотра;
  обои сохраняются как имя, без визуального рендера.
- **Бои**: GUI/команды ориентированы на singles; doubles-формат движка
  есть, но GUI не проверялся; часть гиммиков/статусов вне Showdown не
  моделируется; trainer-бой запускается командой и использует AI-актора.
- **Импорт старых NBT/JSON/Mongo** и миграции старых данных Cobblemon не
  реализованы.
- **Лицензии**: в `THIRD_PARTY_NOTICES.md` зафиксированы MPL-2.0 для
  Cobblemon и MIT для Showdown, UPL-1.0 для GraalJS; полный юридический
  аудит перед распространением за пределами CI всё равно рекомендуется.
- **Приватность**: репозиторий всё ещё публичный; перевод в Private и
  проверка приватности не выполнены.

## 3. Критерии завершения

- [x] Модули компилируются в реальном CI (run `50069591727`, коммит
      `a4f3d58`).
- [x] Обязательные написанные тесты выполняются и проходят (95 тестов).
- [x] CI успешно завершён (run `50069591727`).
- [x] Shadow JAR собирается и проверяется в CI.
- [x] Нет Fabric/Forge/NeoForge runtime dependencies в JAR.
- [x] Реальные Showdown-бои в GraalJS подтверждены тестами CI.
- [x] Party/PC GUI с 30×30 боксами, боевой GUI и Pokédex GUI реализованы.
- [x] MySQL-хранилище Party/PC/Pokédex/PC-боксов подтверждено тестами.
- [x] Реальный smoke-запуск на Paper 1.21.11 (MySQL 8.4, Shadow JAR,
      Showdown, 334 TMs/70 ягод/15 ископаемых/4 NPC, `/pokemon reload`,
      штатная остановка) подтверждён CI.
- [x] Разведение, TM/ягоды/ископаемые/лекарства, рыбалка, NPC-партии и
      trainer-бои по команде, генерация собственного resource pack,
      структуры в эволюции и расширенные условия спавна подтверждены
      тестами CI.
- [ ] Клиентская проверка GUI и мира в игровом клиенте выполнена.
- [ ] Визуальный/resource-pack слой автоматически выдаётся клиентам и
      привязан к предметам Paper.
- [ ] Реализованы оставшиеся мировые механики (NPC-сущности, riding,
      кулинария, блоковые механики, импорт старых данных).
- [ ] Лицензионный аудит и финальная приватность репозитория выполнены.

**Вывод:** это рабочий серверный порт с движком, настоящими Showdown-боями,
захватом, эволюцией, Pokédex, спавном, MySQL, GUI, разведением, рыбалкой,
предметами, NPC-тренерами по команде, генерацией ресурс-пака и командами,
но он **не завершён** как полноценный автономный Cobblemon Paper Port.
