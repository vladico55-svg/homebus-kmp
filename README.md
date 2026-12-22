# Домой на автобусе — новая версия

Спокойный попутчик по общественному транспорту Израиля: одно касание до дороги домой, честное «когда выходить» и ведение по шагам до двери. Работает без интернета, без рекламы и без регистрации.

## Как устроено

| Часть | Где | Что внутри |
| --- | --- | --- |
| Экраны | `shared/…/ui` | Compose Multiplatform, дизайн-система в `Theme.kt` и `Components.kt` |
| Состояние | `shared/…/state` | `AppModel` — единственное место, где что-то меняется |
| Маршруты | `shared/…/core` | RAPTOR, пешие пути A*, ведение в пути; ничего не знает о телефоне |
| Данные | `shared/…/data` | расписание, пешеходная сеть, адреса |
| Телефон | `shared/…/platform` | карта, место, уведомления, вибрация — отдельно для каждой системы |
| Запуск Android | `androidApp` | одно окно и значок |

Данные готовит [homebus-data](https://github.com/vladico55-svg/homebus-data).

## Проверки

    bash tools/fetch-data.sh data
    HOMEBUS_DATA=$PWD/data ./gradlew :shared:jvmTest

Снимки экранов появятся в `shared/build/screens`. На GitHub при каждом изменении то же самое плюс живой прогон в эмуляторе.

Карта © OpenStreetMap, Protomaps. Шрифт Rubik (OFL). Значки Material Symbols (Apache 2.0).
