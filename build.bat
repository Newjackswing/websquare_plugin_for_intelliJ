@echo off
setlocal enabledelayedexpansion
cd /d "%~dp0"

echo ============================================================
echo   WebSquare Studio for IntelliJ  -  build
echo ============================================================
echo.
echo  Tip: you can also build inside IntelliJ itself.
echo       See INSTALL-ko.md section 1-A. No JDK setup needed.
echo.

rem ---------------------------------------------------------
rem  1. find a JDK
rem     Order: argument / WS_JAVA_HOME / IDE jbr / JAVA_HOME / PATH
rem     Gradle 9 supports Java 17..21 only.
rem     IntelliJ 2025.3 ships JBR 21, which fits exactly.
rem ---------------------------------------------------------
set "JAVA_EXE="

rem (a) explicit: build.bat "C:\path\to\jdk-or-ide"
if not "%~1"=="" (
    call :trybin "%~1\bin\java.exe"
    call :trybin "%~1\jbr\bin\java.exe"
    call :trybin "%~1"
    if not defined JAVA_EXE (
        echo [ERROR] Not a JDK or IDE folder: %~1
        echo.
        goto show_hint
    )
)

rem (b) environment override
if not defined JAVA_EXE if not "%WS_JAVA_HOME%"=="" (
    call :trybin "%WS_JAVA_HOME%\bin\java.exe"
    call :trybin "%WS_JAVA_HOME%\jbr\bin\java.exe"
)

rem (c) JetBrains IDE bundled runtimes, common install roots
if not defined JAVA_EXE call :scanroot "%LOCALAPPDATA%\Programs"
if not defined JAVA_EXE call :scanroot "%ProgramFiles%\JetBrains"
if not defined JAVA_EXE call :scanroot "%ProgramW6432%\JetBrains"
if not defined JAVA_EXE call :scanroot "%ProgramFiles(x86)%\JetBrains"
if not defined JAVA_EXE call :scanroot "%LOCALAPPDATA%\JetBrains"
if not defined JAVA_EXE call :scanroot "%APPDATA%\JetBrains"
if not defined JAVA_EXE call :scanroot "C:\JetBrains"
if not defined JAVA_EXE call :scanroot "D:\JetBrains"
if not defined JAVA_EXE call :scanroot "C:\Program Files\JetBrains"

rem (d) Toolbox layout: apps\<app>\<channel>\<build>\jbr
if not defined JAVA_EXE call :scantoolbox "%LOCALAPPDATA%\JetBrains\Toolbox\apps"
if not defined JAVA_EXE call :scantoolbox "%APPDATA%\JetBrains\Toolbox\apps"

rem (e) plain JDKs
if not defined JAVA_EXE if defined JAVA_HOME call :trybin "%JAVA_HOME%\bin\java.exe"
if not defined JAVA_EXE for /f "delims=" %%i in ('where java 2^>nul') do call :trybin "%%i"

if not defined JAVA_EXE goto no_java

for %%i in ("!JAVA_EXE!") do set "JAVA_BIN=%%~dpi"
for %%i in ("!JAVA_BIN!..") do set "JAVA_HOME=%%~fi"

echo [1/4] Java : !JAVA_EXE!
"!JAVA_EXE!" -version 2>&1
echo.

rem ---------------------------------------------------------
rem  2. Gradle 9 (IntelliJ Platform Gradle Plugin 2.x needs 9.0.0+)
rem ---------------------------------------------------------
set "GRADLE_VER=9.0.0"
set "GRADLE_HOME=%~dp0.gradle-dist\gradle-%GRADLE_VER%"
set "GRADLE_EXE="
if exist "%GRADLE_HOME%\bin\gradle.bat" set "GRADLE_EXE=%GRADLE_HOME%\bin\gradle.bat"
if defined GRADLE_EXE goto gradle_ok

echo [2/4] Downloading Gradle %GRADLE_VER% ... about 130 MB, once only
if not exist "%~dp0.gradle-dist" mkdir "%~dp0.gradle-dist"
powershell -NoProfile -ExecutionPolicy Bypass -Command "$ErrorActionPreference='Stop'; [Net.ServicePointManager]::SecurityProtocol=[Net.SecurityProtocolType]::Tls12; $u='https://services.gradle.org/distributions/gradle-9.0.0-bin.zip'; $z=Join-Path '%~dp0.gradle-dist' 'gradle.zip'; Write-Host ('  ' + $u); Invoke-WebRequest -Uri $u -OutFile $z -UseBasicParsing; Write-Host '  unpacking ...'; Expand-Archive -LiteralPath $z -DestinationPath '%~dp0.gradle-dist' -Force; Remove-Item $z"
if errorlevel 1 goto no_gradle
if not exist "%GRADLE_HOME%\bin\gradle.bat" goto no_gradle
set "GRADLE_EXE=%GRADLE_HOME%\bin\gradle.bat"

:gradle_ok
echo [2/4] Gradle : %GRADLE_EXE%
echo.

rem ---------------------------------------------------------
rem  3. build
rem ---------------------------------------------------------
echo [3/4] Building ...
echo       First run downloads the IntelliJ SDK, about 1 GB.
echo       This can take 10 minutes or more. Please wait.
echo.
call "%GRADLE_EXE%" buildPlugin --console=plain --stacktrace
set "RC=%ERRORLEVEL%"
echo.

set "OUT="
for %%f in ("%~dp0build\distributions\*.zip") do set "OUT=%%f"
if not "%RC%"=="0" goto build_failed
if not defined OUT goto build_failed

echo ============================================================
echo   BUILD OK
echo ============================================================
echo.
echo   Installable file:
echo   %OUT%
echo.
echo   Copy ONLY that zip to the offline PC, then in IntelliJ:
echo     Settings - Plugins - gear icon - Install Plugin from Disk
echo   and restart the IDE.
echo.
goto end

rem ---------------------------------------------------------
:trybin
if defined JAVA_EXE exit /b
if exist "%~1" set "JAVA_EXE=%~1"
exit /b

rem scan one root for <root>\<anything>\jbr\bin\java.exe and <root>\<anything>\bin\java.exe
:scanroot
if defined JAVA_EXE exit /b
if not exist "%~1" exit /b
for /d %%d in ("%~1\*") do (
    call :trybin "%%d\jbr\bin\java.exe"
    call :trybin "%%d\bin\java.exe"
)
exit /b

:scantoolbox
if defined JAVA_EXE exit /b
if not exist "%~1" exit /b
for /d %%a in ("%~1\*") do (
    call :trybin "%%a\jbr\bin\java.exe"
    for /d %%b in ("%%a\*") do (
        call :trybin "%%b\jbr\bin\java.exe"
        for /d %%c in ("%%b\*") do call :trybin "%%c\jbr\bin\java.exe"
    )
)
exit /b

:no_java
echo [ERROR] No Java found automatically.
:show_hint
echo.
echo ------------------------------------------------------------
echo  EASIEST FIX - build inside IntelliJ instead
echo ------------------------------------------------------------
echo   1. IntelliJ : File - Open - pick THIS folder
echo   2. Wait for the Gradle import to finish
echo   3. Gradle tool window - Tasks - intellij platform - buildPlugin
echo      ^(double click^)
echo   IntelliJ uses its own Gradle and JBR. Nothing to install.
echo.
echo ------------------------------------------------------------
echo  OR tell this script where IntelliJ is
echo ------------------------------------------------------------
echo   Find the folder that contains a "jbr" subfolder.
echo   In IntelliJ: Help - About - the install path is shown,
echo   or right click the shortcut - Open file location.
echo.
echo   Then run, with quotes:
echo.
echo     build.bat "C:\Program Files\JetBrains\IntelliJ IDEA 2025.3"
echo.
echo   A plain JDK 21 folder works too:
echo.
echo     build.bat "C:\Program Files\Java\jdk-21"
echo.
echo ------------------------------------------------------------
echo  Searched automatically:
echo ------------------------------------------------------------
echo   %LOCALAPPDATA%\Programs\*\jbr
echo   %ProgramFiles%\JetBrains\*\jbr
echo   %ProgramFiles(x86)%\JetBrains\*\jbr
echo   %LOCALAPPDATA%\JetBrains\*\jbr
echo   %LOCALAPPDATA%\JetBrains\Toolbox\apps\*\*\*\jbr
echo   C:\JetBrains\*\jbr  D:\JetBrains\*\jbr
echo   JAVA_HOME , java on PATH
echo.
goto end

:no_gradle
echo [ERROR] Could not download or unpack Gradle.
echo         Check the internet connection and try again.
echo.
goto end

:build_failed
echo ============================================================
echo   BUILD FAILED  ^(exit code %RC%^)
echo ============================================================
echo.
echo   Capture the log and send it:
echo     build.bat ^> build-log.txt 2^>^&1
echo.
goto end

:end
echo.
echo Press any key to close this window.
pause >nul
endlocal
