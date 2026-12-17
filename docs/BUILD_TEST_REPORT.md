# BUILD_TEST_REPORT — Cobblemon Paper

## Статус

**НЕ ВЫПОЛНЕНО (BLOCKED).** Реальная сборка `./gradlew clean build` и запуск тестов в этой среде не выполнялись. JAR не собран. Никакие результаты компиляции, тестов, Testcontainers или миграций в этом отчёте не заявляются как подтверждённые.

## Что было проверено для запуска сборки

### Среда FreeMilk

- Нет shell / терминала на устройстве.
- Нет JDK 21, Gradle и Docker.
- Нет Git-репозитория, remote и CI, откуда можно было бы запустить workflow.
- Инструменты работают только с файлами проекта; выполнить `./gradlew` или `docker` из этой среды нельзя.

### Revyl MCP

Проверен список инструментов Revyl. Доступны только:

`cancel_build`, `complete_build_upload`, `connect_github`, `connect_gitlab`, `create_build_source_upload`, `create_build_upload`, `device_action`, `device_instruction`, `device_validation`, `get_build`, `get_build_details`, `get_build_download_link`, `get_cli_skill`, `get_connected_account`, `get_device_session`, `get_device_step`, `import_build_from_url`, `list_apps`, `list_builds`, `list_device_sessions`, `mcp_list_resources`, `mcp_read_resource`, `screenshot`, `set_build_secret`, `start_build`, `start_device_session`, `stop_device_session`.

Среди них нет инструмента запуска команд, shell, терминала, доступа к workspace или запуска Gradle/Java-сборки:

- `start_build` и загрузка билдов относятся к облачным мобильным приложениям (iOS/Android), а не к Java/Gradle-проекту.
- `get_cli_skill` только возвращает инструкции для shell-команд на машине пользователя; этот сервер их не выполняет.
- `start_device_session`/`screenshot`/`device_action` работают с облачными устройствами, браузерами и Mac, но не дают shell или доступ к файлам этого проекта.
- Поиск инструментов Revyl по запросам `terminal`, `shell`, `command`, `gradle`, `workspace`, `computer_exec`, `java build` не вернул подходящих инструментов.

Итог: Revyl MCP в этой сессии не предоставляет возможности собрать Java/Kotlin-проект или запустить его тесты.

## Целевая среда сборки (по файлам проекта, не проверено запуском)

| Компонент | Версия / значение | Источник |
|---|---|---|
| JDK / target | 21 | `build.gradle.kts`, `jvmTarget`/`release` 21 |
| Gradle Wrapper | 8.14.3 | `gradle/wrapper/gradle-wrapper.properties` |
| Kotlin | 2.2.20 | `gradle/libs.versions.toml` |
| Shadow | 9.2.2 | `gradle/libs.versions.toml` |
| Paper API | 1.21.11-R0.1-SNAPSHOT | `gradle/libs.versions.toml` |
| Gson | 2.13.2 | `gradle/libs.versions.toml` |
| HikariCP | 6.3.3 | `gradle/libs.versions.toml` |
| MySQL Connector/J | 9.2.0 | `gradle/libs.versions.toml` |
| JUnit | 5.11.4 | `gradle/libs.versions.toml` |
| JUnit Platform Launcher | 1.11.4 | `gradle/libs.versions.toml` (закреплён явно) |
| Testcontainers | 1.21.4 | `gradle/libs.versions.toml` |
| Тестовый MySQL | `mysql:8.4` | `MysqlPokemonStoreRepositoryTest` |

## Результаты сборки и тестов

| Проверка | Результат |
|---|---|
| `./gradlew clean build` | Не выполнялось |
| Компиляция Kotlin (`engine`, `storage-mysql`, `plugin`) | Не выполнялось |
| Unit-тесты `engine` | Не выполнялось; passed/failed — нет данных |
| `storage-mysql` Testcontainers-тесты | Не выполнялось; Docker и MySQL-контейнер не запускались |
| Проверка миграций схемы MySQL | Не выполнялось |
| Сериализация/десериализация `Pokemon` | Не выполнялось в реальном запуске |
| Транзакции и конкурентные сохранения | Не выполнялось в реальном запуске |
| Shadow JAR | Не собирался; JAR отсутствует |
| Compiler warnings | Нет данных |

Ожидаемый путь итогового JAR после реальной сборки: `plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar`. Он не подтверждён, поскольку сборка не запускалась.

## Найденные ошибки и исправления

Компиляция и тесты в этой попытке не запускались. При статическом просмотре исходников найдено и исправлено:

- `IVs.copy()` и `EVs.copy()` теряли значения из-за shadowing `apply`: копировались пустые `stats` (и пустой hyper-training). Копирование переписано на явную копию; добавлен тест `StatsTest.copies preserve values and hyper training`.
- Миграция 2 не была идемпотентной: `ALTER TABLE ... ADD UNIQUE KEY` падал бы при повторе после сбоя между DDL и записью в `schema_migrations`. Добавлена проверка `information_schema.statistics`; добавлен тест `schema migrations can be reapplied after an interrupted migration`.
- Нарушение уникального ключа при batch insert приходит как `BatchUpdateException`, а не `SQLIntegrityConstraintViolationException`, и раньше классифицировалось как `StorageUnavailableException`. Добавлен разбор `nextException`/`cause`/SQLState 23; теперь это `StorageException`.
- В `PlayerStoresTest` локальная переменная `pokemon` переименована в `member`, чтобы не перекрывать helper `pokemon(index)` в своём initializer (потенциальная ошибка компиляции).
- В Hikari задан `driverClassName = "com.mysql.cj.jdbc.Driver"`; Shadow переносит строку при relocation, а Hikari получает загружаемый класс драйвера. В `plugin` добавлены `compileOnly` Hikari/MySQL/SLF4J для разрешения metadata `storage-mysql`.
- Устранено возможное двойное закрытие repository при гонке `onDisable` и завершения асинхронного открытия.
- `onJoin` больше не удаляет pending quit-save до завершения: повторный реконнект/выход ждёт сохранение, и shutdown его видит. `shutdown` и `onDisable` продолжают остальные сохранения при ошибке одной сессии.

Единственное зафиксированное инфраструктурное ограничение: в текущей среде нет shell, JDK 21, Docker и подходящего инструмента Revyl для Gradle-сборки.

## Непроверенные компоненты и причины

- Вся компиляция Kotlin-модулей — не запускалась.
- Все unit-тесты (`StatsTest`, `PokemonJsonCodecTest`, `PlayerStoresTest`) — не запускались.
- Все `storage-mysql` интеграционные тесты с Testcontainers — не запускались.
- Совместимость с Paper API 1.21.11 на этапе компиляции/запуска — не проверялась.
- Регистрация команд Brigadier и permissions через `LifecycleEvents.COMMANDS` — не проверялась в реальном серверном запуске.
- Поведение MySQL-миграций, `SELECT ... FOR UPDATE`, optimistic revision и rollback — не проверялось на реальной БД.
- Отсутствие/недоступность MySQL в рантайме плагина — не проверялось в реальном запуске.

## Как получить реальный результат

1. На машине с JDK 21 и Docker выполнить в `cobblemon-paper`:
   ```bash
   ./gradlew clean build
   ```
   Для интеграционных тестов нужен работающий Docker (Testcontainers поднимет `mysql:8.4`).
2. Либо подключить GitHub-репозиторий и запустить сборку в CI (например, GitHub Actions) с JDK 21 и сервисом MySQL/Docker, после чего заменить этот файл реальными результатами.
3. Не заполнять разделы выше предполагаемыми результатами без фактического вывода Gradle.

## Связанные документы

- `docs/FOUNDATION_AUDIT.md` — аудит фундамента и список непроверенных мест.
- `docs/BUILD_TEST_REPORT.md` — настоящий файл-ограничение; должен быть обновлён после реальной сборки.
