@echo off
chcp 65001 >nul
setlocal
set "TOOLS=%~dp0..\.tools"
set "JAVA_HOME=%TOOLS%\jdk\jdk-17.0.20.1+1"
set "ANDROID_HOME=%TOOLS%\sdk"
set "ANDROID_SDK_ROOT=%TOOLS%\sdk"
cd /d "%~dp0"

if not exist "%JAVA_HOME%\bin\java.exe" (
    echo [ERROR] JDK not found at %JAVA_HOME%
    pause
    exit /b 1
)

echo Building release APK...
call "%TOOLS%\gradle\gradle-8.7\bin\gradle.bat" assembleRelease
if errorlevel 1 (
    echo.
    echo [FAILED] Build failed, see messages above.
    pause
    exit /b 1
)

echo.
echo [OK] APK: app\build\outputs\apk\release\app-release.apk
pause
