@echo off
rem Build signed APK and install + start it on a USB-connected phone
rem Usage: install-apk.bat [force]   (version = versionName in app\build.gradle.kts)
setlocal
cd /d "%~dp0"
set ARGS=
:args
if "%~1"=="" goto run
if /i "%~1"=="force" (set ARGS=%ARGS% -Force) else (set ARGS=%ARGS% -Version %~1)
shift
goto args
:run
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0tools\Rift.ps1" -Task install-apk%ARGS%
if errorlevel 1 (
  echo.
  echo [install-apk] FAILED - see the messages above.
  pause
  exit /b 1
)
echo.
echo [install-apk] Done.
pause
