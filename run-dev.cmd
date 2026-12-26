@echo off
rem Recompiles all sources into target\classes, then starts TextConsole in this console.
rem Used by the "TextConsole (IDE terminal)" run configuration. Arguments are passed on.
setlocal
cd /d "%~dp0"
if exist target\classes\textconsole rmdir /s /q target\classes\textconsole
if not exist target\classes mkdir target\classes
dir /s /b src\*.java > target\sources.txt
javac --release 22 -encoding UTF-8 -nowarn -d target\classes -cp lib\lanterna-3.1.2.jar @target\sources.txt
set rc=%errorlevel%
del target\sources.txt
if not %rc%==0 (
    echo Build failed.
    exit /b %rc%
)
java --enable-native-access=ALL-UNNAMED -cp "target\classes;lib\lanterna-3.1.2.jar" textconsole.TextConsole %*
