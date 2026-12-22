# 0.10.25 — эксперимент YouTube Shorts

Проверить YouTubeFallbackTest и итоговый маршрут на Android. На Samsung Galaxy S22 Ultra сравнить 0.10.24 и 0.10.25 в AUTO на том же профиле VLESS TCP TLS. Проверить совпадение пакета и домена, отказ UDP/443, последующий TCP и время первого кадра. Физический тест ожидается.

# MASQUE CONNECT-IP

## Проверки

- JVM: смешанный список профилей в обычном тексте и Base64, импорт JSON, восстановление сохранённого профиля, генерация конфигураций выбранного профиля и автовыбора. Тесты правил ALink проверяют списки приложений и разделение сайтов и DNS в браузерном режиме.
- Linux: закреплённое ядро проверено через HTTP/3 с аутентификацией, TCP HTTPS, DNS и отдельным UDP STUN-запросом. Два контрольных назначения прошли через разные действующие выходы.
- Android: проверочная сборка ARM64 имеет отдельный идентификатор приложения. В Cloud не удалось запустить эмулятор без KVM. На физическом устройстве проверки не проводились.
- Кандидат 0.10.18 собран для ARM64, ARMv7 и x86_64 с идентификатором штатного приложения. Прошли 55 JVM-тестов и lint релизной сборки. Парсер релизной сборки прочитал действующий ответ BAZA и восстановил профиль MASQUE вместе с 14 прежними профилями. APK подготовлены до подписи.

## Tests

- JVM: mixed plain-text and Base64 subscriptions, JSON import, profile reload, and config generation for a selected profile and automatic selection. ALink policy tests verify app inclusion and browser site and DNS routing rules.
- Linux: the pinned core was exercised over HTTP/3 with authentication, TCP HTTPS, DNS, and a separate UDP STUN request. Two test destinations used different existing egress routes.
- Android: the ARM64 test APK uses a separate application ID. The Cloud emulator requires KVM. No physical device testing was performed.
- The 0.10.18 candidate was built for ARM64, ARMv7, and x86_64 with the production application ID. All 55 JVM tests and release lint passed. The release parser read the live BAZA response and reloaded the MASQUE profile alongside the 14 existing profiles. The APKs await signing.

## 0.10.19 · 5806a5c

- Прошли 58 тестов JVM и Android Lint Vital. Тесты охватывают группы, ограничение списка серверов при повторном ранжировании, счётчики и параметры конфигурации ядра.
- На эмуляторе x86_64 с Android 8.0 установка через adb поверх 0.10.18 сохранила два тестовых профиля и настройку. Проверены навигация, сворачивание групп, восстановление выбранной группы при перезапуске, отключение и повторный запуск опроса, остановка при уходе с экрана.
- При проверке первого кандидата Android зарегистрировал ANR при открытии SQLCipher из настроек журнала. После переноса чтения с основного потока повторная проверка навигации и опроса прошла без ANR.
- WorkManager зарегистрировал фоновую проверку каждые 6 часов. Канал GitHub Releases без авторизации вернул подписанный манифест и три проверенных APK. Фоновая установка следующей версии и работа с реальными серверами на физическом телефоне не проверялись. Название группы YouTube не гарантирует отсутствие рекламы.

### Verification

- All 58 JVM tests and release lint passed. Tests cover server groups, scoped reranking, probe counts and generated core settings.
- An x86_64 Android 8.0 emulator retained two synthetic profiles and a setting after an adb upgrade from 0.10.18. Navigation, collapse, group persistence across restarts, disabled polling, repeated checks and stopping on exit passed.
- The first candidate hit an ANR opening SQLCipher for log settings. The final run after moving that read off the service main thread had no ANR.
- WorkManager scheduled a six-hour interval. Anonymous downloads of the signed GitHub Releases manifest and three APKs passed verification. A future background update and real servers on a physical phone remain untested. The YouTube group name does not guarantee ad-free playback.

## 0.10.20 · 4322cff

- Прошли 58 тестов JVM и Android Lint Vital. Проверены приоритет «Запрет2» над CDN и прямым выходом, русские и латинские варианты, исключение «Запрет20».
- После R8 и сокращения ресурсов подписанный ARM64 APK уменьшился с 45 573 932 до 40 392 084 байт. Нативные библиотеки всех трёх ABI побайтно совпали с 0.10.19.
- На чистом Android 8.0 x86_64 проверены один экран приветствия без показа главной, переход к подпискам, своё и стандартное имя, повторный импорт и нажатие кнопки обновления. Адреса тестовые, успешная загрузка подписки с сервера не проверялась.
- На другом эмуляторе установка поверх 0.10.19 через adb сохранила ID двух тестовых профилей и контрольную настройку. Проверены запуск 38000 и карточка с синтетическими данными о трафике, сроке и протоколах. При загрузке эмулятора были ANR системы и 0.10.19 до установки кандидата. Проверка карточки повторена после закрытия системных предупреждений. Физический телефон, воспроизведение YouTube и реальные маршруты не проверялись.
- Из GitHub Releases без авторизации скачаны стабильный манифест и три APK. Проверены ECDSA, сертификаты APK, SHA-256 и побайтное совпадение файлов.

### Verification

- All 58 JVM tests and Android Lint Vital passed. Zapret2 labels override CDN and direct detection, with Cyrillic, Latin and negative examples.
- R8 and resource shrinking reduced the signed ARM64 package from 45,573,932 to 40,392,084 bytes. All three ABIs retained byte-identical native libraries.
- Clean Android 8.0 x86_64 testing covered single-screen onboarding, direct navigation to subscriptions, custom and default names, reimport and tapping refresh. Synthetic endpoints did not test a live subscription download.
- A separate emulator retained two fixture profile IDs and a saved preference after an adb upgrade from 0.10.19. Verified launch of code 38000 and the quota, expiry and protocol breakdown on a synthetic card. System and 0.10.19 ANRs occurred during emulator boot before installing the candidate. The card was checked again after dismissing system alerts. No physical phone, live routes or YouTube playback were tested.
- Anonymous downloads from GitHub Releases matched the signed manifest and three local APKs byte for byte. Verified ECDSA, signing certificates and SHA-256.

## 0.10.21 · b174c1e

- Прошёл 61 тест JVM и Android Lint Vital. Установка подписанного APK через adb поверх 0.10.20 на Android 8.0 x86_64 сохранила идентификаторы двух профилей и настройку автовыбора. До обновления на загруженном эмуляторе зависали System UI и фоновый процесс 0.10.20.
- Два прогона на 39000 подтвердили показ группы на главной, сворачивание и раскрытие «Универсальных» при изменении результата между нажатием и отпусканием, записи журнала и отступы между кнопками. Состояния проверки и загрузки имитировались.
- Из сохранённых счётчиков перенесены 60 МиБ Trojan и 116 МиБ VLESS. Экран показал 63 и 122 МБ после округления. Учёт времени начался с нуля. Переключение протоколов и параллельный трафик проверены тестами JVM. Физический телефон и рабочий VPN не проверялись.
- Стабильный канал GitHub Releases без авторизации вернул манифест 0.10.21 и три APK. Проверены ECDSA, сертификаты, SHA-256 и побайтное совпадение с локальными файлами.

### Verification

- All 61 JVM tests and Android Lint Vital passed. The signed adb upgrade from 0.10.20 on Android 8.0 x86_64 retained two fixture profile IDs and a saved auto selection preference. System UI and the 0.10.20 background process stalled on the busy emulator before the upgrade.
- Two runs on code 39000 verified the group on Home, collapsing and expanding Universal during a probe event between touch down and release, release history entries and button spacing. Probe and download states were simulated.
- The migrated 60 MiB Trojan and 116 MiB VLESS counters displayed as 63 and 122 MB after rounding. Connection time started at zero. JVM tests covered switching protocols and parallel traffic. No physical phone or live VPN was tested.
- Anonymous downloads of the stable 0.10.21 manifest and three APKs matched local files byte for byte. Verified ECDSA, APK certificates and SHA-256.

## 0.10.22 · проверка исходников до сборки / pre-build checks

- База v0.10.21, b174c1e9. В SQLite проверены четыре начальные настройки и сохранение заданного значения при повторном выполнении INSERT OR IGNORE. Проверены XML, соответствие новых строк RU/EN и аргументов форматирования, история выпусков, версия и часовой интервал в коде.
- JVM-тесты добавлены для Chrome, исключений, правил ядра и счётчиков приложений. Gradle Wrapper остановился до запуска тестов с UnknownHostException для services.gradle.org. В окружении отсутствуют Android SDK и собранное ядро. APK, Lint и Android не проверялись.
- Перед выпуском проверить Chrome и Firefox с ChatGPT и видео YouTube в автоматическом режиме, исключения и прямые домены, чистую установку и обновление с сохранением настроек, каналы уведомлений, WorkManager и накопление статистики двух приложений. Замеры активных соединений могут пропускать короткие передачи.

- Based on v0.10.21, b174c1e9. Checked the four initial settings and preservation of an existing override in SQLite, XML parsing, RU/EN format arguments, release history, version and hourly scheduling code.
- Added JVM coverage for Chrome routing, exclusions, generated rules and app counters. Gradle stopped before tests with UnknownHostException for services.gradle.org. Android SDK and the core were unavailable. APK, lint and device checks remain pending.
- Before release, test ChatGPT and YouTube playback in Chrome and Firefox, routing exceptions, fresh install and upgrade, notification channels, WorkManager and two-app statistics. Active connection sampling can miss short transfers.

## 0.10.23 — AUTO, Chrome / Firefox

Тестовая сборка 84187ec, код 41000. Публичный канал не менялся.
В AUTO только выбранные Chrome и Firefox получают прямой маршрут к 31 суффиксу
из BrowserSites.localServices. Сайт видит адрес сети телефона. За границей это
может быть иностранный адрес. Приложение не скрывает наличие интерфейса VPN.
Другие назначения идут в общий профиль с разделением на VPS. Полная серверная
таблица в проект не входит. Неизвестный SNI не даёт разрешения на DIRECT.
Скрытый ECH домен, общий IP или повторное использование соединения могут
сделать отдельный запрос неразличимым. DNS остаётся в туннеле.
Ручные исключения приложений имеют приоритет.

Release build 84187ec passed all 66 JVM tests and vital lint. The Android 8
x86_64 emulator upgraded from 40000 to 41000, retained two synthetic profiles
and AUTO, and detected Firefox 162.0.1 and Chrome 69.0.3497.100.
The isolated sing-box model used two browser tags and one control tag, 38
hosts per tag. Of 228 initial TLS/QUIC exchanges, 84 went to the local
direct receiver, 129 to the profile receiver and 15 Chrome QUIC requests
were rejected. 114 further TCP probes split the ClientHello after byte 7.
These tests do not establish actual egress country, HTTP/3 fallback, modern
Chromium compatibility, leak resistance on network failure, media playback
or access to production websites. No VPS settings were changed.
For rollback restore a pre-test emulator snapshot or issue a corrective
build from 0.10.22 signed with the same certificate and versionCode > 41000.
Do not uninstall the app to downgrade if profiles must be retained.
