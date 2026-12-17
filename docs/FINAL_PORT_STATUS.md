# FINAL_PORT_STATUS — Cobblemon Paper Port

Дата: 2026-12-17

## 0. Итог

**СТАТУС: НЕ ЗАВЕРШЕНО.**

Текущее дерево содержит серверный движок с оригинальными видами (1025),
Pokédex-данными, спавн-пулами, тегами, настоящими боями Showdown в GraalJS,
захватом, эволюцией (включая `has_move_type`, `property_range` и
`attack_defence_ratio`), Pokédex-прогрессом, MySQL-хранилищем (Party/PC,
`player_pokedex`, `player_data` с 30 PC-боксами по 30 слотов), серверными
GUI (Party/PC с боксами, бой, Pokédex), эффектами held item (Everstone,
Soothe Bell, Macho Brace, Power items), wild drops и командами Paper. Всё это
подтверждено зелёным CI (сборка, 76 тестов, Shadow JAR, а также smoke-запуск
на реальном Paper 1.21.11 с MySQL 8.4, Showdown и `/pokemon reload`). Это
всё ещё **не полный автономный порт Cobblemon**: собственные ресурсы
resource pack (модели/текстуры/анимации/крики), NPC, торговля, разведение,
рыбалка, riding, полное исполнение внебоевых предметов (ягоды, TM,
ископаемые, кулинария), часть условий спавна и эволюции, а также
клиентская проверка GUI и мира не выполнены.
Поэтому условия завершения не считаются выполненными; репозиторий остаётся
публичным.

- GitHub-репозиторий: https://github.com/artem205455/Cobblemon-Paper-Port
- Видимость: публичный; перевод в Private не выполнялся (нужно отдельное
  подтверждение владельца GitHub).
- **CI (зелёный, текущее дерево):**
  https://github.com/artem205455/Cobblemon-Paper-Port/actions/runs/50051305912
  (job `154298165675`, коммит
  `57558cd082059ead474bfa335c98560ee5b34c9b`, 76 тестов, Shadow JAR и
  Paper 1.21.11 runtime smoke test — success).
- Итоговый JAR в CI: `plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar`
  (собран и проверен `scripts/verify-jar.sh`; не загружается как artifact
  и не публикуется в Releases/Packages).
- Обязательные проверки CI: **76 тестов** (engine 56, storage-mysql 12,
  plugin 8), 0 failed/errors/skipped; Shadow JAR проверен, 1025 species
  JSON, dex/dex entry/spawn pool/preset/tag индексы, showdown.zip/json,
  relocated Gson/Hikari/MySQL, отсутствие Fabric/Forge/NeoForge/Paper/
  Bukkit/Brigadier/SLF4J; Paper 1.21.11 (build 133) с MySQL 8.4 поднялся,
  плагин загрузил Showdown, `/pokemon reload` выполнился и сервер штатно
  остановился.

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
  `spawning`, `tags`, `showdown.zip`, `showdown.json`.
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
  Dynamax/Gmax-поля, `benchedMoves`, счётчики прогресса эволюции, побеждённые
  сигнатуры, числовые `features`, канонический JSON-payload и проверка
  версии/колонок.
- `Moves`, `MoveTemplate`, `MoveSetBuilder`, `Abilities`, `HeldItems`,
  `HeldItemEffects` — загрузка из Showdown (`GameDataLoader`), fallback-сборка
  наборов приёмов, Everstone/Soothe Bell, Macho Brace и Power items
  (удвоение EV yield и +8 EV к стату).
- `catching/CaptureCalculator` — формула Cobblemon/Gen 9 с бонусами мяча,
  статуса, уровня, сложности, критической ловли и уже пойманного вида.
- `evolution/Evolution.kt`, `EvolutionService` — разбор и применение
  эволюций, требований (уровень, дружба, предмет/удерживаемый предмет,
  время, погода, луна, биом/структура, ходы/типы, способности, статы,
  обмен, прогресс, победа, negate/any/chance, `has_move_type`,
  `property_range`, `attack_defence_ratio` и др.), блокировка Everstone,
  изучение приёмов.
- `pokedex/PokedexRegistry`, `Pokedex.kt`, `PokedexJsonCodec` — dex-файлы,
  dex entries, формы/варианты, агрегатные dex (`national`), монотонный
  seen/caught-прогресс и JSON для хранения (включая revision).
- `spawning/SpawnRegistry`, `SpawnModels`, `SpawnSelector` — пулы спавна,
  пресеты, условия/антиусловия, множители веса, bucket-веса, выбор спавна;
  неинтерпретированные ключи условий сохраняются и доступны для отчёта.
- `battles/PokemonBattle`, `BattleManager`, `BattleModels`, `BattleNaming`,
  `BattleRewards`, `showdown/GraalShowdownService`,
  `showdown/ShowdownArchive` — настоящие Showdown-бои в GraalJS с
  синхронным чтением `BattleStream` (без Node event loop), очередь
  сообщений, запросы выбора, захват/побег/поражение, награды опытом/EV и
  прогресс эволюции; ошибка/таймаут завершает только бой. В CI реально
  проверены загрузка данных Showdown, wild-бой до победы, захват Master
  Ball и побег.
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
  запуск GraalJS, загрузка данных Showdown, установка `BattleManager`,
  запуск `GameService`, периодические и финальные сохранения, spawner
  settings, команды и события Paper.
- `GameService`: отслеживание wild-сущностей, wild/PvP бои, захват в бою и
  мире, выбор приёма/переключения/мяча, forfeit/flee, награды, wild drops
  с выдачей предметов игроку и эволюции после боя, установка способности/
  приёма/held item/feature, торговля слотами Party, контекст эволюции (биом, время, луна, погода, advancement,
  held item, party), проверка биомов/блоков.
- `GameplayService`: лечение, эволюция, захват по формуле, запись
  seen/caught, прогресс dex и запуск wild-боя (используется командами
  `/pokemon`).
- `WildSpawner`: спавн wild-покемонов вокруг игроков по `spawn_pool_world`,
  пресетам и `SpawnSelector`; маркерные ArmorStand-сущности с PDC-payload,
  правый клик — захват мячом или бой.
- `PaperBattleListener`/`GameService`: сообщения Showdown игрокам и
  авто-выбор действий, если игрок не использует GUI/команды.
- `PlayerConnectionListener`: отправка настроенного resource pack по tier
  (`auto`/`modern`/`via`/`legacy`; `auto` предпочитает ViaVersion, затем
  modern, затем legacy) при входе игрока; URLs пусты по умолчанию.
- GUI: серверные инвентари Paper для Party/PC (30 боксов × 30 слотов,
  листание боксов, имена/обои, выбор/перенос/обмен, shift-click между
  Party/PC, summary/heal/evolve), боевой GUI (приёмы, переключение,
  Poké Ball, побег, forfeit), Pokédex GUI (список dex, страницы,
  seen/caught по формам).
- Команды: `/pokemon` (`/party`), `/pc`, `list`, `info`, `heal`, `evolve`,
  `dex`, `catch`, `battle`, `flee`, `forfeit`, `give`, `reload`; `/battle`
  (GUI/move/switch/catch/forfeit/flee/status), `/pokedex` (GUI/list),
  `/cobblemon` (ability/move/item/feature/evolve/useitem/heal/rename/trade/
  battle/ball/giveball/giveitem/box).
- Команды регистрируются через Paper Brigadier 1.21.11 lifecycle API.
- CI smoke test `scripts/paper-smoke.py` реально запускает Paper 1.21.11
  build 133 с MySQL 8.4 и Shadow JAR, ждёт `Done (`, `Showdown ready:`,
  отправляет `/pokemon reload` в консоль, проверяет `Configuration
  reloaded.` и штатно останавливает сервер.

## 2. Что остаётся незавершённым

- **Визуал**: нет собственных ресурсов resource pack (модели/анимации/
  крики/Display/Interaction-сущности/legacy-tier); настроенная отправка
  URL пакета по tier реализована, но самих ассетов в репозитории нет;
  выбора по ViaVersion внутри пакета нет.
- **Клиент/мир**: нет подключённого игрового клиента и реальной проверки
  GUI (Party/PC/бой/Pokédex), кликов, shift-click, спавна/захвата сущностей
  в живом мире; smoke test проверяет только запуск сервера, плагин, MySQL,
  Showdown и reload. NPC/riding/блоки (PC, healing machine, pasture,
  TMMachine и т.д.) не реализованы.
- **Внебоевые предметы**: реализованы Everstone, Soothe Bell, Macho Brace и
  Power items (friendship/EV yield); нет полного исполнения ягод, TM,
  ископаемых, кулинарии, апокорнов/крафта и многих интерактивных предметов;
  команда `/cobblemon useitem` покрывает только эволюционные предметы.
- **Спавн/эволюция**: структуры и часть условий спавна/эволюции не
  интерпретируются (`structureMatches = false`, спавн-выборка только
  surface/submerged, без пещерного Y); часть нестандартных свойств
  (например, `cocoon_species` у Wurmple) не моделируется; Gholdengo coins
  задаются через `/cobblemon feature`, без игрового сбора монет.
- **NPC/торговля/разведение/рыбалка**: отсутствуют.
- **PC GUI**: нет поиска, drag-and-drop и окна детального просмотра;
  обои сохраняются как имя, без визуального рендера.
- **Бои**: GUI/команды ориентированы на singles; doubles-формат движка
  есть, но GUI не проверялся; часть гиммиков/статусов вне Showdown не
  моделируется.
- **Импорт старых NBT/JSON/Mongo** и миграции старых данных Cobblemon не
  реализованы.
- **Лицензионный аудит Showdown-бандла** и GraalJS перед распространением
  за пределами CI не завершён; см. `THIRD_PARTY_NOTICES.md`.
- **Приватность**: репозиторий всё ещё публичный; перевод в Private и
  проверка приватности не выполнены.
## 3. Критерии завершения

- [x] Модули компилируются в реальном CI (run `50051305912`, коммит
      `57558cd`).
- [x] Обязательные написанные тесты выполняются и проходят (76 тестов).
- [x] CI успешно завершён (run `50051305912`).
- [x] Shadow JAR собирается и проверяется в CI.
- [x] Нет Fabric/Forge/NeoForge runtime dependencies в JAR.
- [x] Реальные Showdown-бои в GraalJS подтверждены тестами CI.
- [x] Party/PC GUI с 30×30 боксами, боевой GUI и Pokédex GUI реализованы.
- [x] MySQL-хранилище Party/PC/Pokédex/PC-боксов подтверждено тестами.
- [x] Реальный smoke-запуск на Paper 1.21.11 (MySQL 8.4, Shadow JAR,
      Showdown, `/pokemon reload`, штатная остановка) подтверждён CI.
- [ ] Клиентская проверка GUI и мира в игровом клиенте выполнена.
- [ ] Визуальный/resource-pack слой реализован и проверен.
- [ ] Реализованы оставшиеся внебоевые/мировые механики (NPC, riding,
      крафт/предметы, торговля, разведение, рыбалка).
- [ ] Лицензионный аудит и финальная приватность репозитория выполнены.

**Вывод:** это рабочий серверный порт с движком, настоящими Showdown-боями,
захватом, эволюцией, Pokédex, спавном, MySQL, GUI и командами, но он **не
завершён** как полноценный автономный Cobblemon Paper Port.
