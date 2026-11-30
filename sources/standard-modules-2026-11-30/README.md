# Исходники стандартных модулей

Снимок локального проекта [TikTok Moduled](https://github.com/RubCut/TIkTok-Moduled)
от 2026-11-30. Включает ещё не закоммиченные изменения: ссылка на старый `main`
не заменяет этот снимок. Исходный проект не изменялся при переносе.

Включены **region-module**, **always-on-banner-module** и **ad-block-module**.
Clipboard, Sample и In-app manager не входят ни в снимок, ни в каталог.
`module-api` — compile-only контракт, `core` — валидаторы для проверок; это не
дополнительные модули магазина. Менеджер, runtime, патчер, APK и пользовательские
настройки сюда не копировались.

## Сборка

JDK 17, Gradle 8.11.1 через wrapper, Android SDK Platform 35 и Build Tools с D8.
Задайте `ANDROID_HOME`. Зависимости тестов: JUnit 4.13.2,
для ad-block также dexlib2 2.5.2 и Guava 33.3.1-android.
В этой версии сборки не используются AGP, Kotlin или APK-приложения.

```sh
./gradlew --no-daemon --max-workers=1 test \
  :region-module:packageModule \
  :always-on-banner-module:packageModule \
  :ad-block-module:packageModule
```

`--offline` допустим, если wrapper и зависимости уже закешированы.
Результат каждого модуля: `<project>/build/outputs/module-package/<project>.zip`.
Для локальной проверки структуры APK, без установки или запуска на устройстве:

```sh
./gradlew --no-daemon --max-workers=1 \
  :always-on-banner-module:verifyHostApk -PbannerHostApk=/path/to/tiktok.apk \
  :ad-block-module:verifyHostApk -PadsHostApk=/path/to/tiktok.apk
```

ZIP в `modules/` сохраняют первоначальные байты. Их manifest, DEX и конфиг
побайтово совпали с содержимым свежей сборки этого снимка.
Повторная упаковка Gradle может менять метаданные ZIP и, следовательно, SHA-256:
это не основание заменять существующий пакет с тем же versionCode.

## Происхождение и лицензия

Скопированные файлы перечислены с SHA-256 в `source-files.json`.
`build.gradle` и `settings.gradle` в корне — отдельная сборочная обвязка этого
репозитория, остальные перечисленные исходные и сборочные файлы перенесены без изменений.
README этого снимка добавлен при публикации.

Исходный проект содержит [GNU AGPL v3](LICENSE). Авторство исходного проекта и
благодарности upstream сохраняются. Banner и Hide ads следуют идеям/флагам MargyT;
Region использует справочные профили из MargyT. Подробнее:

* [Always on banner](docs/ALWAYS_ON_BANNER_MODULE.md)
* [Hide ads](docs/AD_BLOCK_MODULE.md)
* [Region и благодарности upstream](docs/REGION_MODULE.md)

Upstream MargyT закреплён на commit
`c07936c617c41e37873fe5003a699c98ee3996bc`; его лицензия и дополнительные
условия указаны в документации Region. Перенос не отменяет права и условия
upstream и не является юридическим аудитом.

JVM-тесты и анализ APK не подтверждают работу ART-хуков или пользовательского
интерфейса на устройстве.
