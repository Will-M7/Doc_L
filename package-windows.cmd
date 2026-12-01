@echo off
setlocal
cd /d "%~dp0"

if defined JAVA_HOME set "PATH=%JAVA_HOME%\bin;%PATH%"

where jpackage >nul 2>nul
if errorlevel 1 (
  echo Se requiere JDK 21 con jpackage en el PATH.
  exit /b 1
)

for /f "tokens=1 delims=." %%V in ('jpackage --version') do set "JPACKAGE_MAJOR=%%V"
if not "%JPACKAGE_MAJOR%"=="21" (
  echo Se requiere JDK 21 para generar el instalador de Windows.
  exit /b 1
)

set "APP_VERSION=1.3.0"
if not "%~1"=="" set "APP_VERSION=%~1"
set "PACKAGE_WORK=%CD%\target\windows-package-%RANDOM%-%RANDOM%"
set "PACKAGE_INPUT=%PACKAGE_WORK%\input"
set "PORTABLE=%CD%\dist\EstudioDocumental-%APP_VERSION%-windows-x64.zip"
set "INSTALLER=%CD%\dist\Estudio-Documental-%APP_VERSION%-Setup.exe"
set "APP_NAME=Estudio Documental"
if exist "%INSTALLER%" (
  echo El instalador ya existe. Se conserva sin reemplazar: %INSTALLER%
  exit /b 1
)
if exist "%PORTABLE%" (
  echo El paquete ya existe. Se conserva sin reemplazar: %PORTABLE%
  exit /b 1
)
if not exist "installer\TERMINOS_Y_CONDICIONES.txt" exit /b 1
if not exist "installer\estudio-documental.ico" exit /b 1
mkdir "%PACKAGE_INPUT%"
call mvnw.cmd -DskipTests package org.apache.maven.plugins:maven-dependency-plugin:3.8.1:copy-dependencies -DincludeScope=runtime "-DoutputDirectory=%PACKAGE_INPUT%"
if errorlevel 1 exit /b 1

copy /Y target\estudio-documental-%APP_VERSION%.jar.original "%PACKAGE_INPUT%\studio.jar" >nul
if errorlevel 1 exit /b 1

if not exist dist mkdir dist
rem The non-modular launcher and default jlink runtime retain the tested JavaFX/JVM setup.
jpackage --type app-image ^
  --name "%APP_NAME%" --app-version "%APP_VERSION%" ^
  --vendor "Estudio Documental" ^
  --description "Sistema de gestion, edicion y generacion automatizada de documentos Word y PDF" ^
  --copyright "Copyright (c) 2026 Estudio Documental" ^
  --input "%PACKAGE_INPUT%" --dest "%PACKAGE_WORK%\portable" ^
  --main-jar studio.jar --main-class com.ejemplo.crudpersona.MCLauncher ^
  --icon "installer\estudio-documental.ico"
if errorlevel 1 exit /b 1
powershell.exe -NoProfile -Command "Compress-Archive -LiteralPath (Join-Path $env:PACKAGE_WORK 'portable\Estudio Documental') -DestinationPath $env:PORTABLE -ErrorAction Stop"
if errorlevel 1 exit /b 1
rem Without --win-per-user-install, jpackage installs system-wide under Program Files.
jpackage --type exe ^
  --name "%APP_NAME%" --app-version "%APP_VERSION%" ^
  --vendor "Estudio Documental" ^
  --description "Sistema de gestion, edicion y generacion automatizada de documentos Word y PDF" ^
  --copyright "Copyright (c) 2026 Estudio Documental" ^
  --license-file "installer\TERMINOS_Y_CONDICIONES.txt" ^
  --resource-dir "installer\resources" ^
  --icon "installer\estudio-documental.ico" ^
  --app-image "%PACKAGE_WORK%\portable\Estudio Documental" --dest dist ^
  --temp "%PACKAGE_WORK%\installer-temp" ^
  --install-dir "Estudio Documental" --win-dir-chooser ^
  --win-menu --win-menu-group "Estudio Documental" --win-shortcut ^
  --win-upgrade-uuid "7e4c8a12-3f9b-4d6e-9a21-8c5f1b4e2d90"
if errorlevel 1 exit /b 1
move "dist\Estudio Documental-%APP_VERSION%.exe" "%INSTALLER%" >nul
if errorlevel 1 exit /b 1

if not exist "%INSTALLER%" exit /b 1

echo Instalador y paquete portable creados en dist. Los paquetes anteriores se conservan.
