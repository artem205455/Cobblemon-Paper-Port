# BUILD_TEST_REPORT — Cobblemon Paper

## Статус

**РЕАЛЬНАЯ СБОРКА И ТЕСТЫ ВЫПОЛНЕНЫ В GITHUB ACTIONS И УСПЕШНО ПРОШЛИ.**

- Репозиторий: `https://github.com/artem205455/Cobblemon-Paper-Port`
- Workflow: `.github/workflows/ci.yml`
- Успешный запуск: https://github.com/artem205455/Cobblemon-Paper-Port/actions/runs/50004757185
- Коммит проверки: `c11e3b3c5a48cb63cbfdf16ee979d1aa4d2d30ff`
- Job: `Build, test and verify JAR`
- Результат: **success**, 1m 2s

Локально на телефоне по-прежнему нет shell/JDK/Docker, поэтому проверка
выполнялась в CI на Ubuntu runner с JDK 21 и Docker. Артефакты CI намеренно
не загружаются и не публикуются.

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
| JUnit Jupiter | `5.11.4` |
| JUnit Platform Launcher | `1.11.4` |
| Testcontainers | `1.21.4` |
| Тестовая MySQL | `mysql:8.4` (Testcontainers, Docker) |
| Cobblemon species data | GitLab commit `5aba9a9c58f657037e336151589ef5fed2e11421`, 1025 JSON |

## Сборка

Выполнено в CI:

```bash
bash ./gradlew clean build --console=plain
```

Результат: **BUILD SUCCESSFUL**. Все модули `engine`, `storage-mysql`,
`plugin` скомпилированы; Shadow JAR собран. Docker-контейнер MySQL 8.4
поднялся, Testcontainers-тесты выполнились.

## Результаты тестов

CI-скрипт `scripts/verify-test-results.py` проверил JUnit XML и отсутствие
пропущенных/упавших обязательных тестов.

| Модуль | Тестовых методов | Результат |
|---|---:|---|
| `engine` | 18 | Все прошли |
| `storage-mysql` | 9 | Все прошли, MySQL 8.4 Testcontainers |
| `plugin` | 4 | Все прошли |
| **Итого** | **31** | **0 failed, 0 errors, 0 skipped** |

Проверенные наборы:

- `engine`: `StatsTest` (3), `PokemonJsonCodecTest` (8),
  `PlayerStoresTest` (7).
- `storage-mysql`: `MysqlPokemonStoreRepositoryTest` (9).
- `plugin`: `PlayerSessionTest` (4).

## Проверка JAR

`scripts/verify-jar.sh` успешно проверил:

- файл `plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar` существует;
- внутри есть `CobblemonPaperPlugin.class`, `plugin.yml`, `config.yml`,
  index видов и все **1025** JSON видов;
- Gson, HikariCP и MySQL Connector/J перенесены в
  `com/cobblemon/paper/libs/...`;
- `plugin.yml` содержит раскрытую версию `0.1.0-SNAPSHOT`;
- `META-INF/services/java.sql.Driver` указывает на перенесённый класс драйвера;
- в JAR отсутствуют Fabric/Forge/NeoForge, Bukkit/Paper API, Brigadier,
  SpongePowered и SLF4J;
- артефакты не загружались и не публиковались.

## Найденные и исправленные ошибки

При реальной сборке/тестах CI найдены и исправлены:

- `ExperienceGroup.pow`: private member extension был недоступен в enum-entry
  телах; вынесен в private top-level функцию.
- `Stats.byKey`: `buildMap` перекрывал enum `entries`; заменено на
  `Stats.entries`.
- `Pokemon`: JVM clash между свойством `experience` и `setExperience(Int)`;
  метод переименован в `updateExperience`.
- `StoredStore`: отсутствовал `get(slot)`, нужный тестам репозитория; добавлен.
- MySQL upsert: `revision` был неоднозначен из-за row alias `new`; заменено на
  `pokemon.revision + 1`.
- Testcontainers 1.21.3 не обнаружил Docker в CI; обновлён до 1.21.4, добавлена
  диагностика Docker.
- JDBC URL Hikari получил `useSSL=false&allowPublicKeyRetrieval=true` для
  подключения к MySQL 8.4 в CI.
- Ранее (статический аудит): `Stats.fromKey("defence")`, сигнатура
  `Commands.register`, версия Paper API, `Species.standardForm`, volatile
  `acceptingTasks`, уникальный ключ слота, `players.name`, логирование
  quit-save, порядок `Natures`, безопасная регистрация команд, `IVs.copy`/
  `EVs.copy`, идемпотентность миграции 2, классификация batch-нарушений
  целостности, JUnit Platform Launcher, Hikari `driverClassName` и гонки
  закрытия repository/session shutdown.

## Что ещё не проверено на реальном Paper 1.21.11

- Запуск плагина на настоящем Paper-сервере 1.21.11 (в CI проверены сборка,
  тесты и Shadow JAR, но не Paper runtime).
- Реальное открытие GUI игроком, клики, shift-click и сохранение через
  Paper-планировщик.
- Регистрация и выполнение Brigadier-команд с permissions на Paper.
- Реальный runtime Shadow JAR (relocation, JDBC-драйвер, SLF4J от сервера).
- Отсутствие утечек потоков/соединений при остановке плагина.
- Полный перенос остальных игровых систем (см. `FINAL_PORT_STATUS.md`).
