# TModuled-OFRepo

Официальный репозиторий модулей **проекта TikTok Moduled**, не TikTok.
Статический веб-магазин и совместимый с Module API 1 машинный каталог.
Патчер проекта предназначен только для TikTok; другие приложения не поддерживаются.
В репозиторий включены три реальных ZIP: **Region**, **Always on banner** и **Hide ads**.
Clipboard, Sample и In-app manager исключены по решению владельца.
Файлы хранятся непосредственно в Git, а не загружаются со стороннего хостинга.

Работающий сайт GitHub Pages:
<https://rubcut.github.io/TModuled-OFRepo/>.
Индекс для приложения: <https://rubcut.github.io/TModuled-OFRepo/catalog.json>.
Сайт, индекс и скачивание всех трёх ZIP проверены по публичным HTTPS-адресам.
Приложение пока не изменяется; подключение по умолчанию — следующий этап.

## Локальная проверка

Python 3.11+, Node.js 22+, без npm/pip-зависимостей:

```sh
npm test
npm run build
npm run preview
```

Открыть <http://127.0.0.1:4173>. Сайт обслуживается из `dist/`, а не из `site/`.
Сборка не требует сети и не выполняет код модулей.
Браузерные тесты используют локальный Chromium/Chrome (`BROWSER_BIN` для другого пути);
без браузера пропускаются, но CI требует их через `REQUIRE_BROWSER=1`.

Проверка опубликованной версии:

```sh
python3 scripts/verify_public.py
LIVE_SITE_URL=https://rubcut.github.io/TModuled-OFRepo/ REQUIRE_BROWSER=1 npm test
```

## Структура

```text
repository.json                         имя, публичный baseUrl, ссылка на GitHub
modules/<id>/listing.json                дополнительные данные карточки и текущая версия
modules/<id>/<versionCode>/module.zip    неизменяемые пакеты, включая прошлые версии
site/                                   HTML, CSS, JavaScript
scripts/                                импорт и проверяемая сборка
tests/                                  проверки генератора и веб-интерфейса
sources/                                исходники и самостоятельная сборка трёх модулей
standard-modules.json                    выбранные стандартные модули и описания
dist/                                   результат, не коммитится
```

Сборка создаёт:

* `catalog.json` — только `schemaVersion`, `name`, `updatedAt`, `modules`;
  запись содержит только `id`, `name`, `description`, `manifestUrl`.
* `descriptors/<id>.json` — восемь manifest-полей из ZIP, `downloadUrl`,
  `archiveSha256` и поддерживаемые поля автора/исходников/изображений.
* `data/catalog.json` — расширенные метаданные сайта, не индекс приложения.
* `downloads/<id>/<versionCode>/<sha256>.zip` — точные байты пакета.
  Старые архивы остаются доступными после обновления.

`baseUrl` должен совпадать с адресом Pages и оканчиваться `/`.
Не правьте сгенерированные JSON вручную. Схема строгая: неизвестные поля,
повторяющиеся JSON-ключи, неподдерживаемые ZIP и невалидные ссылки останавливают сборку.
Невалидный источник не подменяется заглушкой или прежним индексом.

## Добавление и обновление модуля

Сначала проверьте происхождение, лицензию и право распространения ZIP.
Сопровождающий принимает публикацию через pull request. Импорт ничего не публикует:

```sh
python3 scripts/import_module.py /path/to/module.zip \
  --summary "Краткое описание" \
  --type "Интерфейс" \
  --author "Автор" \
  --source-url "https://github.com/author/module" \
  --tag "профиль"
```

Опционально: `--author-url`, повторяемый `--tested-version`.
Android/host-совместимость не назначается автоматически.
У обновления должен быть больший `versionCode`; существующий пакет не перезаписывается.
Проверьте `listing.json`, выполните тесты и сборку, приложите исходники и результаты
реальных проверок к PR. Не коммитьте `dist/`.
Подробная [инструкция авторам](site/author-guide.html).

### Наши стандартные модули

В [`sources/standard-modules-2026-11-30/`](sources/standard-modules-2026-11-30/README.md)
сохранены исходники текущих ZIP, Module API, core-валидаторы, тесты и Gradle wrapper.
Снимок включает ещё не опубликованные в основном репозитории изменения другого агента.
Ссылки «Исходники» ведут сюда, а не на отсутствующие файлы старого remote.

67 JVM-тестов трёх модулей и 135 тестов core/API прошли локально.
Это не новая проверка на телефоне. Hide ads не имеет подтверждённого device-теста.
В описаниях и [`docs/standard-modules-verification.md`](docs/standard-modules-verification.md)
указаны ограничения и происхождение пакетов.

Для подготовки будущего снимка есть `scripts/snapshot_standard_sources.py`;
после сборки выбранные ZIP импортируются `scripts/import_standard_modules.py`.
Оба скрипта не публикуют файлы и не обращаются к устройству.

После сборки исходников и сайта можно проверить результат теми же Java-валидаторами,
что использует приложение (JDK 17, без APK и телефона):

```sh
java -Xmx128m --class-path sources/standard-modules-2026-11-30/core/build/classes/java/main \
  scripts/VerifyAndroidContract.java dist
```

## Публикация GitHub Pages

1. Изменения публикуются push в `main` после проверки файлов.
2. В **Settings → Pages → Build and deployment → Source** уже выбран **GitHub Actions**.
3. Workflow `Pages` проверяет PR без публикации. Push в `main` либо ручной запуск
   с `main` проверяет файлы и публикует `dist/` через Pages environment.
4. После успешного deployment проверить сайт, `catalog.json`, descriptor и SHA-256
   скачанного ZIP по реальному HTTPS-адресу. Локальная сборка не подтверждает deployment.
   Задача `verify-public` делает это автоматически и открывает реальный сайт в Chromium
   при desktop/mobile-размерах. Все внешние Actions закреплены на конкретных commit SHA.

Workflow не вызывает API изменения настроек репозитория, не делает коммиты,
не пушит файлы и не создаёт releases. При ошибке проверки новая версия не публикуется.

## Границы доверия

ZIP: `module.json`, `classes.dex`, необязательный UTF-8 `default-config.txt`, только в корне.
Лимиты: ZIP/DEX 64 MiB, manifest/descriptor 256 KiB, config 1 MiB, индексы 2 MiB,
до 500 текущих модулей. Только ZIP STORED/DEFLATED, без шифрования и симлинков.
Проверяются JSON, manifest, базовый DEX-заголовок, UTF-8 конфиг, CRC ZIP и SHA-256.
Это **не** аудит DEX, криптографическая подпись автора или подтверждение работы на ART/устройстве.
SHA-256 позволяет сверить байты, а не гарантировать безопасность.

Исторические пакеты не изменять: проверяется процедурой review, не одной только
локальной сборкой. Воспроизводимость DEX, лицензии, реальные host/Android-версии
и безопасность требуют отдельной проверки. Удаление опасного пакета возможно
как явная мера отзыва, а не как обычное обновление.
