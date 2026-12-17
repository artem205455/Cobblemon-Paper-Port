# BUILD_TEST_REPORT — Cobblemon Paper

## Статус

**РЕАЛЬНАЯ СБОРКА И ТЕСТЫ ВЫПОЛНЕНЫ В GITHUB ACTIONS И УСПЕШНО ПРОШЛИ.**

- Репозиторий: `https://github.com/artem205455/Cobblemon-Paper-Port`
- Workflow: `.github/workflows/ci.yml`
- Успешный запуск: https://github.com/artem205455/Cobblemon-Paper-Port/actions/runs/50051305912
- Коммит проверки: `57558cd082059ead474bfa335c98560ee5b34c9b`
- Job: `Build, test and verify JAR` (`154298165675`)
- Результат: **success** (сборка/тесты, Shadow JAR и Paper runtime smoke
  test)

Локально на телефоне нет shell/JDK/Docker, поэтому проверка выполнялась
в CI на Ubuntu runner с JDK 21 и Docker. Артефакты CI намеренно не
загружаются и не публикуются (нет `upload-artifact`, Releases, Packages).

## Среда CI

| Компонент | Версия / значение |
|---|---|
| Runner | `ubuntu-latest` |
| JDK | Eclipse Temurin `21.0.13.1+2-LTS` |
| Gradle Wrapper | `8.14.3` |
| Kotlin | `2.2.20` |
| Paper API | `1.21.11-R0.1-SNAPSHOT` |
| Shadow | `9.2.2` |
| Gson | `2.13.2` |
| HikariCP | `6.3.3` |
| MySQL Connector/J | `9.2.0` |
| GraalVM Polyglot/JS/Truffle/Regex/ICU4J | `23.1.2` |
| JUnit Jupiter | `5.11.4` |
| JUnit Platform Launcher | `1.11.4` |
| Testcontainers | `1.21.4` |
| Тестовая MySQL | `mysql:8.4` (Testcontainers, Docker) |
| Cobblemon data | GitLab commit `5aba9a9c58f657037e336151589ef5fed2e11421`, 1025 JSON |

## Сборка

Выполнено в CI:

```bash
bash ./gradlew clean build --console=plain
```

Результат: **BUILD SUCCESSFUL**. Все модули `engine`, `storage-mysql`,
`plugin` скомпилированы; Shadow JAR собран. Docker-контейнер MySQL 8.4
поднялся, Testcontainers-тесты выполнились, включая реальные
Showdown-бои в GraalJS. На этом запуске Gradle использовал cache для
build-шага, после чего отдельно прошли verify-test-results, verify-jar и
Paper runtime smoke test.

## Paper runtime smoke test

`scripts/paper-smoke.py` реально выполнен в CI после проверки JAR:

- скачан `paper-1.21.11-133.jar` (Paper 1.21.11 build 133);
- поднят MySQL 8.4 в Docker (`cobblemon-smoke-mysql`, порт 3307) с базой
  `cobblemon` и пользователем `cobblemon`;
- Shadow JAR `plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar` скопирован
  в `plugins/`, создан `eula.txt` и `server.properties` (flat world,
  offline mode, без NPC/животных/монстров);
- сервер запущен на JDK 21 с `COBBLEMON_DB_*` переменными;
- в логе подтверждены `Done (` (сервер поднялся), `Showdown ready:`
  (плагин загрузил GraalJS/Showdown и данные), после чего в консоль
  отправлена команда `/pokemon reload`, проверено `Configuration reloaded.`;
- отправлен `/stop`, сервер штатно завершился; контейнер MySQL удалён.

Результат smoke test: **PASSED** (шаг занял ~55 секунд). Артефакты при
этом не загружались и не публиковались.

## Результаты тестов

CI-скрипт `scripts/verify-test-results.py` проверил JUnit XML, отсутствие
пропущенных/упавших обязательных тестов и минимальные количества.

| Модуль | Тестовых методов | Результат |
|---|---:|---|
| `engine` | 56 | Все прошли |
| `storage-mysql` | 12 | Все прошли, MySQL 8.4 Testcontainers |
| `plugin` | 8 | Все прошли |
| **Итого** | **76** | **0 failed, 0 errors, 0 skipped** |

Проверенные наборы:

- `engine`: `StatsTest` (3), `PokemonJsonCodecTest` (8),
  `PlayerStoresTest` (7), `PokemonProgressTest` (3),
  `HeldItemEffectsTest` (3: Power items/Macho Brace/Soothe Bell/Everstone),
  `DropTableTest` (2: парсинг drops Pikachu и бросок), `MoveTemplatesTest` (4),
  `EvolutionTest` (6), `PokedexTest` (3), `SpawnerTest` (4),
  `TagRegistryTest` (2), `CaptureCalculatorTest` (4), `BattleRequestTest`
  (3), `ShowdownBattleTest` (4, реальный Showdown в GraalJS: загрузка
  данных/типов, wild-бой до победы, захват Master Ball, побег).
- `storage-mysql`: `MysqlPokemonStoreRepositoryTest` (12).
- `plugin`: `PlayerSessionTest` (4), `GameplayServiceTest` (4).

## Проверка JAR

`scripts/verify-jar.sh` успешно проверил:

- файл `plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar` существует;
- внутри есть `CobblemonPaperPlugin.class`, `plugin.yml`, `config.yml`,
  index видов и все **1025** JSON видов;
- dex/dex entry/spawn pool/preset/tag индексы и `showdown.zip`/`showdown.json`;
- Gson, HikariCP и MySQL Connector/J перенесены в
  `com/cobblemon/paper/libs/...`;
- `plugin.yml` содержит раскрытую версию `0.1.0-SNAPSHOT`;
- `META-INF/services/java.sql.Driver` указывает на перенесённый класс драйвера;
- в JAR отсутствуют Fabric/Forge/NeoForge, Bukkit/Paper API, Brigadier,
  SpongePowered и SLF4J;
- GraalJS не бандлится в JAR (Paper скачивает `libraries` из `plugin.yml`);
- артефакты не загружались и не публиковались.

## Найденные и исправленные ошибки

При реальных сборках/тестах CI найдены и исправлены:

- `AbilityPool.isHidden(String)` рекурсивно вызывал сам себя (StackOverflowError
  в plugin и engine тестах); скрытые `h:`-способности вынесены в
  `isHiddenEntry`.
- Showdown `BattleStream` в GraalJS не продвигался через `for await`
  (нет Node event loop); добавлен синхронный bridge, который после каждого
  `write` читает `stream.buf`/`errorBuf` и вызывает `sendFromShowdown`.
- В `>start {"format":...}` использовался неверный регистр правил
  (`obtainable`/`past`/`unobtainable`); заменено на оригинальные
  `Obtainable`, `+Past`, `+Unobtainable`.
- Удалена невалидная команда `>p1 team N` (Showdown отвечал ошибкой);
  команда игрока уже содержит team.
- `CaptureCalculatorTest` ожидал 0.5-модификатор вне боя как бой; контекст
  по умолчанию исправлен на `inBattle = true`, внебоевой случай проверяется
  отдельно.
- `BattleRequestTest` ожидал неверный порядок EV (`SpA, SpD`); исправлено
  на порядок `Stats.PERMANENT` (`hp,atk,def,spa,spd,spe`).
- `EvolutionTest`: Tyrogue получал случайную природу, из-за чего равные IV
  давали неравные статы; тест использует нейтральную `HARDY`.
- Добавлены оригинальные варианты требований `has_move_type`,
  `property_range` и `attack_defence_ratio`; числовые species features
  сохраняются в JSON и задаются командой `/cobblemon feature`.
- Pokédex/PC box revisions не сохранялись в in-memory `PlayerStores`,
  из-за чего повторное сохранение сессии конфликтовало; revision теперь
  кодируется/декодируется и обновляется после сохранения.
- Плагин: исправлены ссылки `CaptureResolution` (пакет `battles`) и
  Paper `NamespacedKey.value()`; `PcBoxes.defaults()` возвращает свежий
  экземпляр (mutable revision больше не общий).
- `HeldItemEffectsTest`: `baseYield` типизирован как `Map<Stat, Int>`
  (ранее выводился `Map<Stats, Int>` и не компилировался).
- Добавлены эффекты held item: Everstone, Soothe Bell (x1.5 friendship),
  Macho Brace (x2 EV yield), Power items (+8 EV к стату); настроечная
  отправка resource pack по tier (`auto`/`modern`/`via`/`legacy`) при входе.
- Добавлены оригинальные `drops` видов/форм (`loot/DropTable`), бросок
  дропа, выдача предметов игроку после победы над wild-покемоном и тесты
  `DropTableTest`.
- Ранее исправлены: `ExperienceGroup.pow`, `Stats.byKey`,
  `Pokemon.experience`, `StoredStore.get`, MySQL upsert revision,
  Testcontainers 1.21.4 + Docker diagnostics, Hikari JDBC URL,
  `Stats.fromKey("defence")`, `Species.standardForm`, volatile
  `acceptingTasks`, уникальный ключ слота, `players.name`, quit-save,
  `Natures`, регистрация команд, `IVs.copy`/`EVs.copy`, идемпотентность
  миграции 2, batch integrity errors, JUnit Platform Launcher, гонки
  shutdown repository/session, Showdown `-anim` branch, unclosed comments
  и JSON helpers.

## Что ещё не проверено в игровом клиенте/мире

- Реальное открытие GUI игроком (Party/PC/бой/Pokédex), клики, shift-click
  и сохранение через Paper-планировщик на живом клиенте (smoke test
  проверяет только запуск сервера, плагин, MySQL, Showdown и reload).
- Спавн wild-сущностей и захват в живом мире с игроком, работа
  `/battle`/`/pokedex`/`/cobblemon` из клиента.
- Визуальный слой/resource pack и остальные внебоевые/мировые системы
  (см. `FINAL_PORT_STATUS.md`).
- Отсутствие утечек потоков/соединений при длительной работе сервера
  (проверен только запуск/reload/остановка).
