# Обновления ALink VPN через GitHub Releases

Встроенный адрес манифеста — [alink-update.json](https://github.com/hakerhamann/Alink_VPN/releases/latest/download/alink-update.json). Публичные файлы доступны без аккаунта и токена. GitHub перенаправляет запросы на конкретный выпуск и хранилище файлов по HTTPS.

## Подготовить выпуск

1. Увеличьте код версии в `nb4a.properties` и обновите `CHANGELOG.md`. Соберите и подпишите APK для ARM64, ARMv7 и x86_64 прежним ключом. См. [сборку и подпись](BUILD.md).
2. Создайте тег `vMAJOR.MINOR.PATCH` с исходниками сборки. Сгенерируйте манифест с адресами APK этого тега.
3. Опубликуйте стабильный выпуск с подписанным манифестом и тремя APK. Проверьте анонимную загрузку файлов и сверку SHA-256.

Для каталога `$bundle` с подписанными APK и тега `$tag`:

```sh
python3 scripts/release_manifest.py \
  --base-url "https://github.com/hakerhamann/Alink_VPN/releases/download/$tag" \
  --build-tools "$ANDROID_HOME/build-tools/36.0.0" \
  --signer "$(cat release/apk-signer.sha256)" \
  --key "$ALINK_MANIFEST_KEY_FILE" --passfile "$ALINK_MANIFEST_PASSPHRASE_FILE" \
  --public-key release/manifest-public.b64 --notes "$release_notes" \
  --output "$bundle" "$bundle"/ALink-VPN-*.apk
gh release create "$tag" --verify-tag --latest --notes-file "$release_notes" \
  "$bundle"/ALink-VPN-*.apk "$bundle/alink-update.json"
```

Приложение проверяет ECDSA-подпись манифеста, код версии и ABI. Перед системным подтверждением оно сверяет SHA-256, размер, пакет, код версии и сертификат APK. Версии до 0.10.12 загружали манифест со старого канала. Первый переход на Releases с 0.10.11 выполняется установкой нового APK поверх приложения.
