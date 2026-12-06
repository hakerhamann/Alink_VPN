# Сторонние компоненты

ALink VPN распространяется на условиях GNU GPL версии 3. Основа Android-клиента — Throne for Android v2.1.0 (`929beb633bf981bfb25e1b342b97286927ebd87b`). Сведения об авторах и полный текст лицензии входят в дистрибутив. Изменения ALink VPN сохраняются в истории Git. [Throne for Android](https://github.com/throneproj/ThroneForAndroid/tree/929beb633bf981bfb25e1b342b97286927ebd87b)

| Компонент | Лицензия и версия |
|---|---|
| ThroneCore | GPLv3, `46b2645b5d41a4c2be9217aff37549b528c98a13`. |
| Throne sing-box | GPLv3, `d1ea6bc3293e`, зафиксирован в `Throne/core/go.mod`. |
| Throne Xray-core | MPL 2.0, `eea0cb078b79`, зафиксирован в `Throne/core/go.mod`. |
| Throne wireguard-go и код AmneziaWG | MIT, `d7dafa30c13f`. Уведомления находятся в исходниках модуля. |
| Noto Sans | SIL Open Font License 1.1. Текст приложен. |
| SQLCipher for Android | Лицензия Zetetic с условиями BSD, 4.20.0. Текст приложен. |
| AndroidX, Material, ZXing, Kotlin и другие JVM-зависимости | Версии закреплены в Gradle. Метаданные и лицензии входят в артефакты соответствующих проектов. |

Рецепт архива исходников входит в `scripts/source_archive.sh`. Точные модули движка и их контрольные суммы — `Throne/core/go.mod` и `Throne/core/go.sum` в архиве. Оригинальные уведомления доступны вместе с исходниками компонентов. [ThroneCore](https://github.com/throneproj/Throne/tree/46b2645b5d41a4c2be9217aff37549b528c98a13)

Перед публичной раздачей архив и сопровождающие материалы должны соответствовать тому же коммиту, который собрал APK. Решение о доступности страницы релиза независимо от настроек приватности репозитория.
