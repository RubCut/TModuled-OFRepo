# Публикация модулей через Issues

1. Автор заполняет [форму](https://github.com/RubCut/TModuled-OFRepo/issues/new?template=module.yml):
   публичная ссылка на `module.json` (`raw.githubusercontent.com`). Descriptor включает
   ZIP URL и SHA-256, module manifest, карточку, лицензию, сведения о проверках и
   ограничениях, автора и исходники. Только TikTok; см. [формат descriptor](EXTERNAL_MODULE_DESCRIPTOR.md).
2. **Module submission bot** автоматически запускается на открытие, редактирование,
   повторное открытие issue и добавление label `module-submission`. Descriptor скачивается
   только с `raw.githubusercontent.com`, ZIP — с публичных GitHub Release/
   вложений issue; каждый redirect проверяется, действуют лимит 64 MiB, таймауты и
   ограничение перенаправлений. В импортёре нет токена GitHub.
3. Сверяются SHA-256 точных ZIP-байтов, все manifest-поля, DEX, API 1 и цель
   `com.zhiliaoapp.musically`. PR добавляет разрешённый descriptor URL и provenance в
   `module-sources.json`; ZIP не копируется в репозиторий. Исходники и DEX не исполняются.
4. Бот запускает тесты и сборку каталога/сайта. При успехе создаёт PR из ветки
   `submission/issue-<number>-<run>-<attempt>` и пишет ссылку в issue. При ошибке
   сообщает причину. Один комментарий обновляется без спама; исправление формы
   вызывает повторную проверку. Одинаковые события не создают второй PR.
5. При изменении заявки прежний PR закрывается и готовится новый, чтобы старое
   одобрение не переносилось на другие данные. Если заявка закрыта или label снят,
   открытые PR бота закрываются. Перед созданием PR бот заново читает issue и
   отбрасывает устаревший результат, если форма изменилась во время проверки.
6. Сопровождающий проверяет исходники, происхождение, лицензию, работу с данными
   и соответствие ZIP, затем одобряет и сливает PR. Проверка формата и SHA-256
   не заменяет review кода. Автоматического merge нет. `Closes #…` закрывает issue.
7. После слияния Pages при каждом push в `main` и каждый час заново загружает
   одобренный descriptor и ZIP,
   проверяет хеш, manifest, TikTok target и монотонность versionCode, затем обновляет
   каталог. Непроверенный URL не может добавить новый ID. Обновления с уже одобренного
   URL публикуются автоматически; автор отвечает за его безопасность и доступность.

Для уже открытой заявки или повторной проверки без изменения формы:
**Actions → Module submission bot → Run workflow → issue_number**.
Обычному автору Actions запускать не нужно. Для немедленного обновления каталога
сопровождающий может запустить workflow `Pages` вручную.

Workflow всегда использует скрипты из `main`, а не из заявки. Текст issue и ошибки
передаются через JSON/аргументы, не подставляются в shell. Токен доступен только
шагам чтения issue и публикации PR/комментария. Бот не редактирует чужие PR.
PR от `GITHUB_TOKEN` не запускает новый workflow автоматически: проверки уже
выполнены ботом, а Pages повторяет их после merge.

Если GitHub запрещает Actions создавать PR, включите
**Settings → Actions → General → Workflow permissions → Allow GitHub Actions
to create and approve pull requests**. Это разрешает создание PR, но бот
не использует одобрение от своего имени и не сливает изменения.

Локальная альтернатива для сопровождающего:

```sh
gh issue view 123 --repo RubCut/TModuled-OFRepo \
  --json number,title,body,url,author,updatedAt,labels,state > /path/to/issue.json
python3 scripts/import_issue.py --issue-json /path/to/issue.json \
  --report /path/to/report.json
npm test
npm run build
```

После проверки создайте PR с `Closes #123`. Не выдавайте локальные/JVM/статические
проверки за работу на телефоне.
