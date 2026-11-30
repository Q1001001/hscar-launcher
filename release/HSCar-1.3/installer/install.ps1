# HSCar Launcher — установщик для Windows. Запускается из «Install-HSCar-Windows.bat».
#   install.ps1            — установка
#   install.ps1 uninstall  — удаление HSCar и возврат штатного состояния
param([string]$Mode = "install")
$ErrorActionPreference = "Continue"
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$Here = $PSScriptRoot
$Root = Split-Path $Here -Parent
$Dev = "/data/local/tmp/hscar"

function Step($t) { Write-Host ""; Write-Host "> $t" -ForegroundColor White }
function Warn($t) { Write-Host "  $t" -ForegroundColor Yellow }
function Die($t)  { Write-Host ""; Write-Host "X $t" -ForegroundColor Red; Write-Host ""; Read-Host "Нажмите Enter, чтобы закрыть окно"; exit 1 }
function Ask($t)  { $a = Read-Host "  $t [д/н]"; return ($a -match '^[дДyY]') }
function Val($k, $text) { foreach ($l in ($text -split "`n")) { $l = $l.Trim(); if ($l.StartsWith("$k=")) { return $l.Substring($k.Length + 1) } }; return "" }
function Sh($cmd) { $o = & $script:Adb shell $cmd 2>&1 | Out-String; $script:Rc = $LASTEXITCODE; return ($o -replace "`r", "") }
function Show($text) { foreach ($l in ($text -split "`n")) { if ($l -and $l -notmatch '^[A-Z_]+=') { Write-Host $l } } }

$title = if ($Mode -eq "uninstall") { "удаление" } else { "установка" }
$Apk = Get-ChildItem -Path $Root -Filter "HSCar-*.apk" -ErrorAction SilentlyContinue | Sort-Object Name | Select-Object -Last 1
$Ver = if ($Apk) { $Apk.BaseName -replace "^HSCar-", "" } else { "?" }
Write-Host "HSCar Launcher $Ver — $title" -ForegroundColor White

# ---------------------------------------------------------------- adb
Step "Ищу adb"
$Adb = $null
$local = Join-Path $Here "platform-tools\adb.exe"
if (Test-Path $local) { $Adb = $local }
elseif (Get-Command adb -ErrorAction SilentlyContinue) { $Adb = (Get-Command adb).Source }
if (-not $Adb) {
  $url = "https://dl.google.com/android/repository/platform-tools-latest-windows.zip"
  Write-Host "  adb не найден. Скачаю официальный Android SDK Platform-Tools от Google (~7 МБ):"
  Write-Host "  $url"
  Write-Host "  (условия использования: https://developer.android.com/studio/releases/platform-tools)"
  if (-not (Ask "Скачать?")) { Die "Без adb установка невозможна." }
  try {
    [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
    $zip = Join-Path $Here "platform-tools.zip"
    $ProgressPreference = "SilentlyContinue"
    Invoke-WebRequest -Uri $url -OutFile $zip -UseBasicParsing
    Expand-Archive -Path $zip -DestinationPath $Here -Force
    Remove-Item $zip
  } catch { Die "Не удалось скачать или распаковать: $_" }
  $Adb = $local
}
Write-Host "  $Adb"

# ---------------------------------------------------------------- бокс
Step "Подключение к боксу"
Write-Host "  Соедините бокс с компьютером USB-кабелем (бокс питается от этого же кабеля)."
& $Adb start-server 2>&1 | Out-Null
$st = ""
# Бокс — устройство, подключённое по USB (или ANDROID_SERIAL): к adb могут быть подключены и другие устройства по сети.
for ($i = 1; $i -le 90; $i++) {
  $line = & $Adb devices -l 2>$null | Where-Object { if ($env:ANDROID_SERIAL) { $_ -match ("^" + [regex]::Escape($env:ANDROID_SERIAL) + "\s") } else { $_ -match " usb:" } } | Select-Object -First 1
  $parts = if ($line) { @($line -split '\s+') } else { @() }
  $st = if ($parts.Count -ge 2) { $parts[1] } else { "" }
  if ($st -eq "device") { $env:ANDROID_SERIAL = $parts[0]; break }
  if ($st -match "unauthorized" -and ($i % 10) -eq 1) { Warn "Бокс просит разрешить отладку — нажмите «Разрешить» на его экране." }
  if (($i % 15) -eq 1) { Write-Host "  жду бокс… (если долго — другой кабель или порт USB; бокс должен полностью загрузиться)" }
  Start-Sleep -Seconds 2
}
if ($st -ne "device") { Die "Бокс не найден. Проверьте кабель и повторите. Если в «Диспетчере устройств» бокс с жёлтым значком — нужен драйвер ADB (см. INSTALL.md)." }
if ((Sh "id -u").Trim() -ne "0") { Die "adb на этом боксе работает без прав root — такой бокс установщик не поддерживает." }
$Serial = (& $Adb get-serialno | Out-String).Trim()
Write-Host "  бокс подключён ($Serial)"

Step "Копирую файлы на бокс"
Sh "mkdir -p $Dev" | Out-Null
foreach ($f in Get-ChildItem -File (Join-Path $Here "payload")) {
  & $Adb push $f.FullName "$Dev/$($f.Name)" 2>&1 | Out-Null
  if ($LASTEXITCODE -ne 0) { Die "Не удалось скопировать $($f.Name)." }
}
if (-not $Apk) { Die "Не найден HSCar-<версия>.apk рядом с установщиком." }
& $Adb push $Apk.FullName "$Dev/HSCar.apk" 2>&1 | Out-Null
if ($LASTEXITCODE -ne 0) { Die "Не удалось скопировать $($Apk.Name)." }
# Файлы, сохранённые в Windows, могут прийти с CRLF — скрипт на боксе должен быть с LF.
Sh "for f in $Dev/setup.sh $Dev/tbox-boot.sh; do tr -d '\r' < `$f > `$f.t && mv `$f.t `$f; done" | Out-Null
$Info = Sh "sh $Dev/setup.sh check"
$Magisk = Val "MAGISK" $Info; $Tested = Val "TESTED" $Info; $Slot = Val "SLOT" $Info
Write-Host "  прошивка $(Val 'BUILD' $Info), Android SDK $(Val 'SDK' $Info), Magisk: $Magisk"

function RebootWait {
  Step "Перезагружаю бокс"
  & $Adb reboot | Out-Null
  Start-Sleep -Seconds 5; & $Adb wait-for-device | Out-Null
  for ($i = 1; $i -le 90; $i++) { if ((Sh "getprop sys.boot_completed").Trim() -eq "1") { break }; Start-Sleep -Seconds 2 }
  Write-Host "  загрузился, жду применения настроек (~30 с)…"; Start-Sleep -Seconds 30
}

function Sha256($f) { return (Get-FileHash -Algorithm SHA256 $f).Hash.ToLower() }

# ---------------------------------------------------------------- удаление
if ($Mode -eq "uninstall") {
  if (-not (Ask "Удалить HSCar и вернуть штатный лаунчер?")) { Die "Отменено." }
  Step "Удаляю HSCar"
  Show (Sh "sh $Dev/setup.sh uninstall"); if ($script:Rc -ne 0) { Die "Удаление не удалось." }
  if ($Magisk -ne "none") {
    $img = Get-ChildItem -Path (Join-Path $Root "backup") -Recurse -Filter "boot$Slot.img" -ErrorAction SilentlyContinue | Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if ($img -and (Test-Path "$($img.FullName).sha256")) {
      Write-Host "  Найдена резервная копия загрузочного раздела: $($img.FullName)"
      if (Ask "Вернуть исходный загрузочный раздел (удалить Magisk)?") {
        & $Adb push $img.FullName "$Dev/restore.img" 2>&1 | Out-Null
        if ($LASTEXITCODE -ne 0) { Die "Не удалось скопировать резервную копию." }
        $sha = (Get-Content "$($img.FullName).sha256" -Raw).Trim()
        Show (Sh "sh $Dev/setup.sh restore-boot $sha"); if ($script:Rc -ne 0) { Die "Восстановление не удалось — бокс не тронут." }
      }
    } else { Warn "Magisk остаётся: резервной копии загрузочного раздела в папке backup нет. Он ничему не мешает." }
  }
  RebootWait
  Write-Host ""; Write-Host "OK HSCar удалён." -ForegroundColor Green; Read-Host "Нажмите Enter, чтобы закрыть окно"; exit 0
}

# ---------------------------------------------------------------- установка
Step "Устанавливаю HSCar"
Show (Sh "sh $Dev/setup.sh app"); if ($script:Rc -ne 0) { Die "Установка не удалась (см. сообщение выше)." }

$Full = $false
if ($Magisk -ne "none") {
  Step "Расширенный режим (Magisk уже установлен)"
  Show (Sh "sh $Dev/setup.sh boot-script"); if ($script:Rc -ne 0) { Die "Не удалось установить скрипт загрузки." }
  $Full = $true
} elseif ($Tested -eq "1") {
  Step "Расширенный режим"
  Write-Host "  Даёт: пороги троттлинга 65/70 °C вместо 50/53 °C (бокс не сбрасывает частоты в жару),"
  Write-Host "  все 4 больших ядра (меньше рывков), без записи системного журнала на флеш."
  Write-Host "  Для этого на загрузочный раздел ставится Magisk. Исходный раздел сначала сохраняется"
  Write-Host "  на этот компьютер (папка backup) — удалить всё можно «Uninstall-HSCar»."
  Write-Host "  Обновления системы по воздуху будут отключены (они стёрли бы Magisk)."
  if (Ask "Включить расширенный режим?") {
    $prep = Sh "sh $Dev/setup.sh magisk-prep"; $rc = $script:Rc
    Show $prep; if ($rc -ne 0) { Die "Подготовка Magisk не удалась — бокс не изменён." }
    $bsha = Val "BACKUP_SHA" $prep; $psha = Val "PATCHED_SHA" $prep
    $dir = Join-Path $Root ("backup\" + $Serial + "_" + (Get-Date -Format "yyyyMMdd_HHmm"))
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
    $bimg = Join-Path $dir "boot$Slot.img"
    & $Adb pull (Val "BACKUP" $prep) $bimg 2>&1 | Out-Null
    if ($LASTEXITCODE -ne 0) { Die "Не удалось сохранить резервную копию — бокс не изменён." }
    if ((Sha256 $bimg) -ne $bsha) { Die "Резервная копия повреждена — бокс не изменён." }
    Set-Content -Path "$bimg.sha256" -Value $bsha -Encoding ASCII
    Write-Host "  резервная копия: $bimg"
    Show (Sh "sh $Dev/setup.sh magisk-flash $psha"); if ($script:Rc -ne 0) { Die "Запись не удалась (см. выше)." }
    $Full = $true
  } else { Write-Host "  пропущено — пороги троттлинга и ядра останутся заводскими." }
} else { Warn "Расширенный режим для этой прошивки не проверен — установлен только лаунчер." }

RebootWait
Step "Проверка"
$v = Sh "sh $Dev/setup.sh verify"
Write-Host "  лаунчер по умолчанию: $(Val 'HOME' $v)"
Write-Host "  оверлей навигационной панели: $(Val 'NAVHIDE' $v)"
if ($Full) { Write-Host "  Magisk: $(Val 'MAGISK' $v), пороги: $(Val 'TRIPS' $v), больших ядер минимум: $(Val 'BIGCORES' $v)" }
Sh "rm -f $Dev/*.apk $Dev/*.zip; rm -rf $Dev/magisk" | Out-Null

Step "Режим для машины"
Write-Host "  Сейчас бокс в режиме «Отладка»: он виден компьютеру, но не магнитоле. Чтобы бокс показывал экран"
Write-Host "  на магнитоле через CarPlay, нужен режим «Машина». В нём adb по USB не работает — вернуть «Отладку»"
Write-Host "  для следующего обновления можно в HSCar -> Система -> Режим бокса."
if (Ask "Перевести бокс в режим «Машина» и перезагрузить?") {
  Show (Sh "sh $Dev/setup.sh carmode"); if ($script:Rc -ne 0) { Die "Не удалось выбрать режим «Машина»." }
  & $Adb reboot | Out-Null
  Write-Host ""; Write-Host "OK Готово. Бокс перезагружается в режиме «Машина» — отключите его и подключите к магнитоле." -ForegroundColor Green
} else {
  Write-Host ""; Write-Host "OK Готово. Перед поездкой включите HSCar -> Система -> Режим бокса -> «Машина»." -ForegroundColor Green
}
Write-Host "  Настройки — список приложений -> плитка «HSCar»."
Read-Host "Нажмите Enter, чтобы закрыть окно"
