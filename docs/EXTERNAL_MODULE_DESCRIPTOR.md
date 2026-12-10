# External `module.json` format

An external module keeps its archive and descriptor under the publisher's control.
The repository records an approved raw GitHub URL in `module-sources.json`; every
hour, and after changes are merged to `main`, Pages fetches the descriptor and ZIP,
validates both as data, and publishes the resulting catalog. Module code is never
executed by this process.

Host the descriptor at a stable URL such as
`https://raw.githubusercontent.com/author/repository/main/module.json`. Keep the
descriptor URL stable after approval. Publish the ZIP at a direct GitHub Release
download URL and update `archiveSha256` whenever its bytes change.

```json
{
  "id": "dev.author.example",
  "name": "Example module",
  "description": "A short description",
  "version": "1.0.0",
  "versionCode": 1,
  "apiVersion": 1,
  "entrypoint": "dev.author.example.Module",
  "targetPackages": ["com.zhiliaoapp.musically"],
  "downloadUrl": "https://github.com/author/repository/releases/download/v1.0.0/module.zip",
  "archiveSha256": "REPLACE_WITH_SHA256_OF_EXACT_ZIP_BYTES",
  "summary": "A catalog-card summary",
  "type": "Загрузки",
  "tags": ["example", "downloads"],
  "license": "AGPL-3.0; retain upstream attribution",
  "testingAndLimitations": "Tested on TikTok 48.0.4; device limitations go here",
  "authorName": "Example author",
  "authorUrl": "https://github.com/author",
  "sourceUrl": "https://github.com/author/repository/tree/v1.0.0",
  "changelog": "Initial release",
  "iconUrl": "https://example.org/icon.png",
  "screenshots": ["https://example.org/screenshot.png"]
}
```

Required fields are the eight fields of the archive's own `module.json`, plus
`downloadUrl`, `archiveSha256`, `summary`, `type`, `tags`, `license`,
`testingAndLimitations`, `authorName` and `sourceUrl`. Optional fields are
`authorUrl`, `iconUrl`, `screenshots` and `changelog`. Remove
optional fields you do not use. Replace the hash placeholder with the lowercase
output of `sha256sum module.zip`.

A legacy `compatibility` object is still accepted in existing descriptors so
their refresh keeps working, but it is never published: the catalog does not
bind modules to specific TikTok or Android versions.

`type` must resolve to an existing category in `site/module-categories.json`:
`Интерфейс`, `Лента и поиск`, `Загрузки`, `Регион` or `Публикации`.
The registry also lists accepted English aliases and stable IDs; for example,
`Interface` and `interface` resolve to `Интерфейс`. Labels are normalized for
display, so aliases never create duplicate website filters.

Select the matching **Module category** in the issue form. The bot rejects unknown
categories and a mismatch between the issue selection and descriptor `type`
before downloading the archive or registering its source. It explains the error
and does not create a PR; edit and save the issue to retry. The bot checks declared
metadata; maintainers review whether the category actually describes the code.
New categories require a reviewed change to the registry, the issue form, and
the author guide; tests enforce that their category lists agree.

The downloaded ZIP must contain only root-level `module.json`, `classes.dex`, and
optional `default-config.txt`. Its inner `module.json` must exactly match the
descriptor's eight manifest fields. ZIP SHA-256 is checked over the exact bytes.
The module must target TikTok only.

After the source URL is approved, the publisher may update this descriptor without
submitting a new issue. Each refresh rejects an ID change, a version rollback, or
different ZIP bytes under the same `versionCode`. New versions need a strictly
larger `versionCode`; publication of those versions is automatic. Updating or
transferring the descriptor URL requires maintainer review.
