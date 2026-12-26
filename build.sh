#!/bin/sh
# Builds out/textconsole.jar (self-contained, includes Lanterna) and the native launcher
# out/TextConsole (bundles a trimmed Java runtime). Requires a JDK 22+.
# Pass --jar-only to skip the executable.
set -e
cd "$(dirname "$0")"
rm -rf out/classes out/textconsole.jar
mkdir -p out/classes
javac --release 22 -encoding UTF-8 -d out/classes -cp lib/lanterna-3.1.2.jar $(find src -name '*.java')
(cd out/classes && jar xf ../../lib/lanterna-3.1.2.jar && rm -rf META-INF)
echo "Enable-Native-Access: ALL-UNNAMED" > out/manifest.txt
jar --create --file out/textconsole.jar --main-class textconsole.TextConsole --manifest out/manifest.txt -C out/classes .
rm out/manifest.txt
echo "Built out/textconsole.jar  -  run: java -jar out/textconsole.jar [pid | host:port]"
[ "$1" = "--jar-only" ] && exit 0

# --- native executable (jpackage app image) ---
# modules: from "jdeps --print-module-deps", plus jdk.naming.rmi for service:jmx:rmi:///jndi/... URLs
case "$(uname -s)" in
    MINGW*|MSYS*|CYGWIN*) console="--win-console"; exe="out/TextConsole/TextConsole.exe" ;;
    Darwin*)              console="";              exe="out/TextConsole.app/Contents/MacOS/TextConsole" ;;
    *)                    console="";              exe="out/TextConsole/bin/TextConsole" ;;
esac
rm -rf out/TextConsole out/TextConsole.app out/package
mkdir -p out/package
cp out/textconsole.jar out/package/
jpackage --type app-image --name TextConsole --dest out --input out/package --main-jar textconsole.jar \
    --main-class textconsole.TextConsole $console \
    --add-modules java.base,java.desktop,java.management.rmi,jdk.attach,jdk.management,jdk.naming.rmi \
    --jlink-options "--strip-debug --no-man-pages --no-header-files" \
    --java-options --enable-native-access=ALL-UNNAMED
rm -rf out/package
echo "Built $exe  -  the whole app folder is needed to run it"
