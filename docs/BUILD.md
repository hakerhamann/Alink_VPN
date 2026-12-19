# Воспроизводимая сборка

Требуются JDK 17, Go 1.27.4, Git, Python 3.11+, Android SDK Platform 36, Build Tools 36.0.0 и NDK 28.2.13676358. Установите SDK из официального Android SDK Manager и задайте `ANDROID_HOME`. Android рассчитан на API 26 и новее. Целевая версия — API 36.

```sh
sdkmanager 'platforms;android-36' 'build-tools;36.0.0' 'ndk;28.2.13676358'
scripts/build-core.sh
nkmr_minify=1 ./gradlew :app:testOssReleaseUnitTest :app:assembleOssRelease
```

`nb4a.properties` закрепляет коммит ThroneCore. `scripts/build-core.sh` собирает JNI для трёх ABI и схему sing-box штатными скриптами Throne. Можно передать чистый checkout закреплённого коммита через `ALINK_THRONE_DIR`. Go использует контрольные суммы модулей. Gradle Wrapper сверяет SHA-256 дистрибутива.

В релизной сборке R8 удаляет неиспользуемый код, а Android Gradle Plugin сокращает ресурсы. Сохраняйте правила для JNI и классов профилей, которые загружаются по имени.

Итоги сборки находятся в `app/build/outputs/apk/oss/release`. При отсутствии настроенного ключа Gradle формирует unsigned APK. Для приёмки подписывайте установщики тем же постоянным ключом, который будет использоваться для будущих обновлений.

```sh
"$ANDROID_HOME/build-tools/36.0.0/apksigner" sign \
  --ks "$ALINK_KEYSTORE_FILE" --ks-key-alias alink-vpn \
  --ks-pass "file:$ALINK_KEYSTORE_PASSPHRASE_FILE" \
  --out ALink-VPN-v0.1.0-arm64-v8a.apk ALink-VPN-v0.1.0-arm64-v8a-unsigned.apk
"$ANDROID_HOME/build-tools/36.0.0/apksigner" verify --verbose --print-certs ALink-VPN-v0.1.0-arm64-v8a.apk
sha256sum ALink-VPN-v0.1.0-arm64-v8a.apk
```

Для переноса процесса сборки владелец хранит зашифрованную резервную копию PKCS#12, отдельного ключа подписи манифеста и обеих парольных фраз в своём хранилище. При продолжении работы используйте эти же ключи. В CI имена секретов и порядок публикации описаны в [инструкции по выпуску](RELEASE.md).
