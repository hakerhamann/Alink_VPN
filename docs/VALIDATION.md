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
