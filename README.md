# TModuled-OFRepo

Официальный репозиторий модулей **проекта TikTok Moduled**, не TikTok.
Статический веб-магазин и совместимый с Module API 1 машинный каталог.
Патчер проекта предназначен только для TikTok; другие приложения не поддерживаются.
Доступные модули и их версии представлены в [каталоге](https://rubcut.github.io/TModuled-OFRepo/).
Стандартные пакеты хранятся в Git; одобренные внешние модули публикуются по ссылкам авторов.

Работающий сайт GitHub Pages:
<https://rubcut.github.io/TModuled-OFRepo/>.
Индекс для приложения: <https://rubcut.github.io/TModuled-OFRepo/catalog.json>.
Workflow `Pages` проверяет сайт, индекс и ZIP по публичным HTTPS-адресам.
Этот адрес установлен по умолчанию в исходниках приложения. Сторонние репозитории
сохраняются; со старого официального адреса предусмотрена однократная миграция.
Официальные модули устанавливаются и включаются без диалога доверия к неизвестному
коду, с сохранением проверок SHA-256, ZIP/DEX, manifest и совместимости.
Установка не включает модуль автоматически. Изменение приложения требует новой сборки менеджера.

## Локальная проверка

Версии Python и Node.js для проверок заданы в
[workflow `Pages`](.github/workflows/pages.yml); ограничение Node.js — в
[`package.json`](package.json). Установка npm/pip-зависимостей не требуется:

```sh
npm test
npm run build
npm run refresh # requires network and a previously published catalog when sources are registered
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
module-sources.json                     одобренные URL внешних module.json и происхождение
modules/<id>/listing.json                карточки модулей, хранящихся в Git
modules/<id>/<versionCode>/module.zip    неизменяемые ZIP локальных модулей
site/                                   HTML, CSS, JavaScript
scripts/                                импорт и проверяемая сборка
tests/                                  проверки генератора и веб-интерфейса
sources/                                снимки исходников и самостоятельная сборка модулей
standard-modules.json                    выбранные стандартные модули и описания
dist/                                   результат, не коммитится
```

Сборка создаёт:

* `catalog.json` — только `schemaVersion`, `name`, `updatedAt`, `modules`;
  запись содержит только `id`, `name`, `description`, `manifestUrl`. У внешних
  модулей `manifestUrl` указывает на одобренный авторский `module.json`.
* `descriptors/<id>.json` — восемь manifest-полей из ZIP, `downloadUrl`,
  `archiveSha256` и поддерживаемые поля автора/исходников/изображений.
* `data/catalog.json` — расширенные метаданные сайта, не индекс приложения.
* `downloads/<id>/<versionCode>/<sha256>.zip` — точные байты локальных пакетов;
  внешние ZIP остаются на сервере автора и скачиваются по `downloadUrl` descriptor.

`baseUrl` должен совпадать с адресом Pages и оканчиваться `/`.
Не правьте сгенерированные JSON вручную. Схема строгая: неизвестные поля,
повторяющиеся JSON-ключи, неподдерживаемые ZIP и невалидные ссылки останавливают сборку.
Невалидный источник не подменяется заглушкой или прежним индексом.

## Добавление и обновление модуля

Автор подаёт [заявку через Issue](https://github.com/RubCut/TModuled-OFRepo/issues/new?template=module.yml)
со ссылкой на публичный `module.json` на `raw.githubusercontent.com`. Descriptor содержит
версию, ссылку на ZIP, SHA-256, карточку, лицензию, результаты проверок и ограничения,
автора и исходники; см. [схему внешнего descriptor](docs/EXTERNAL_MODULE_DESCRIPTOR.md).
В заявке выберите категорию из существующих фильтров; она должна совпадать с `type`
в descriptor. Общий список: [`site/module-categories.json`](site/module-categories.json).
Английские названия вроде `Interface` объединяются с русскими, а неизвестная категория
или несовпадение приводят к отклонению заявки с объяснением до создания PR.
Бот скачивает ZIP только для проверки и не добавляет его в этот репозиторий.

**Module submission bot** автоматически проверяет новую или отредактированную
заявку, descriptor и ZIP, запускает тесты и сборку, затем создаёт PR со ссылкой в
`module-sources.json`.
Если есть ошибка, бот сообщает её в одном обновляемом комментарии; исправление
формы запускает повторную проверку.
Импортёр работает с ZIP как с данными и не исполняет код модуля.
Сопровождающий проверяет исходники, лицензию и итоговый PR, затем одобряет и сливает
его. После слияния автор может обновлять `module.json`: часовая задача и каждый push в `main` перепроверят
descriptor и ZIP, затем обновит каталог без отдельного PR на каждую версию. Новый
`versionCode` должен быть строго больше опубликованного; одинаковая версия с другими
байтами и откат версии отклоняются. ZIP остаётся на хостинге автора. Автоматического
слияния заявок нет.
Подробнее: [порядок обработки заявок](docs/module-submissions.md).

Уже опубликованный локальный модуль можно перевести на одобренный descriptor URL
с тем же ID через `module-sources.json`. Часовая сборка заменяет его карточку
внешним источником, сверяя версию и хеш как с локальным пакетом, так и с последней
публикацией. Локальные ZIP и их прежние URL сохраняются; удалять их при переходе не нужно.
Для установки через внешний descriptor используйте менеджер из
[последнего релиза](https://github.com/RubCut/TIkTok-Moduled/releases/latest).

Ручной импорт для сопровождающего после проверки происхождения и лицензии:

```sh
python3 scripts/import_module.py /path/to/module.zip \
  --summary "Краткое описание" \
  --type "Интерфейс" \
  --author "Автор" \
  --source-url "https://github.com/author/module" \
  --tag "профиль"
```

Опционально: `--author-url`. Модуль не привязывается к версиям TikTok или Android:
списки совместимых версий в карточках не используются.
У обновления должен быть больший `versionCode`; существующий пакет не перезаписывается.
Проверьте `listing.json`, выполните тесты и сборку, приложите исходники и результаты
реальных проверок к PR. Не коммитьте `dist/`.
Подробная [инструкция авторам](site/author-guide.html).

### Наши стандартные модули

В [`sources/`](sources/) хранятся снимки исходников локальных ZIP, Module API,
core-валидаторы, тесты и Gradle wrapper. Ссылка «Исходники» в карточке модуля
указывает на исходники соответствующего пакета.

Результаты проверок, ограничения и происхождение пакетов приведены в карточках
модулей и [`docs/standard-modules-verification.md`](docs/standard-modules-verification.md).
Успешная сборка и JVM-тесты не заменяют проверку на устройстве.

Video downloads without watermark 1.1.2 fixes the H.264 fallback and has no
TikTok version-number restrictions. The requesting user confirmed it working on
TikTok 48.1.4. See the [source snapshot](sources/no-watermark-module-1.1.2) and
[publication checks](docs/no-watermark-verification.md).

Video publication date 1.1.4 and Christmas garland 1.0.3 are available in English.
Their [source snapshot](sources/feed-modules-2026-12-06) and
[verification record](docs/feed-modules-verification.md) include build instructions,
package hashes and the distinction between static checks and device confirmation.

Для подготовки будущего снимка есть `scripts/snapshot_standard_sources.py`;
после сборки выбранные ZIP импортируются `scripts/import_standard_modules.py`.
Оба скрипта не публикуют файлы и не обращаются к устройству. `npm run refresh` вручную
перечитывает одобренные внешние descriptor-URL; для этого нужна сеть и доступный
опубликованный каталог, чтобы проверить откат версии.

После сборки исходников и сайта контракт с Java-валидаторами приложения можно
проверить через [`scripts/VerifyAndroidContract.java`](scripts/VerifyAndroidContract.java).
Используйте JDK из конфигурации сборки выбранного снимка и добавьте его собранный
`core` в classpath. APK и телефон для этой проверки не требуются.

## Публикация GitHub Pages

1. Изменения публикуются push в `main` после проверки файлов.
2. В **Settings → Pages → Build and deployment → Source** уже выбран **GitHub Actions**.
3. Workflow `Pages` проверяет PR без публикации. Push в `main`, ежечасный запуск
   (в 17 минут каждого часа UTC) или ручной запуск с `main` проверяет файлы, перечитывает
   внешние descriptor-ы и публикует `dist/` через Pages environment.
4. После успешного deployment проверить сайт, `catalog.json`, descriptor и SHA-256
   скачанного ZIP по реальному HTTPS-адресу. Локальная сборка не подтверждает deployment.
   Задача `verify-public` делает это автоматически и открывает реальный сайт в Chromium
   при desktop/mobile-размерах. Все внешние Actions закреплены на конкретных commit SHA.

Workflow не меняет настройки репозитория, не коммитит файлы и не создаёт releases.
Он обращается к одобренным публичным descriptor/ZIP URL. При ошибке валидации
обновление каталога не публикуется.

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
