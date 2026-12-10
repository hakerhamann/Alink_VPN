# MASQUE CONNECT-IP

## Проверки

- JVM: смешанный список профилей в обычном тексте и Base64, импорт JSON, восстановление сохранённого профиля, генерация конфигураций выбранного профиля и автовыбора. Тесты правил ALink проверяют списки приложений и разделение сайтов и DNS в браузерном режиме.
- Linux: закреплённое ядро проверено через HTTP/3 с аутентификацией, TCP HTTPS, DNS и отдельным UDP STUN-запросом. Два контрольных назначения прошли через разные действующие выходы.
- Android: проверочная сборка ARM64 имеет отдельный идентификатор приложения. В Cloud не удалось запустить эмулятор без KVM. На физическом устройстве проверки не проводились.

## Tests

- JVM: mixed plain-text and Base64 subscriptions, JSON import, profile reload, and config generation for a selected profile and automatic selection. ALink policy tests verify app inclusion and browser site and DNS routing rules.
- Linux: the pinned core was exercised over HTTP/3 with authentication, TCP HTTPS, DNS, and a separate UDP STUN request. Two test destinations used different existing egress routes.
- Android: the ARM64 test APK uses a separate application ID. The Cloud emulator requires KVM. No physical device testing was performed.
