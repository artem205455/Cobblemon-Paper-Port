# FINAL_PORT_STATUS — Cobblemon Paper Port

Дата: 2026-12-17

## 0. Итог

**СТАТУС: НЕ ЗАВЕРШЕНО.**

Текущее дерево содержит рабочий серверный движок с оригинальными видами,
Pokédex-данными, спавн-пулами, тегами и боевым runtime Showdown в GraalJS,
а также захват, эволюцию, Pokédex-прогресс, MySQL-хранилище (включая
`player_pokedex`) и команды Paper. Это всё ещё **не полный автономный порт
Cobblemon**: визуальный слой/resource pack, PC-боксы, полноценные GUI
Pokédex/детального просмотра/интерактивного боя, часть внебоевых механик
(блоки, NPC, riding, кулинария, ископаемые) и реальная проверка запуска на
Paper 1.21.11 в CI ещё не выполнены. Поэтому условия завершения не
считаются выполненными; репозиторий остаётся публичным.

- GitHub-репозиторий: https://github.com/artem205455/Cobblemon-Paper-Port
- Видимость: публичный до фактического завершения порта и отдельной
  финальной проверки; перевод в Private не выполнялся.
- Последний подтверждённо успешный CI (предыдущее состояние движка):
  job `154209570926`, коммит `8245c9c`, 64 теста engine/storage/plugin +
  Shadow JAR.
- Текущее состояние (Showdown/эволюция/Pokédex/плагин) требует просмотра
  результата последнего CI-запуска после коммита `32173f5`; не считать
  текущую сборку проверенной до его успешного завершения.

## 1. Что реализовано в текущем дереве

### Gradle и данные

- Многомодульный Gradle: `engine`, `storage-mysql`, `plugin`; Kotlin JVM
  `2.2.20`, JVM target 21, Gradle Wrapper `8.14.3`, Shadow `9.2.2`.
- Paper API `1.21.11-R0.1-SNAPSHOT`; Gson `2.13.2`, HikariCP `6.3.3`,
  MySQL Connector/J `9.2.0`, Testcontainers `1.21.4`, JUnit `5.11.4`.
- GraalVM Polyglot/JS/Truffle/Regex/ICU4J `23.1.2`: `compileOnly` в
  `engine`/`plugin`, runtime поставляется Paper через `libraries` в `plugin.yml`
  и тестовым runtime в `engine`/`plugin`.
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
  `dynamaxBlocked`, `aspects`, `drop`, `abilities` с `h:`-скрытыми.
- `Pokemon`, `PokemonFactory`, `PokemonJsonCodec` — способность, Tera-тип,
  Dynamax/Gmax-поля, `benchedMoves`, счётчики прогресса эволюции, побеждённые
  сигнатуры, канонический JSON-payload и проверка версии/колонок.
- `Moves`, `MoveTemplate`, `MoveSetBuilder`, `Abilities`, `HeldItems` —
  загрузка из Showdown (`GameDataLoader`) и fallback-сборка наборов приёмов.
- `TypeChart` — таблица эффективности из Showdown.
- `catching/CaptureCalculator` — формула Cobblemon/Gen 9 с бонусами мяча,
  статуса, уровня, сложности, критической ловли и уже пойманного вида.
- `evolution/Evolution.kt`, `EvolutionService` — разбор и применение
  эволюций, требований (уровень, дружба, предмет/удерживаемый предмет,
  время, погода, луна, биом/структура, ходы/типы, способности, статы,
  обмен, прогресс, победа, negate/any/chance и др.), блокировка Everstone,
  изучение приёмов.
- `pokedex/PokedexRegistry`, `Pokedex.kt`, `PokedexJsonCodec` — dex-файлы,
  dex entries, формы/варианты, агрегатные dex (`national`), монотонный
  seen/caught-прогресс и JSON для хранения.
- `spawning/SpawnRegistry`, `SpawnModels`, `SpawnSelector` — пулы спавна,
  пресеты, условия/антиусловия, множители веса, bucket-веса, выбор спавна;
  неинтерпретированные ключи условий сохраняются и доступны для отчёта.
- `battles/PokemonBattle`, `BattleManager`, `BattleModels`, `BattleNaming`,
  `BattleRewards`, `showdown/GraalShowdownService`,
  `showdown/ShowdownArchive` — настоящие Showdown-бои в GraalJS, очередь
  сообщений, запросы выбора, захват/побег/поражение, награды опытом/EV и
  прогресс эволюции; ошибка/таймаут завершает только бой.
- `tags/TagRegistry` — оригинальные теги блоков/предметов/биомов; внешние
  теги (например, `#minecraft:...`) передаются через resolver адаптера.

### `storage-mysql`

- `MysqlConfig`, `Uuids`, `SchemaMigrations` (версии 1–3), HikariCP-пул и
  отдельный executor.
- Таблицы `players`, `pokemon`, `stores`, `store_slots`, `player_pokedex`,
  `player_data`, `schema_migrations`.
- `load`/`save` party+PC+Pokédex одной транзакцией с `SELECT ... FOR UPDATE`,
  проверкой revision, upsert покемонов и очисткой сирот; конфликт версии
  откатывает всё.
- Новые тесты сохранения/загрузки и отклонения устаревшей ревизии Pokédex.

### `plugin`

- `CobblemonPaperPlugin`: асинхронная загрузка видов/Pokédex/спавнов/тегов,
  распаковка Showdown, запуск GraalJS, загрузка данных Showdown, установка
  `BattleManager`, тик боёв, периодические сохранения, финальные сохранения
  и закрытие Showdown/пула при disable.
- `PaperBattleListener`: сообщения Showdown игрокам, автоматический выбор
  первого доступного приёма/переключения на следующем тике, сообщение об
  итоге боя и сохранение сессии.
- `GameplayService`: лечение, эволюция, захват, запись seen/caught, прогресс
  dex и запуск wild-боя.
- `PokeBallCatalog`: каталог мячей с условными множителями (Great/Ultra/
  Master, Net, Dusk, Quick, Repeat, Timer, Nest, Dive, Lure, Fast, Level,
  Beast, Dream, древние мячи и др.).
- `PlayerSession`, `PlayerSessionService`: сессии, `pokedex` вместе с
  party/PC, ожидание quit-save при реконнекте, rebase revision, shutdown.
- Party/PC GUI: серверные инвентари Paper, выбор/перемещение/обмен,
  shift-click между Party/PC.
- Команды: `/pokemon` (`/party`), `/pc`, `list`, `info`, `heal`, `evolve`,
  `dex`, `catch`, `battle`, `flee`, `forfeit`, `give`, `reload`.
- Команды регистрируются через Paper Brigadier 1.21.11 lifecycle API.

## 2. Что остаётся незавершённым

- **PC-боксы**: сейчас один PC на 30 слотов; нет нескольких боксов, обоев,
  переименования, поиска, drag-and-drop.
- **GUI**: нет полноценного GUI детального просмотра, Pokédex-GUI, выбора
  приёма в бою и интерактивных экранов; `/pokemon dex` текстовый, бой
  автоматически выбирает первый доступный приём.
- **Визуал**: нет resource pack, Display/Interaction-сущностей, legacy-tier,
  выбора по ViaVersion; визуальный backend не реализован.
- **Мир/Paper runtime**: нет проверки загрузки плагина на реальном Paper
  1.21.11, клиентской проверки GUI, спавна сущностей в мире, NPC/riding,
  блоков (PC, healing machine, pasture, TMMachine и т.д.).
- **Внебоевые предметы**: нет полного исполнения JS-эффектов удерживаемых/
  bag-предметов, ягод, TM, ископаемых, кулинарии.
- **Часть условий/эволюций**: неинтерпретированные варианты требований
  эволюции и условий спавна сохраняются как `Unknown`/`unhandledKeys`;
  некоторые проверки мира (структуры, блоки, биомы) требуют Paper-адаптера.
- **Импорт старых NBT/JSON/Mongo** и миграции старых данных не реализованы.
- **Лицензионный аудит Showdown-бандла** и GraalJS перед распространением
  за пределами CI не завершён; см. `THIRD_PARTY_NOTICES.md`.
- **Paper runtime smoke test** в CI не добавлен; текущий CI проверяет сборку,
  тесты и Shadow JAR, но не запускает Paper-сервер.

## 3. Критерии завершения

- [x] Модули компилируются в реальном CI (предыдущее подтверждённое
      состояние; текущие изменения требуют нового подтверждения).
- [x] Обязательные написанные тесты выполняются и проходят (предыдущее
      подтверждённое состояние; новые тесты требуют подтверждения).
- [x] Shadow JAR собирается и проверяется в CI (предыдущее состояние).
- [ ] Полный Showdown-runtime, capture/evolution/Pokédex/spawn/plugin
      подтверждены зелёным CI текущего дерева.
- [ ] PC-боксы и полные GUI реализованы.
- [ ] Реальный запуск на Paper 1.21.11 и игровом клиенте проверен.
- [ ] Визуальный/resource-pack слой реализован и проверен.
- [ ] Лицензионный аудит и финальная приватность репозитория выполнены.

**Вывод:** это рабочий серверный порт с движком, Showdown-интеграцией,
захватом, эволюцией, Pokédex, спавном, MySQL и командами, но он **не
завершён** как полноценный автономный Cobblemon Paper Port.
