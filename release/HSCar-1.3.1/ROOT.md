# HSCar на других устройствах: совместимость и root

Установщик HSCar проверен на одной прошивке: `qti/sdm660_64`, `SC218-T6.00.05`. Ниже — как понять, подойдёт ли другой бокс,
и как получить root для расширенного режима, если установщик его не поддерживает.

> **Важно.** Root **не делает** HSCar совместимым с любым боксом. Главное условие — ключ подписи прошивки, и его root не меняет.

## 1. Главное условие: прошивка подписана тестовым ключом AOSP

HSCar — системное приложение (`android.uid.system`). Android устанавливает такое приложение только если оно подписано тем же
ключом, что и прошивка. HSCar подписан публичным тестовым ключом AOSP. Многие китайские CarPlay/Android-боксы собраны на этом
ключе, но не все.

Проверка (нужен компьютер с adb; на боксе включите «Отладку по USB» в настройках Android для разработчиков):

```bash
adb shell getprop ro.build.tags
```
`test-keys` — почти наверняка подходит. `release-keys` — ещё ничего не значит (у проверенного бокса тоже `release-keys`), смотрите
сертификат:

```bash
adb pull /system/framework/framework-res.apk
```
```bash
keytool -printcert -jarfile framework-res.apk | grep SHA256
```
Подходит, если SHA-256 равен
`C8:A2:E9:BC:CF:59:7C:2F:B6:DC:66:BE:E2:93:FC:13:F2:FC:47:EC:77:BC:6B:2B:0D:52:C1:1F:51:19:2A:B8`.

Если сертификат другой — HSCar на этом боксе не установится (`INSTALL_FAILED_SHARED_USER_INCOMPATIBLE`), и root тут не поможет:
подписать HSCar ключом производителя может только производитель. Для таких боксов нужна отдельная урезанная версия без системных
прав (в планах).

## 2. Что ещё нужно установщику

| Проверка | Команда | Нужно |
|---|---|---|
| Android 13 | `adb shell getprop ro.build.version.sdk` | `33` (на других версиях HSCar не проверялся) |
| adb с правами root | `adb shell id -u` | `0` |
| A/B-разделы | `adb shell getprop ro.boot.slot_suffix` | `_a` или `_b` |
| Загрузчик разблокирован | `adb shell getprop ro.boot.verifiedbootstate` | `orange` |

- **Лаунчер** установщик ставит при первых двух пунктах.
- **Расширенный режим** (Magisk) — только на проверенной прошивке. На других он сообщит «не проверен» и поставит один лаунчер.

Если `id -u` не `0` (adb без root), установщик сейчас не работает — даже при подходящей подписи. Тогда либо получите root
(раздел 3) и поставьте HSCar вручную, либо дождитесь поддержки `su` в установщике.

## 3. Root через Magisk на другом боксе (для опытных)

Это перепрошивка загрузочного раздела. Неверный образ — бокс не загрузится; восстановление требует компьютера и навыков.
Всё — на ваш риск, гарантия производителя пропадёт.

**Что нужно:** разблокированный загрузчик, образ `boot` **именно вашей** прошивки и способ записать его обратно.

### 3.1. Загрузчик

```bash
adb shell getprop ro.boot.verifiedbootstate
```
- `orange` — разблокирован, можно продолжать.
- `green` — заблокирован. Разблокировка обычно: `adb reboot bootloader`, затем `fastboot flashing unlock`. **Она стирает все данные
  бокса.** У многих боксов fastboot закрыт производителем — тогда root этим способом получить нельзя.

### 3.2. Образ boot

Возьмите образ из полной прошивки производителя (`boot.img` в архиве обновления или `payload.bin` — распаковывается
`payload-dumper-go`) **той же версии**, что стоит на боксе (`adb shell getprop ro.build.display.id`).

Если adb уже с root (как на проверенном боксе), образ можно снять с самого бокса:
```bash
adb shell getprop ro.boot.slot_suffix
```
```bash
adb shell dd if=/dev/block/by-name/boot_b of=/data/local/tmp/boot_b.img
```
```bash
adb pull /data/local/tmp/boot_b.img
```
(подставьте свой слот вместо `_b`). **Сохраните этот файл** — это ваш путь назад.

### 3.3. Патч

1. Установите официальный Magisk: [github.com/topjohnwu/Magisk/releases](https://github.com/topjohnwu/Magisk/releases). Только оттуда.
2. Скопируйте `boot.img` на бокс: `adb push boot_b.img /sdcard/Download/`.
3. Magisk → «Установить» → «Выбрать и пропатчить файл» → `boot_b.img`. Получится `/sdcard/Download/magisk_patched-….img`.
4. Заберите его: `adb pull /sdcard/Download/magisk_patched-XXXXX.img` (имя — из сообщения Magisk).

### 3.4. Запись

Через fastboot (если доступен):
```bash
adb reboot bootloader
```
```bash
fastboot flash boot_b magisk_patched-XXXXX.img
```
```bash
fastboot reboot
```
Или, если adb с root, — с самого бокса:
```bash
adb push magisk_patched-XXXXX.img /data/local/tmp/
```
```bash
adb shell dd if=/data/local/tmp/magisk_patched-XXXXX.img of=/dev/block/by-name/boot_b
```
```bash
adb reboot
```
Слот — активный (`ro.boot.slot_suffix`). Записали не в тот — бокс загрузится со старого, ничего не сломается.

### 3.5. Откат

Тем же способом запишите сохранённый исходный `boot_b.img`. Если бокс не загружается — `fastboot flash boot_b boot_b.img`
(если fastboot доступен) или прошивка производителя его штатным инструментом.

### 3.6. Обновления по воздуху

Обновление системы перезапишет `boot` и снимет Magisk, а иногда и HSCar перестанет работать на новой прошивке. Перед
обновлением удалите HSCar (`Uninstall-HSCar`), после — проверьте совместимость заново.

## 4. HSCar после root

1. Поставьте лаунчер (на подходящей прошивке):
```bash
adb install -r HSCar-1.3.1.apk
```
```bash
adb shell cmd package set-home-activity ru.tbox.lite/.MainActivity
```
2. Скрипт для троттлинга, ядер и savelog после перезагрузки:
```bash
adb push installer/payload/tbox-boot.sh /sdcard/Download/
```
```bash
adb shell su -c "mkdir -p /data/adb/service.d && cp /sdcard/Download/tbox-boot.sh /data/adb/service.d/ && chmod 755 /data/adb/service.d/tbox-boot.sh"
```
3. Перезагрузите и включите нужное в «HSCar → Производительность».

Скрипт ищет датчик `quiet-therm-step` и `core_ctl` большого кластера — на SoC, отличных от SDM660, их может не быть; тогда эти
пункты просто ничего не изменят. Пороги на другом железе подбирайте осторожно, следя за температурой в том же разделе.

## Если ваш бокс подошёл

Напишите модель, `ro.build.display.id` и результат проверок из разделов 1–2 — прошивку можно будет добавить в список проверенных
для автоматического расширенного режима.
