#!/bin/sh
# Lance l'interface dans un navigateur : http://127.0.0.1:8090
# Il faut un JDK 17+ et l'implémentation Android de org.json
# (Debian/Ubuntu : apt install libandroid-json-java).
set -e
cd "$(dirname "$0")/.."
JSON=${JSON_JAR:-/usr/share/java/com.android.json.jar}
JAVA=app/src/main/java/io/github/neokyx/funkwhalemobile
OUT=build/dev
mkdir -p "$OUT"
javac -nowarn -encoding UTF-8 -d "$OUT" -cp "$JSON" \
  "$JAVA/FunkwhaleApi.java" "$JAVA/CoverCache.java" "$JAVA/PlayQueue.java" tools/DevServer.java
exec java -cp "$OUT:$JSON" DevServer app/src/main/assets tools/dev-bridge.js "${1:-8090}"
