@echo off
rem Builds out\textconsole.jar (self-contained, includes Lanterna) and the native launcher
rem out\TextConsole\TextConsole.exe (bundles a trimmed Java runtime). Requires a JDK 22+.
rem Pass --jar-only to skip the executable.
setlocal
cd /d "%~dp0"
if exist out\classes rmdir /s /q out\classes
if exist out\textconsole.jar del out\textconsole.jar
mkdir out\classes
dir /s /b src\*.java > out\sources.txt
javac --release 22 -encoding UTF-8 -d out\classes -cp lib\lanterna-3.1.2.jar @out\sources.txt || exit /b 1
pushd out\classes
jar xf ..\..\lib\lanterna-3.1.2.jar
rmdir /s /q META-INF
popd
echo Enable-Native-Access: ALL-UNNAMED> out\manifest.txt
jar --create --file out\textconsole.jar --main-class textconsole.TextConsole --manifest out\manifest.txt -C out\classes . || exit /b 1
del out\manifest.txt
del out\sources.txt
echo Built out\textconsole.jar  -  run: java -jar out\textconsole.jar [pid ^| host:port]
if "%~1"=="--jar-only" exit /b 0

rem --- native executable (jpackage app image) ---
rem modules: from "jdeps --print-module-deps", plus jdk.naming.rmi for service:jmx:rmi:///jndi/... URLs
rem --win-console: a console launcher, so TextConsole runs in the console it is started from
if exist out\TextConsole rmdir /s /q out\TextConsole
if exist out\package rmdir /s /q out\package
mkdir out\package
copy /y out\textconsole.jar out\package\ > nul
jpackage --type app-image --name TextConsole --dest out --input out\package --main-jar textconsole.jar ^
    --main-class textconsole.TextConsole --win-console ^
    --add-modules java.base,java.desktop,java.management.rmi,jdk.attach,jdk.management,jdk.naming.rmi ^
    --jlink-options "--strip-debug --no-man-pages --no-header-files" ^
    --java-options --enable-native-access=ALL-UNNAMED || exit /b 1
rmdir /s /q out\package
echo Built out\TextConsole\TextConsole.exe  -  the whole out\TextConsole folder is needed to run it
