@echo off
rem Build signed APK + AAB into dist\RIFT-Artillery-<version>.apk/.aab
rem Usage: build-apk.bat [force]   (version = versionName in app\build.gradle.kts)
setlocal
cd /d "%~dp0"
set ARGS=
:args
if "%~1"=="" goto run
if /i "%~1"=="force" (set ARGS=%ARGS% -Force) else (set ARGS=%ARGS% -Version %~1)
shift
goto args
:run
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0tools\Rift.ps1" -Task build-apk%ARGS%
if errorlevel 1 (
  echo.
  echo [build-apk] FAILED - see the messages above.
  pause
  exit /b 1
)
echo.
echo [build-apk] Done.
pause
