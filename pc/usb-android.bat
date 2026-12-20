@echo off
chcp 65001 >nul
setlocal
rem Forwards the phone's port to this PC over USB so OBS can read tcp://127.0.0.1:9000
rem Пробрасує порт телефону на цей ПК через USB, щоб OBS бачив потік на tcp://127.0.0.1:9000
set PORT=9000
if not "%~1"=="" set PORT=%~1

set "ADB=adb"
where adb >nul 2>nul
if errorlevel 1 (
    if exist "%~dp0platform-tools\adb.exe" (
        set "ADB=%~dp0platform-tools\adb.exe"
    ) else (
        echo [!] Не знайдено adb.
        echo     Завантажте Android SDK Platform-Tools:
        echo     https://developer.android.com/tools/releases/platform-tools
        echo     і розпакуйте папку platform-tools поруч із цим файлом.
        pause
        exit /b 1
    )
)

echo Шукаю телефон... Якщо на телефоні з'явиться запит, дозвольте налагодження USB.
"%ADB%" start-server >nul
"%ADB%" wait-for-device
"%ADB%" forward tcp:%PORT% tcp:%PORT%
if errorlevel 1 (
    echo [!] Не вдалося пробросити порт. Перевірте, що на телефоні дозволено налагодження USB.
    pause
    exit /b 1
)

echo.
echo Готово. В OBS у «Медіаджерелі» вкажіть:
echo     Вхід:          tcp://127.0.0.1:%PORT%
echo     Формат входу:  mpegts
echo.
echo Проброс працює, поки кабель підключений. Після перепідключення запустіть цей файл ще раз.
pause
