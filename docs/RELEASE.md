# Обновления ALink VPN через GitHub Pages

Приложение загружает список обновлений по адресу [alink-update.json](https://hakerhamann.github.io/Alink_VPN/alink-update.json). По этому адресу публикуются установщики, подписанный манифест, контрольные суммы и соответствующий архив исходников. Репозиторий `hakerhamann/Alink_VPN` остаётся приватным. Для такого канала тариф GitHub должен разрешать Pages для приватного репозитория.

## Включить канал

1. Добавьте workflow **Release to GitHub Pages** в основную ветку через предложенный pull request.
2. В [настройках Pages](https://github.com/hakerhamann/Alink_VPN/settings/pages) выберите **Build and deployment → Source → GitHub Actions**.
3. В [Actions](https://github.com/hakerhamann/Alink_VPN/actions/workflows/release.yml) запустите **Release to GitHub Pages** из основной ветки. Для версии 0.2.1 укажите `pages-bundle/v0.2.1` в поле `bundle_ref`.
4. Проверьте, что манифест и ссылки на APK отвечают HTTP 200 по HTTPS. В приложении откройте «Проверить обновления». Android запросит разрешение на установку от ALink и подтверждение обновления.

Workflow проверяет подпись JSON закреплённым ключом и сверяет имя пакета, версию, архитектуру, размер, SHA-256 и сертификат каждого APK. APK и архив исходников публикуются одним развёртыванием. Ключи подписи остаются в локальном хранилище владельца.

## Подготовить следующую версию

1. Обновите `nb4a.properties` и `CHANGELOG.md`. Код версии должен быть больше предыдущего. Соберите и подпишите APK для ARM64, ARMv7 и x86_64, используя тот же установочный ключ. См. [сборку и подпись](BUILD.md).
2. Сформируйте архив исходников из того коммита, из которого собраны APK. Передайте его генератору манифеста вместе с готовыми APK.
3. Загрузите файлы из проверенного каталога в отдельную приватную ветку `pages-bundle/vMAJOR.MINOR.PATCH`. Запустите workflow с этой веткой.

Пример для подготовленных установщиков в `$bundle`. Переменная `revision` указывает на коммит сборки, `version` содержит номер версии, а пути к ключу манифеста и файлу его пароля передаются через переменные окружения.

```sh
scripts/source_archive.sh "$bundle/ALink-VPN-sources.tar.gz" "$revision"
git show "$revision:CHANGELOG.md" > "$release_notes"
python3 scripts/release_manifest.py \
  --base-url https://hakerhamann.github.io/Alink_VPN \
  --build-tools "$ANDROID_HOME/build-tools/36.0.0" \
  --signer "$(cat release/apk-signer.sha256)" \
  --key "$ALINK_MANIFEST_KEY_FILE" --passfile "$ALINK_MANIFEST_PASSPHRASE_FILE" \
  --public-key release/manifest-public.b64 --notes "$release_notes" \
  --source "$bundle/ALink-VPN-sources.tar.gz" \
  --output "$bundle" "$bundle"/ALink-VPN-*.apk
python3 scripts/verify_pages_bundle.py \
  --bundle "$bundle" --output "$site" --version "$version" \
  --base-url https://hakerhamann.github.io/Alink_VPN \
  --build-tools "$ANDROID_HOME/build-tools/36.0.0" \
  --signer-file release/apk-signer.sha256 --public-key release/manifest-public.b64
```

В `alink-update.json` хранятся полезная нагрузка и её подпись ECDSA P-256 с SHA-256. Приложение проверяет HTTPS, подпись манифеста, SHA-256 установщика, сертификат установленного приложения и код версии. Манифест совместим с 0.1.0 и 0.2.0. В 0.2.1 добавлена ручная проверка на главном экране. Автоматическая проверка работает по расписанию, если Android разрешил приложению показывать уведомления.
