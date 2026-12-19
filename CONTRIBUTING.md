# Contributing / Участие в разработке

**[English](#english)** · **[Русский](#русский)**

---

## English

### Setup

- **JDK 25** — it builds every module (1.20 and 1.21 are compiled with `--release 17` / `21`).
- Git.

```bash
git clone https://github.com/Shamanalle/voice-physics.git
cd voice-physics
./gradlew :common:test             # fast: audio, server, config, translations
./gradlew build                    # every target, jars in build/libs/
./gradlew :fabric-1.21:runClient   # or :fabric-1.20 / :fabric-26; runServer for the server side
./gradlew :bukkit:build            # Paper / Purpur / Spigot / Bukkit plugin only
```

### Where code lives

| Directory | Compiled into | Contains |
|---|---|---|
| `common/` | every jar (Java 17, no Minecraft classes) | Simple Voice Chat plugin, OpenAL curve, config and presets, wall filter (`VoiceFilter`), occlusion model, speaker registry, server walls (`ServerWalls`), server settings, client–server protocol (`LinkProtocol`, `ServerLink`), **translations and icon** |
| `shared/mc-all/` | every Fabric, Forge and NeoForge module | settings screen (`SettingsScreen`), `Canvas`, slider, client tick logic, multi-ray tracer |
| `shared/mc-1.20-1.21/` | `fabric-1.20` … `fabric-1.21`, `forge-1.20.1`, `neoforge-1.21` (without the Fabric hooks) | client and common entrypoints, screen and canvas adapters, block acoustics, client world access, server wall measuring, key mapping |
| `versions/fabric/<band>/` (`1.16` … `1.21`, `26`, `26.4`) | the Fabric / Quilt jar, one band each; the Gradle project is `:fabric-<band>` | `Compat` (screens draw their own background since 1.20.2), networking (channels up to 1.20.4, payloads since 1.20.5), `PlayerLanguage` (since 1.20.2), `fabric.mod.json`. `versions/fabric/26/` also has the 26.x adapters (render-state API, key and screen differences between 26.1 and 26.3, payload names), block acoustics and server wall measuring, and `versions/fabric/26.4/` overrides the 26.4+ screen, HUD, widget visibility and block sound-set adapters; *Minecraft 26.x compatibility* (`.github/workflows/compat-26.yml`) checks each band on every 26.x release |
| `versions/forge/<band>/`, `versions/neoforge/<band>/` | the Forge / NeoForge jar, one band each; the Gradle projects are `:forge-<band>` and `:neoforge-<band>` | Forge and NeoForge hooks (`forge/`, `neoforge/`: entry, networking on the same channels and bytes, client), payloads, `AdminPermission`, `mods.toml` / `neoforge.mods.toml`. Up to 1.20.1 Forge runs with SRG names, so those bands are remapped by `reobfJar`. `forge/26`, `neoforge/26`, `forge/26.4` and `neoforge/26.4` compile the code of `versions/fabric/26/` (and `26.4/`) against their loader |
| `versions/forge/1.16.5/`, `versions/forge/1.20.4/`, `versions/neoforge/1.20.2/`, `versions/neoforge/1.20.4/` | bands of the Forge / NeoForge jar, each a Gradle 8 build of its own (not a project of the main build), run by `buildLegacy` with a JDK 17 or 21 (`LEGACY_JAVA_HOME`, or GitHub's `JAVA_HOME_21_X64`; `neoforge/1.20.2` uses the wrapper of `neoforge/1.20.4`) | Forge 1.16.5 (Architectury Loom, Java 8), Forge 1.20.2 – 1.20.4 (ForgeGradle 6, remapped by `reobfJar`), NeoForge 1.20.2 – 1.20.3 (NeoGradle 7, older event channels) and NeoForge 1.20.4 (NeoGradle 7, first payload API) hooks, `mods.toml` |
| `shared/gametest/` | `fabric-1.21`, `fabric-26`, `fabric-26.4` (client gametest) | opens the settings screen on every tab and takes screenshots |
| `bukkit/` | own jar (Java 17) | Paper / Purpur / Folia / Spigot / Bukkit plugin: server side only. Plugin messaging on the same channels as Fabric, block acoustics through the Bukkit API, `plugin.yml` |

Rules of thumb:
- Logic that does not need Minecraft goes into `common` and gets a unit test. `ServerWallsTest` shows how to drive Simple Voice Chat events with fake objects.
- The screen draws only through `Canvas`. Minecraft's drawing API differs between versions: `drawString` changed its return type in 1.21.6, and 26.x uses a render-state API.
- The 1.21 module is compiled against 1.21.8 but runs on 1.21–1.21.11. Before using a new Minecraft method there, check that its signature is the same on every 1.21.x release (for example with the Yarn mappings of each version). Otherwise use one that is, or reflection as in `KeyMappings`. Examples that are **not** stable: `Entity.level()`, `Entity.position()`, `Camera.getPosition()`, `ServerLevel.getEntity(UUID)`.
- Never touch the world from audio threads. On the client the tick fills `SpeakerRegistry`; on the server the tick measures walls for `ServerWalls`. The audio side only reads.
- The server side must never break voice chat: every failure in `ServerWalls` falls back to the original packet.
- The Bukkit plugin uses only the Bukkit API (no Paper-only or NMS classes), so it runs on Paper, Purpur, Spigot and Bukkit. Folia's schedulers are used only in `FoliaScheduling`, which is loaded only on Folia. Ray geometry that has no Bukkit equivalent lives in `common` (`VoxelRay`, `RayBundle`) and is unit-tested.
- Client and server exchange `LinkProtocol` messages as one Minecraft string (VarInt byte length, then UTF-8). Fabric writes that with its own buffers; Bukkit uses `LinkProtocol.encode` / `decode`.

### Translations

Language files are in `common/src/main/resources/assets/vc-audio-distance/lang/`. Add every new key to **all** files. `LangConsistencyTest` fails if a key used in code is missing, if the languages have different keys, or if their placeholders differ.

### Documentation

The README is two files: `README.md` in English and `README.ru.md` in Russian. They have the same sections and are changed together. The rest of the documentation (CHANGELOG, this file, issue and pull request templates) is written in English first, followed by a complete Russian translation. The README is a reference for players and server owners: what the addon does, how to install it, commands and every setting, without internals.

GitHub release notes are generated from `CHANGELOG.md` by `.github/scripts/release-notes.sh`. When the changelog changes on `main`, the *Sync release notes* workflow updates the notes of already published releases.

The repository description and topics live in `.github/about.json`. The *Repository about* workflow validates the file in pull requests and applies it when it changes on `main`. Applying needs the `REPO_ADMIN_TOKEN` secret, because the built-in workflow token cannot change repository settings. It is set up once:
1. GitHub → *Settings → Developer settings → Personal access tokens → Fine-grained tokens → Generate new token*.
2. *Repository access*: *Only select repositories* → this repository. *Permissions → Repository permissions → Administration*: *Read and write*. Nothing else is needed.
3. In this repository: *Settings → Secrets and variables → Actions → New repository secret*, name `REPO_ADMIN_TOKEN`, value: the token.
4. Run *Actions → Repository about → Run workflow* once, or change `.github/about.json`. When the token expires, generate a new one and update the secret.

### In-game tests

*In-game tests* (`.github/workflows/ingame.yml`) runs on every pull request and before every release:
- **Servers:** `.github/scripts/server-smoke.sh` starts Fabric, Forge, NeoForge, Paper and Folia servers with Simple Voice Chat and the addon, runs `/vcd` from the console (status, help, a refused value, a change and its undo, a delete that asks first) and fails on bare text keys, a missing answer, a setting that was not saved, or an exception from the addon. Locally: `bash .github/scripts/server-smoke.sh fabric 1.21.1 build/libs/voice-physics-fabric-*+mc1.16.5-26.x.jar`.
- **Client:** `./gradlew :fabric-26:runClientGameTest` (or `:fabric-1.21`) opens the settings screen on every tab (the Server tab as a pretend admin), in English and Russian, at two window sizes, and saves screenshots in `build/run/clientGameTest/screenshots/`. Simple Voice Chat's jar goes to `build/gametest-mods/voicechat.jar` of the module. CI runs it under `xvfb-run` with Mesa's software OpenGL and Vulkan; the 1.21 client runs on Java 21.
- Logs and screenshots are attached to each run as artifacts.
- **Network failures:** a download that fails on the way (a timeout, a reset connection, HTTP 429 / 5xx) is tried once more and leaves a warning on the run: the build and the client before the game starts (`.github/scripts/net-retry.sh`, the second time with Maven Central through Google's mirror), the server's installer and first start. A failing test, a compile error and a missing file (404) fail at once. The servers themselves are not cached: one installed server is 50–180 MB, and 65 of them would push the Gradle cache out of the repository's 10 GB.

### Releases

1. Set `mod_version` in `gradle.properties` and add its section to `CHANGELOG.md` (English, then Russian).
2. Merge into `main` and wait for the green build. The release runs the in-game tests again and stops when they fail.
3. *Actions → Publish Release → Run workflow* on `main`, or push the tag `vX.Y.Z`. The workflow builds every jar, creates the tag and the release, and takes the notes from `CHANGELOG.md`.
4. The same run then uploads the files to Modrinth and CurseForge (see below). To upload an existing release again: *Actions → Publish to Modrinth & CurseForge → Run workflow* with its tag.

### Modrinth, CurseForge and Hangar

The workflow *Publish to Modrinth & CurseForge* (`.github/workflows/publish.yml`) takes the files of a GitHub release and uploads them:
- **Modrinth:** the mod (Fabric / Quilt and Forge / NeoForge jars) and the Paper / Purpur / Folia / Spigot plugin.
- **CurseForge:** the mod (`curseforge` in `.github/publish.json`) and, in a separate Bukkit Plugins project, the server plugin (`curseforge_plugin`).
- **Hangar:** the Paper / Purpur / Folia / Spigot plugin (`hangar` in `.github/publish.json`).

A store is skipped while its project id or token is missing. Setup, once:
1. Create the projects by hand: Modrinth → *Create a project* (type *Mod*); CurseForge → *Minecraft → Mods → Create project* (and *Bukkit Plugins → Create project* for the plugin); Hangar (`hangar.papermc.io`) → *New project* (category *Chat* or *Gameplay*). The Modrinth page is `docs/modrinth.md` and the Hangar page is `docs/hangar.md`, both uploaded by the *Modrinth page* workflow; the summaries and categories are in `docs/store-description.md`.
2. Put the project ids into `.github/publish.json`: on Modrinth the *Project ID* from the project's menu, on CurseForge the *Project ID* numbers on the project pages, on Hangar the project slug (or `Owner/Slug`).
3. Tokens: Modrinth → *Settings → Personal access tokens*, scopes *Create versions*, *Read projects*, *Write projects* and *Write versions* (the last one lets *Sync release notes* update the changelog of Modrinth versions when `CHANGELOG.md` changes); CurseForge → *Account → API tokens*; Hangar → *User settings → API keys*, permissions *create_version* and *edit_page*. Add them as repository secrets `MODRINTH_TOKEN`, `CURSEFORGE_TOKEN` and `HANGAR_TOKEN` (*Settings → Secrets and variables → Actions*). Tokens never go into files or chats.

### Pull requests

1. Branch off `main` (`feature/…`, `fix/…`).
2. Run `./gradlew :common:test` and `./gradlew build`.
3. Describe what changed and how you tested it in game (Minecraft, loader and Simple Voice Chat versions; client, server or both).
4. Add an entry to `CHANGELOG.md` under an *Unreleased* section, in English and in Russian.
   The changelog becomes the release notes on Modrinth and CurseForge. Keep it like other mods' changelogs: short plain bullets under Added / Changed / Fixed, one change per line, about what players and server owners notice. No internals (rays, filters, formulas, class names) and no advertising tone.

---

## Русский

### Подготовка

- **JDK 25** — им собираются все модули (1.20 и 1.21 компилируются с `--release 17` / `21`).
- Git.

```bash
git clone https://github.com/Shamanalle/voice-physics.git
cd voice-physics
./gradlew :common:test             # быстро: звук, сервер, конфиг, переводы
./gradlew build                    # все версии, JAR в build/libs/
./gradlew :fabric-1.21:runClient   # или :fabric-1.20 / :fabric-26; runServer для серверной части
./gradlew :bukkit:build            # только плагин для Paper / Purpur / Spigot / Bukkit
```

### Где какой код

| Папка | Куда попадает | Что внутри |
|---|---|---|
| `common/` | во все JAR (Java 17, без классов Minecraft) | плагин Simple Voice Chat, кривая OpenAL, конфиг и пресеты, фильтр стен (`VoiceFilter`), модель приглушения, реестр говорящих, стены на сервере (`ServerWalls`), настройки сервера, протокол клиент–сервер (`LinkProtocol`, `ServerLink`), **переводы и иконка** |
| `shared/mc-all/` | во все модули Fabric, Forge и NeoForge | экран настроек (`SettingsScreen`), `Canvas`, слайдер, логика тика клиента, трассировка несколькими лучами |
| `shared/mc-1.20-1.21/` | `fabric-1.20` … `fabric-1.21`, `forge-1.20.1`, `neoforge-1.21` (без хуков Fabric) | точки входа клиента и общая, адаптеры экрана и отрисовки, акустика блоков, доступ к миру на клиенте, измерение стен на сервере, регистрация клавиши |
| `versions/fabric/<диапазон>/` (`1.16` … `1.21`, `26`, `26.4`) | JAR для Fabric / Quilt, по одной сборке на диапазон; проект Gradle — `:fabric-<диапазон>` | `Compat` (с 1.20.2 экран сам рисует фон), сеть (каналы до 1.20.4, payload с 1.20.5), `PlayerLanguage` (с 1.20.2), `fabric.mod.json`. В `versions/fabric/26/` ещё адаптеры 26.x (API отрисовки через render state, различия клавиш и экранов между 26.1 и 26.3, имена payload), акустика блоков и измерение стен на сервере, а `versions/fabric/26.4/` переопределяет адаптеры экранов, HUD, видимости виджетов и звуков блоков для 26.4+; workflow *Minecraft 26.x compatibility* (`.github/workflows/compat-26.yml`) проверяет каждый диапазон на каждом релизе 26.x |
| `versions/forge/<диапазон>/`, `versions/neoforge/<диапазон>/` | JAR для Forge / NeoForge, по одной сборке на диапазон; проекты Gradle — `:forge-<диапазон>` и `:neoforge-<диапазон>` | хуки Forge и NeoForge (`forge/`, `neoforge/`: точка входа, сеть на тех же каналах и в тех же байтах, клиент), payload, `AdminPermission`, `mods.toml` / `neoforge.mods.toml`. До 1.20.1 Forge работает с именами SRG, поэтому эти сборки переименовывает `reobfJar`. `forge/26`, `neoforge/26`, `forge/26.4` и `neoforge/26.4` собирают код из `versions/fabric/26/` (и `26.4/`) под свой загрузчик |
| `versions/forge/1.16.5/`, `versions/forge/1.20.4/`, `versions/neoforge/1.20.2/`, `versions/neoforge/1.20.4/` | сборки внутри JAR для Forge / NeoForge, у каждой своя сборка на Gradle 8 (не проект основной сборки); их запускает `buildLegacy` с JDK 17 или 21 (`LEGACY_JAVA_HOME` или `JAVA_HOME_21_X64` на GitHub; `neoforge/1.20.2` берёт wrapper от `neoforge/1.20.4`) | хуки Forge 1.16.5 (Architectury Loom, Java 8), Forge 1.20.2 – 1.20.4 (ForgeGradle 6, переименование `reobfJar`), NeoForge 1.20.2 – 1.20.3 (NeoGradle 7, старые каналы событий) и NeoForge 1.20.4 (NeoGradle 7, первый API payload), `mods.toml` |
| `shared/gametest/` | `fabric-1.21`, `fabric-26`, `fabric-26.4` (client gametest) | открывает экран настроек на каждой вкладке и делает скриншоты |
| `bukkit/` | свой JAR (Java 17) | плагин для Paper / Purpur / Folia / Spigot / Bukkit: только серверная часть. Сообщения плагина на тех же каналах, что у Fabric, акустика блоков через API Bukkit, `plugin.yml` |

Правила:
- Логика, которой не нужен Minecraft, живёт в `common` и покрывается юнит-тестом. `ServerWallsTest` показывает, как проверять события Simple Voice Chat на поддельных объектах.
- Экран рисует только через `Canvas`. API отрисовки Minecraft различается между версиями: в 1.21.6 `drawString` поменял тип возврата, а в 26.x используется API render state.
- Модуль 1.21 собирается против 1.21.8, но работает на 1.21–1.21.11. Прежде чем использовать там новый метод Minecraft, проверьте, что его сигнатура одинакова во всех 1.21.x (например, по маппингам Yarn каждой версии). Если нет — возьмите стабильный метод или рефлексию, как в `KeyMappings`. Примеры **нестабильных** методов: `Entity.level()`, `Entity.position()`, `Camera.getPosition()`, `ServerLevel.getEntity(UUID)`.
- Из аудиопотоков мир не трогаем. На клиенте тик заполняет `SpeakerRegistry`, на сервере тик измеряет стены для `ServerWalls`. Аудиочасть только читает.
- Серверная часть не должна ломать голосовой чат: при любой ошибке в `ServerWalls` уходит исходный пакет.
- Плагин для Bukkit использует только API Bukkit (без классов, которые есть только в Paper, и без NMS), поэтому работает на Paper, Purpur, Spigot и Bukkit. Планировщики Folia используются только в `FoliaScheduling`, который загружается только на Folia. Геометрия лучей, которой нет в Bukkit, живёт в `common` (`VoxelRay`, `RayBundle`) и покрыта тестами.
- Клиент и сервер обмениваются сообщениями `LinkProtocol` в виде одной строки Minecraft (длина в байтах как VarInt, затем UTF-8). Fabric пишет её своими буферами, Bukkit — через `LinkProtocol.encode` / `decode`.

### Переводы

Файлы языков лежат в `common/src/main/resources/assets/vc-audio-distance/lang/`. Каждый новый ключ добавляйте во **все** файлы. `LangConsistencyTest` упадёт, если в коде есть ключ без перевода, если наборы ключей в языках различаются или если не совпадают плейсхолдеры.

### Документация

README — это два файла: `README.md` на английском и `README.ru.md` на русском. В них одинаковые разделы, и меняются они вместе. Остальная документация (CHANGELOG, этот файл, шаблоны issue и pull request) пишется сначала на английском, затем идёт полный перевод на русский. README — справочник для игроков и владельцев серверов: что умеет аддон, как его поставить, команды и все настройки, без внутреннего устройства.

Описания релизов на GitHub собираются из `CHANGELOG.md` скриптом `.github/scripts/release-notes.sh`. Когда журнал изменений меняется в `main`, workflow *Sync release notes* обновляет описания уже опубликованных релизов.

Описание и темы (topics) репозитория лежат в `.github/about.json`. Workflow *Repository about* проверяет этот файл в pull request и применяет его, когда файл меняется в `main`. Для применения нужен секрет `REPO_ADMIN_TOKEN`, потому что встроенный токен workflow не может менять настройки репозитория. Настраивается один раз:
1. GitHub → *Settings → Developer settings → Personal access tokens → Fine-grained tokens → Generate new token*.
2. *Repository access*: *Only select repositories* → этот репозиторий. *Permissions → Repository permissions → Administration*: *Read and write*. Больше ничего не нужно.
3. В этом репозитории: *Settings → Secrets and variables → Actions → New repository secret*, имя `REPO_ADMIN_TOKEN`, значение — токен.
4. Один раз запустите *Actions → Repository about → Run workflow* или измените `.github/about.json`. Когда срок токена истечёт, создайте новый и обновите секрет.

### Проверки в игре

*In-game tests* (`.github/workflows/ingame.yml`) запускается на каждый pull request и перед каждым релизом:
- **Серверы:** `.github/scripts/server-smoke.sh` запускает серверы Fabric, Forge, NeoForge, Paper и Folia с Simple Voice Chat и аддоном, выполняет `/vcd` из консоли (статус, справка, отклонённое значение, изменение и его отмена, удаление с вопросом) и падает, если ответ — голые ключи текстов, нужного ответа нет, настройка не сохранилась или аддон бросил исключение. Локально: `bash .github/scripts/server-smoke.sh fabric 1.21.1 build/libs/voice-physics-fabric-*+mc1.16.5-26.x.jar`.
- **Клиент:** `./gradlew :fabric-26:runClientGameTest` (или `:fabric-1.21`) открывает экран настроек на каждой вкладке (вкладку «Сервер» — как будто вы админ), на английском и русском, при двух размерах окна и сохраняет скриншоты в `build/run/clientGameTest/screenshots/`. JAR Simple Voice Chat кладётся в `build/gametest-mods/voicechat.jar` модуля. В CI тест идёт под `xvfb-run` с программными OpenGL и Vulkan из Mesa; клиент 1.21 запускается на Java 21.
- Логи и скриншоты прикладываются к каждому запуску как артефакты.
- **Сбои сети:** загрузка, оборвавшаяся по дороге (тайм-аут, сброс соединения, HTTP 429 / 5xx), повторяется один раз, и в запуске остаётся предупреждение: сборка и клиент до старта игры (`.github/scripts/net-retry.sh`, во второй раз Maven Central берётся с зеркала Google), установщик сервера и его первый запуск. Упавший тест, ошибка компиляции и отсутствующий файл (404) валят задание сразу. Сами серверы не кэшируются: один установленный сервер весит 50–180 МБ, и 65 таких вытеснили бы кэш Gradle из 10 ГБ репозитория.

### Релизы

1. Укажите `mod_version` в `gradle.properties` и добавьте раздел этой версии в `CHANGELOG.md` (сначала английский, затем русский).
2. Слейте изменения в `main` и дождитесь зелёной сборки. Релиз ещё раз запускает проверки в игре и останавливается, если они не прошли.
3. *Actions → Publish Release → Run workflow* на `main` или запушьте тег `vX.Y.Z`. Workflow соберёт все JAR, создаст тег и релиз, а описание возьмёт из `CHANGELOG.md`.
4. Затем тот же запуск загрузит файлы на Modrinth и CurseForge (см. ниже). Чтобы загрузить уже вышедший релиз заново: *Actions → Publish to Modrinth & CurseForge → Run workflow* с его тегом.

### Modrinth, CurseForge и Hangar

Workflow *Publish to Modrinth & CurseForge* (`.github/workflows/publish.yml`) берёт файлы релиза на GitHub и загружает их:
- **Modrinth:** мод (JAR для Fabric / Quilt и для Forge / NeoForge) и плагин для Paper / Purpur / Folia / Spigot.
- **CurseForge:** мод (`curseforge` в `.github/publish.json`) и — в отдельном проекте раздела Bukkit Plugins — серверный плагин (`curseforge_plugin`).
- **Hangar:** плагин для Paper / Purpur / Folia / Spigot (`hangar` в `.github/publish.json`).

Площадка пропускается, пока для неё нет ID проекта или токена. Настраивается один раз:
1. Создайте проекты вручную: Modrinth → *Create a project* (тип *Mod*); CurseForge → *Minecraft → Mods → Create project* (и *Bukkit Plugins → Create project* для плагина); Hangar (`hangar.papermc.io`) → *New project* (категория *Chat* или *Gameplay*). Страница Modrinth — `docs/modrinth.md`, страница Hangar — `docs/hangar.md`, обе выкладывает workflow *Modrinth page*; краткие описания и категории — в `docs/store-description.md`.
2. Впишите ID проектов в `.github/publish.json`: на Modrinth — *Project ID* из меню проекта, на CurseForge — числа *Project ID* на страницах проектов, на Hangar — слаг проекта (или `Владелец/Слаг`).
3. Токены: Modrinth → *Settings → Personal access tokens*, права *Create versions*, *Read projects*, *Write projects* и *Write versions* (последнее позволяет *Sync release notes* обновлять описание версий на Modrinth, когда меняется `CHANGELOG.md`); CurseForge → *Account → API tokens*; Hangar → *User settings → API keys*, права *create_version* и *edit_page*. Добавьте их как секреты репозитория `MODRINTH_TOKEN`, `CURSEFORGE_TOKEN` и `HANGAR_TOKEN` (*Settings → Secrets and variables → Actions*). Токены никогда не пишутся в файлы и чаты.

### Pull request

1. Создайте ветку от `main` (`feature/…`, `fix/…`).
2. Запустите `./gradlew :common:test` и `./gradlew build`.
3. Опишите, что изменилось и как вы проверяли в игре (версии Minecraft, загрузчика и Simple Voice Chat; клиент, сервер или оба).
4. Добавьте запись в `CHANGELOG.md` в раздел *Unreleased* на английском и на русском.
   Журнал изменений становится описанием версии на Modrinth и CurseForge. Пишите его как у других модов: короткие простые пункты в разделах «Добавлено / Изменено / Исправлено», одно изменение на строку, о том, что заметят игроки и владельцы серверов. Без внутреннего устройства (лучи, фильтры, формулы, имена классов) и без рекламного тона.
