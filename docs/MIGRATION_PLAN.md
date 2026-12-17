# План миграции Cobblemon → Paper 1.21.11

Основание: `cobblemon-main`, Cobblemon `1.8.5`, Minecraft `1.21.1`, Kotlin `2.2.20`, JDK 21. Целевой продукт: Paper-плагин для Minecraft `1.21.11`, Bukkit/Paper API + при необходимости Paperweight-userdev, Kotlin, Gradle Kotlin DSL, MySQL + HikariCP, Adventure, ViaVersion/ViaBackwards в интеграции.

Правило всего плана: **сначала оригинал, потом перенос**. Нельзя создавать новую механику, пока не доказано, что её нет в `cobblemon-main`. Каждый этап заканчивается тестами и фиксацией результата; нельзя переходить дальше, скрывая ошибку заглушкой.

## 0. Матрица статусов

| Этап | Результат | Статус в этом отчёте |
|---|---|---|
| 0. Исследование и аудит | ARCHITECTURE, MIGRATION_PLAN, DEPENDENCY_MAP, RESOURCE_MAP, REMOVAL_PLAN, TECHNICAL_REPORT | подготовлены |
| 1. Каркас сборки | модули, Gradle, пустой плагин на Paper 1.21.11 | не начат |
| 2. Engine и данные | виды/формы, stats, exp, data loader | не начат |
| 3. MySQL | схема, репозитории, транзакции, импорт | не начат |
| 4. Игровое ядро | команды, party/PC, capture, evolution, dex | не начат |
| 5. Spawn | серверный спавнер и данные | не начат |
| 6. Battle | Showdown-интеграция и интерпретатор | не начат |
| 7. Visual/RP | display/legacy tier и ресурспак | не начат |
| 8. Остальные механики | блоки/предметы/riding/cooking/NPC | не начат |
| 9. Стабилизация | нагрузка, совместимость, лицензии | не начат |

## 1. Этап 0. Baseline и юридико-технический аудит

### Задачи

1. Зафиксировать версию исходника: `1.8.5`, `mc_version=1.21.1`, `showdownVersion=19`, версия Kotlin/Gradle.
2. Сохранить `cobblemon-main` без изменений и без удаления файлов.
3. Провести инвентаризацию `showdown.zip`: содержимое, лицензия, авторы, происхождение, версия, контрольные суммы. Пока не проверено — не перепаковывать и не публиковать.
4. Проверить лицензию локального `deps/local/com/bedrockk/molang/1.1.21/molang-1.1.21.jar`.
5. Собрать отчёт по моделям: для каждого каталога с `license` — путь, лицензия, ограничения, автор.
6. Проверить лицензии звуков/текстур, если они отличаются от MPL/CC-файлов моделей.
7. Зафиксировать в `RESOURCE_MAP.md` и `DEPENDENCY_MAP.md`, что можно распространять, а что требует отдельного разрешения/атрибуции.
8. Создать эталонный набор входов для parity-тестов.

### Проверка

* все файлы существуют и читаются;
* лицензионный отчёт не содержит «неизвестно» для того, что попадает в релиз;
* `showdown.zip` не изменён;
* `cobblemon-main` не изменён.

## 2. Этап 1. Целевой каркас

### Задачи

1. Создать многомодульный Gradle-проект Kotlin DSL: `engine`, `showdown`, `storage-mysql`, `visual`, `plugin`.
2. Настроить JDK 21, Kotlin JVM, Paper API `1.21.11-R0.1-SNAPSHOT` (зафиксировать конкретную доступную timestamp-сборку), Adventure API.
3. Настроить `plugin.yml` или Paper plugin metadata: имя, версия, main, api-version, softdepend ViaVersion/ViaBackwards/LuckPerms.
4. Настроить ресурсы плагина: data/cobblemon только серверные данные; отдельно RP-артефакты.
5. Ввести правило сборки/CI: `engine` не компилируется с Paper/Bukkit/NMS/MySQL/Graal.
6. Ввести тестовый модуль: JUnit 5 + MockK/Mockito; интеграционные тесты MySQL — через Testcontainers MySQL в CI.
7. Собрать пустой плагин и запустить его на Paper 1.21.11 (CI или тестовый сервер).

### Проверка

* плагин загружается и выгружается без `NoClassDefFoundError`/`NoSuchMethodError`;
* engine не тянет Paper API;
* `plugin.yml` валиден;
* нет Fabric/NeoForge/Architectury/mixins/access wideners в целевом артефакте;
* `./gradlew build` и тестовый запуск Paper проходят;
* в логе нет ошибки отсутствующего MySQL, если БД не настроена: плагин должен явно сообщить и остановить игровую часть, а не падать неконтролируемо.

## 3. Этап 2. Engine, данные и формулы

### Порядок переноса

1. Value-типы: `Identifier`, `Text`, `Hitbox`, `Vector`, `RandomSource`, `PlayerRef`, `WorldRef`.
2. `Stats`, `Stat`, `StatProvider`, `Natures`, `Nature`, `IVs`, `EVs`, `PokemonStats`.
3. Точная формула характеристик из `CobblemonStatProvider`; Shedinja, floor/truncate, nature modifier.
4. `ExperienceGroups`, `ExperienceCalculator`, `ExperienceSource`.
5. `Species`, `FormData`, `Pokemon`, `PokemonProperties`, `Gender`, `Status`, `Mark`, `PokeBall` — без `net.minecraft.*`.
6. Загрузчик JSON-реестров с Gson-адаптерами исходной схемы.
7. `Moves`, `Abilities`, `MovesetBuilder`, `Learnset` и базовые типы как данные; боевые правила не переносить сюда.
8. `CaptureContext`, `CaptureCalculator`, `CatchRateModifier`, все Gen1–9 и `CobblemonCaptureCalculator` с сохранением формул.
9. `Evolution`, условия/прогресс/результаты — без Minecraft-типов, через порты.
10. Сохранить исходные ID и JSON-поля.

### Parity-тесты

* Все 6 stats × уровни 1, 2, 13, 50, 100 × IV 0/15/31 × EV 0/4/252/510 × 25 характеров — сверить с эталоном исходной формулы.
* Shedinja HP = 1; границы 0/31/252/510.
* Experience: все 6 групп, уровни 1..100, граничные значения.
* Capture: гарантированный мяч; статусы; уровень < 13; разница уровней; все Gen1–9-калькуляторы; критическая ловля; фиксированный seed.
* Data loading: 1025 JSON видов загружаются с ожидаемыми ID/формами/BaseStats; ошибки парсинга не проглатываются.
* `PokemonProperties` — строки `species=...`, `level=...`, `hp_iv=...`, `evs`, `shiny`, `nature`, `ability`, `moves` и т.д.

### Проверка

* engine собирается без Paper/NMS;
* ни одна формула не заменена «упрощённой»;
* JSON-схема и IDs неизменны;
* все тесты зелёные; отклонения задокументированы.

## 4. Этап 3. MySQL + HikariCP

### Задачи

1. Схема `schema_migrations`, `players`, `pokemon`, `stores`, `store_slots`, `player_data`, `player_pokedex`, `player_tm_moves`.
2. `storage-mysql`: HikariDataSource создаётся один раз, закрывается при выключении.
3. Репозитории: загрузка/сохранение party/PC/custom store, покемона, player data, pokedex, TM.
4. Транзакции: `SELECT ... FOR UPDATE`, upsert, проверка `revision`, commit/rollback.
5. Асинхронный executor; никаких Bukkit-вызовов из executor и никаких JDBC-вызовов из main thread.
6. Кэш сессии с явным снимком и flush по интервалу/выходу/остановке.
7. Импорт старых NBT/JSON/Mongo без удаления старых файлов.
8. Проверка на duplicate UUID/position, неполный store, конфликт версий и отключение БД.

### Проверка

* Testcontainers MySQL: roundtrip Pokémon/Party/PC/player data/pokedex/TM;
* kill/restart во время сохранения не теряет подтверждённые данные;
* повторный save идемпотентен;
* stale revision не перезаписывает новые данные;
* ни один JDBC-вызов не выполняется в main thread (тест/инструментация);
* пул корректно закрывается, нет thread leak.

## 5. Этап 4. Игровое ядро Paper

### Задачи

1. `PaperBootstrap`: `onEnable`, `onDisable`, порядок запуска Showdown/Data/Storage/Visual.
2. `PlayerService`: join/quit/respawn, загрузка и выгрузка данных, синхронизация.
3. Команды: `/pokemon`, `/party`, `/pc`, выдача/осмотр/лечение/уровень/эволюция/спавн/бой; права.
4. Party/PC: физические слоты, обмен, перенос, release, выбор активного, сохранение.
5. Capture: серверная попытка ловли, расход мяча, расчет, результат, запись в декс/парти/PC.
6. Evolution: запуск условий, прогресс, результат, событие, сохранение.
7. Dex: регистрация seen/owned, формы, прогресс, награды, фильтры.
8. Item/held item: использование и расход по правилам Showdown только через существующие данные.

### Проверка

* полный сценарий: выдача покемона → сохранение → выход → вход → тот же покемон/статы/приёмы;
* ловля меняет парти/PC/декс и сохраняется;
* эволюция меняет вид/форму и сохраняется;
* отсутствие NPE при выходе игрока во время операции;
* команды проверяют permissions; старые клиенты не блокируются.

## 6. Этап 5. Spawn

### Задачи

1. Порты мира: биом, блок, свет, небо, высота, структура, время, луна, погода, чанк.
2. Сохранить условия/anticonditions/composite, presets, weight multipliers, bucket weights.
3. Сохранить выбор `FlatSelector`/`SpawningSelector`.
4. Заменить `SpawnAction` на создание `PokemonActor`/presence; не создавать десятки Minecraft-сущностей на каждого покемона.
5. Ограничения: density cap, chunk range, лимит спавнов за проход, тайминг.
6. `SpawnCause`/influences: keep semantics, подменить источники (player, incense, snack, bait).
7. Записать `SpawnEvent`/bucket events в Paper-шину.

### Проверка

* одинаковые seed/position/condition дают одинаковый выбор веса в эталоне;
* 1591 JSON-файлов загружаются; невалидные записи логируются;
* лимит на чанк/игрока работает;
* сервер выдерживает N игроков без O(N*entities) полного перебора каждый тик;
* нет обращений к чанкам/миру из async.

## 7. Этап 6. Бой и Showdown

### Задачи

1. Сохранить `showdown.zip` и `showdown.json`; распаковать в runtime-каталог плагина.
2. Портировать/адаптировать `ShowdownService`, `GraalShowdownService`, `ShowdownThread`, `ShowdownInterpreter`.
3. Заменить `runOnServer`/пакеты на Paper scheduler и `BattleViewPort`.
4. Сохранить `BattleFormat`, `BattleRules`, `BattleSide`, `BattleActor`, `BattlePokemon`, `ActiveBattlePokemon`.
5. Сохранить интерпретатор инструкций и порядок `dispatch`/`holds`/`future`.
6. Не переносить формулы урона/типов в Kotlin.
7. Добавить защиту: timeout, ошибка JS, отсутствие ответа, завершение боя, reconnect.

### Проверка

* 100+ записанных боёв/сообщений Showdown интерпретируются с тем же итогом;
* `-damage`, `switch`, `faint`, `-boost`, `-weather`, `win` обрабатываются;
* порядок ходов и очередь запросов выбора сохранены;
* ошибка Showdown завершает только бой и не вешает сервер;
* выключение плагина корректно закрывает Graal/потоки.

## 8. Этап 7. Визуал и Resource Pack

### Задачи

1. Tier modern: Paper 1.21.11, Display/Interaction, ограниченное число частей, LOD/culling.
2. Tier legacy: 1.16.5–1.19.3, частицы/звуки/actionbar/UI-спрайты без 3D.
3. Resource Pack generator: отдельные `pack-modern`, `pack-via`, `pack-legacy`; проверка pack format.
4. Конвертация выбранных моделей/текстур/звуков/UI-спрайтов; сохранять `license`.
5. Раздача RP через HTTPS + hash; выбор варианта по ViaVersion; предупреждение старым клиентам.
6. Настройка лимитов визуала на игрока/чанк; отключаемость visual backend.

### Проверка

* реальный Paper test server + клиенты 1.21.11, 1.21.4, 1.20.1, 1.16.5 через ViaVersion/ViaBackwards;
* нет ошибок download/apply resource pack;
* старый клиент получает предупреждение, а не отказ входа;
* визуальный tier не ломает бой/сохранение/спавн;
* замер TPS/MSPT при N видимых покемонах;
* лицензии/атрибуция в RP сохранены.

## 9. Этап 8. Остальные механики

Переносить по одной подсистеме, только после поиска исходной реализации:

1. holding/cosmetic items;
2. marks/pokedex cosmetics;
3. TM и move-learning;
4. berries/farming/cooking;
5. fossils/natural materials;
6. dialogue/NPC/interactions;
7. blocks/block entities: PC, healing machine, pasture, TMMachine, campfire pot, gilded chest, fossil analyzer/restoration tank — выбирать Paper-совместимый путь;
8. riding и AI — только если визуальный/физический tier это выдерживает;
9. worldgen/structures — как datapack/серверная генерация, если нужно;
10. торговля/стартеры/квесты/хуки.

Для каждой механики: источник → зависимость → адаптер → тест → отчёт.

## 10. Этап 9. Стабилизация

### Проверки

* `engine` без Paper/NMS/MySQL/Graal;
* отсутствие JDBC в main thread;
* отсутствие Bukkit API в async;
* unit/integration tests зелёные;
* MySQL crash/restart тест;
* нагрузочный тест: 50/100/200 игроков, N покемонов/чанк, N одновременных боёв;
* бой/спавн/сохранение под нагрузкой;
* ViaVersion/ViaBackwards matrix;
* resource pack download/apply;
* отсутствие утечек потоков/классов/памяти;
* лицензионный отчёт и уведомления в артефактах;
* документация API/команд/прав/конфигурации.

## 11. Тестовая стратегия

### 11.1. Unit tests

* формулы stats/exp/capture;
* data-парсинг;
* `PokemonProperties`;
* evolution requirements/progress;
* spawn weights/conditions;
* Showdown message/instruction parsing;
* storage invariants.

### 11.2. Parity-тесты с оригиналом

Для сравнения с `cobblemon-main` нужен отдельный CI-job, который собирает эталонный Harness на исходных классах/формулах и выдаёт JSON-векторы. Целевые тесты читают эти векторы. Нельзя подменять эталон вручную переписанными ожиданиями без фиксации источника.

### 11.3. Integration tests

* Testcontainers MySQL 8/9;
* Paper test server (Gradle runPaper/paperweight или отдельный CI job);
* реальные клиенты через ViaVersion/ViaBackwards;
* crash/restart, disconnect/reconnect;
* resource pack download.

### 11.4. Performance tests

* профиль TPS/MSPT при спавне/бое/сохранении;
* число объектов на тик; нет аллокаций в hot path;
* пул Hikari не блокирует main thread;
* Showdown-поток не держит main thread;
* Display-сущности ограничены и кэшируются.

## 12. Критерии завершения переноса

1. Все приоритетные подсистемы перенесены из существующего кода/данных, а не придуманы заново.
2. Формулы stats/exp/capture совпадают с оригиналом на parity-векторах.
3. Боевые правила выполняет исходный Showdown-архив, а не упрощённая копия.
4. JSON-данные и ID сохранены.
5. MySQL-хранилище проходит roundtrip/restart/concurrency тесты.
6. Нет JDBC в main thread и Bukkit-вызовов из async.
7. Paper 1.21.11 запускает плагин; ViaVersion/ViaBackwards проверены реально.
8. Визуал честно ограничен tier-ами; resource pack проходит проверку на целевых версиях.
9. Лицензии/атрибуция сохранены; `cobblemon-main` не удалён и не изменён.
10. Ошибки и ограничения отражены в отчёте, а не скрыты заглушками.
