# HSCar Launcher — исходники (`ru.tbox.lite`)

Описание проекта, сборка и установка — в [README.md](../README.md) в корне репозитория.

| Класс | Назначение |
|---|---|
| `MainActivity` | Главная из трёх зон (живое окно / виджет / значок) и список приложений |
| `DockService` | Боковая панель поверх всех приложений, жесты, шторка, сдвиг области приложений |
| `LiveView` | Живое окно: VirtualDisplay + зеркало, пересылка касаний |
| `RecentsActivity` | Открытые приложения |
| `SettingsActivity` | Настройки: интерфейс и система |
| `Theme`, `ThemeAuto` | Цвета тем; расписание и восход/закат (NOAA, на устройстве) |
| `ThermalCtl`, `PerfCtl` | Пороги троттлинга, core_ctl, savelog (значения `persist.tbox.*`, применяет скрипт Magisk) |
| `HomeCtl`, `NavHide` | Лаунчер по умолчанию; установка и включение оверлеев |
| `Hidden` | Обёртки скрытых API (StatusBarManager, DisplayAreaOrganizer, задачи) |

Подпись — платформенный ключ AOSP (`keys/platform.jks`, создаётся `tools/make_platform_keystore.sh`).
