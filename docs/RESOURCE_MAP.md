# Карта ресурсов Cobblemon

Пути к исходникам даны относительно корня рабочей области (`cobblemon-main/...`). Карта описывает, что сохраняется как оригинальный ресурс, что попадает в серверный JAR, что можно превратить в resource pack и что нельзя перенести без клиентского мода.

## 1. Данные (server data)

Корень: `common/src/main/resources/data/cobblemon`.

| Ресурс | Назначение | Целевое действие | Примечание |
|---|---|---|---|
| `species/generation1..generation9`, `generation7b`, `generation8a` | Виды и формы, 1025 JSON-файлов и 11 каталогов (по listing `1036` записей) | **сохранить без изменения схемы** | загружать серверным `DataRegistry`; ID, baseStats, types, abilities, moves, evolutions, drops, riding, eggGroups, hitbox |
| `species_feature_assignments`, `species_features`, `global_species_features` | Признаки видов/форм | сохранить | загружать после базовых видов; проверить порядок |
| `spawn_pool_world` | Мировой спавн, 1591 JSON-файл | **сохранить** | это основной источник спавн-баланса; заменить только world-адаптер |
| `spawn_rules`, `spawn_detail_presets`, `spawning` | Правила/пресеты/конфигурация спавна | сохранить | не заменять ванильным спавнером |
| `spawn_bait_effects`, `pokerods` | Приманки и удочки | сохранить, если fishing-механика переносится | fishing требует отдельного Paper-адаптера |
| `habitat_pools` | Активные habitat-пулы | сохранить | зависит от блоков/структур; на первом этапе можно загружать без активации |
| `moveset_builders` | Сборщики наборов приёмов | сохранить | ссылки на приёмы из Showdown |
| `held_items`, `bag_items` | Удерживаемые и bag-предметы | сохранить | JS-скрипты предметов сохраняются как данные; `held_items` содержит `eggantberry.js`, `bag_items` — 11 JS-файлов |
| `dexes`, `dex_entries`, `dex_additions`, `dex_entry_additions` | Декс | сохранить | заменить UI-декса на Paper-интерфейс; данные не менять |
| `tms` | TM | сохранить | механика изучения/крафта требует Paper-адаптера |
| `berries`, `natural_materials`, `fossils` | Ягоды, материалы, ископаемые | сохранить | механику блоков/фермы переносить отдельно |
| `marks`, `cosmetic_items` | Метки/косметика | сохранить | косметический рендер зависит от visual tier |
| `dialogues`, `callbacks`, `npcs`, `npc_presets`, `behaviours` | Диалоги/NPC/поведение | сохранить | клиентские редакторы не переносятся; runtime-часть адаптировать |
| `pokemon_interactions` | Взаимодействия с покемоном | сохранить | перенести на Paper-события и actions |
| `ride_settings` | Riding-параметры | сохранить | физика riding не переносится напрямую; данные сохраняются |
| `seasonings`, `moonlight`, `mechanics` | Кулинария/механики | сохранить | проверить зависимости от блоков/эффектов |
| `recipe`, `loot_table`, `advancement`, `tags`, `worldgen`, `structure` | Minecraft-ориентированные данные | **адаптировать выборочно** | часть может идти как datapack; часть требует серверной регистрации и не имеет прямого Paper-аналога |
| `showdown.zip` | Упакованный боевой runtime | **сохранить как есть** | не перепаковывать; распаковывать по `showdown.json` версии `19`; лицензию проверить до распространения |
| `showdown.json` | Версия Showdown | сохранить | контролирует распаковку/обновление |

Важно: `moves` и `abilities` в виде JS-реестров не лежат отдельными каталогами в `data/cobblemon` исходного дерева: `Moves.kt` и `Abilities.kt` запрашивают данные через `ShowdownService.getRegistryData("move"/"ability")`. Это ещё одна причина не переписывать боевые приёмы/способности вручную в Kotlin.

## 2. Ассеты

Корень: `common/src/main/resources/assets/cobblemon`.

| Ресурс | Назначение | Целевое действие | Ограничение |
|---|---|---|---|
| `bedrock/pokemon/models/**` | Bedrock geometry (`*.geo.json`) | **сохранить как исходный артефакт**; конвертировать выборочно | vanilla RP не читает Bedrock-геометрию; сложные модели не гарантируют перенос |
| `bedrock/pokemon/animations/**` | Bedrock-анимации | **сохранить как исходный артефакт**; использовать как эталон/LOD | RP не исполняет Bedrock animation controllers; например, `charizard.animation.json` — 38 060 строк |
| `bedrock/pokemon/posers/**`, `resolvers/**` | Poser/resolver-данные | сохранить как эталон | клиентский Java-рендер не переносится |
| `bedrock/poke_balls/**`, `bedrock/block_entities/**`, `bedrock/npcs/**`, `bedrock/fishing/**`, `bedrock/fossils/**`, `bedrock/berries/**`, `bedrock/generic/**`, `bedrock/particles/**`, `bedrock/misc/**` | Bedrock-модели/частицы/анимации | сохранить; преобразовывать только нужные | часть частиц можно заменить vanilla-частицами; сложные Snowstorm-эффекты не гарантируются |
| `textures/pokemon/**`, `textures/poke_balls/**` | Текстуры покемонов/мячей | сохранить; использовать в RP/UI/спрайтах | лицензии проверить; не все текстуры подходят для atlas/display |
| `textures/item/**`, `textures/block/**` | Текстуры предметов/блоков | сохранить; включить выборочно в RP | модель/предмет должен существовать в Paper-мире как Material или отображение |
| `textures/gui/**`, `textures/particle/**`, `textures/entity/**`, `textures/fossils/**`, `textures/npcs/**`, `textures/berries/**`, `textures/mob_effect/**`, `textures/trims/**` | GUI/частицы/сущности/прочее | сохранить как исходники; RP — по Visual tier | заменять UI-экраны на инвентари/Paper Dialog API; не обещать исходный GUI |
| `sounds/**` | `.ogg`-звуки | сохранить; включить в RP | 17 подкаталогов и `use_item.ogg`; проверить лицензии и воспроизведение |
| `sounds.json` | 9386 строк, реестр звуков | адаптировать в `sounds.json` resource pack / серверный реестр | кастомные sound keys должны быть проверены на Paper; не все события клиента имеют серверный аналог |
| `lang/**` | Локализации | сохранить; серверные и RP-ключи разделить | часть строк относится к клиентским GUI и не будет использована |
| `models/**`, `blockstates/**` | Vanilla-модели блоков/предметов | проверить и использовать только для реально добавленных блоков/предметов | нельзя автоматически превратить все Cobblemon-блоки в Bukkit Material; выборочный перенос |
| `particles/**` | Vanilla-particle definitions | сохранить, если частица заменяет Snowstorm-эффект | Bedrock particle JSON не совместим с vanilla particle JSON |
| `shaders/**` | Клиентские шейдеры | проверить отдельно; не считать обязательными | resource pack не даёт произвольный рендер сущностей |
| `species.schema.json` | JSON-схема вида | сохранить | использовать для валидации данных/тестов |
| `atlases/**` | Атласы | проверить; часть нужна только клиентскому рендеру | не тащить в серверный JAR без необходимости |
| `icon_cobblemon.png` | Иконка проекта | заменить/сохранить по лицензии | не выдавать за новую иконку без проверки прав |
| `dynamiclights/**` | Интеграция LambDynamicLights | удалить из целевой версии | клиентская интеграция не нужна |

### 2.1. Лицензии моделей

У моделей есть отдельные файлы `license`. Пример:

```text
assets/cobblemon/bedrock/pokemon/models/0006_charizard/license
```

В этом файле обнаружен текст Creative Commons с ограничением коммерческого использования (раздел 4(b)). Следовательно:

* нельзя считать все ассеты MPL-2.0 только потому, что код под MPL-2.0;
* каждый каталог модели/анимации нужно проверить на наличие `license`;
* при сборке RP необходимо сохранять текст лицензии и атрибуцию;
* модели с некоммерческой лицензией нельзя использовать в коммерческом продукте без отдельного разрешения;
* перед публикацией ресурспака нужен автоматический отчёт: файл → лицензия → автор → ограничения.

## 3. Серверный и клиентский пакеты

### 3.1. Серверный артефакт

Рекомендуемый состав серверного JAR:

```text
data/cobblemon/species/**
data/cobblemon/spawn_pool_world/**
data/cobblemon/spawn_rules/**
data/cobblemon/dex*/**
data/cobblemon/tms/**
data/cobblemon/held_items/**
data/cobblemon/bag_items/**
data/cobblemon/berries/**
data/cobblemon/fossils/**
data/cobblemon/natural_materials/**
data/cobblemon/marks/**
data/cobblemon/cosmetic_items/**
data/cobblemon/pokemon_interactions/**
data/cobblemon/ride_settings/**
data/cobblemon/dialogues/**
data/cobblemon/npcs/**
data/cobblemon/showdown.json
data/cobblemon/showdown.zip
lang (только серверные ключи)
```

Не включать в серверный JAR: тяжёлые текстуры/модели/анимации/шейдеры, если они не нужны серверу. Они идут в отдельные артефакты RP.

### 3.2. Ресурспак

Нужны отдельные варианты, потому что один pack format/один набор ресурсов не покрывает 1.16.5–1.21.11:

| Вариант | Клиенты | Состав |
|---|---|---|
| `pack-modern` | 1.21.11 | современные item models/components, vanilla-модели для выбранных display/блоков, звуки, шрифты, UI-спрайты |
| `pack-via` | 1.20.2–1.21.10 | совместимый pack format/overlays, без новейших компонентов, fallback CMD/item model |
| `pack-legacy` | 1.16.5–1.20.1 | старый pack format, без Display-сущностей, только частицы/звуки/UI-спрайты/простые модели |

Раздача:

* URL по HTTPS;
* SHA-1/SHA-256 хэш;
* prompt с рекомендацией обновления для старых версий;
* выбор варианта по версии/протоколу ViaVersion;
* force не включать по умолчанию;
* если внешний HTTP-хостинг недоступен, опциональный встроенный JDK `HttpServer` с явным включением и предупреждением о firewall; по умолчанию выключен.

### 3.3. Что нельзя сделать ресурспаком

* загрузить Bedrock `.geo.json` как модель Java-сущности;
* исполнить Bedrock animation controllers/MoLang-анимации;
* добавить кастомный EntityType/Block/Item без серверной регистрации и клиентского мода;
* воспроизвести кастомные GUI-экраны Cobblemon;
* воспроизвести Snowstorm-частицы, камеру riding, shoulder-mounted рендер и произвольные render controllers;
* гарантировать одинаковый визуал на 1.16.5–1.21.11. ViaVersion не переводит ресурспак.

## 4. Матрица приоритета

| Приоритет | Ресурсы | Действие |
|---|---|---|
| P0 | `data/cobblemon/species`, `spawn_pool_world`, `spawn_rules`, `dex*`, `showdown.zip/json`, `lang` | сохранить и загрузить в первой серверной версии |
| P0 | `showdown.zip` license/provenance | проверить до распространения |
| P1 | `held_items`, `bag_items`, `tms`, `berries`, `fossils`, `marks`, `ride_settings`, `pokemon_interactions` | сохранить; подключить по мере переноса механик |
| P1 | `textures/pokemon`, `textures/poke_balls`, `sounds`, `sounds.json` | включить в visual tier/RP после аудита |
| P2 | `bedrock/pokemon/models|animations|posers|resolvers` | сохранить как эталон; конвертировать выборочно |
| P2 | `bedrock/particles`, `shaders`, `blockstates`, `models` | использовать только там, где есть рабочий vanilla-эквивалент |
| P3 | `archive/archived-assets/**` | не включать в целевой релиз без отдельной необходимости |
| Удалить | `dynamiclights`, Fabric/NeoForge-specific ассеты и регистрации | не включать в целевую сборку |

## 5. Правила изменения ресурсов

1. Оригинальные файлы в `cobblemon-main` не изменять и не удалять.
2. Копия в целевой проект должна иметь происхождение и версию исходника.
3. `showdown.zip` не распаковывать в репозиторий и не коммитить содержимое; распаковка — runtime-операция.
4. `license`-файлы моделей копировать вместе с моделями/анимациями.
5. Не переименовывать ID (`cobblemon:charizard`, `cobblemon:heavy_ball` и т.д.) без адаптера совместимости.
6. Любая конвертация ресурса фиксируется в отчёте: исходник → результат → потерянные свойства.
7. Если свойство исходной Bedrock-модели/анимации не переносится, это документируется как ограничение visual tier, а не скрывается.
