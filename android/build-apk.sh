#!/bin/bash
# Compila o Folego.apk sem Gradle: aapt2 + javac + d8 + zipalign + apksigner.
# uso: android/build-apk.sh 0.19.0   (gera android/out/Folego.apk)
# SDK em ~/Android/sdk (build-tools + android-36). A chave fica FORA do repo (o repo é público):
# ../folego-chave/folego.jks + senha.txt. Sem a mesma chave, o celular não aceita atualizar o app.
set -e
cd "$(dirname "$0")"
V="${1:?versão}"
IFS=. read -r MA MI PA <<< "$V"
CODE=$((MA * 10000 + MI * 100 + PA))

SDK="$HOME/Android/sdk"; BT="$SDK/build-tools"; JAR="$SDK/android-36/android.jar"
CHAVE="../../folego-chave"
JDK="/c/Program Files/Eclipse Adoptium/jdk-21.0.13.9-hotspot/bin"

rm -rf out && mkdir -p out/gen out/classes out/dex
"$BT/aapt2.exe" compile --dir res -o out/res.zip
"$BT/aapt2.exe" link -I "$JAR" --manifest AndroidManifest.xml -o out/base.apk out/res.zip --java out/gen \
    --version-code "$CODE" --version-name "$V" --min-sdk-version 23 --target-sdk-version 34
"$JDK/javac.exe" -nowarn -Xlint:none -source 8 -target 8 -encoding UTF-8 -cp "$(cygpath -w "$JAR")" -d out/classes \
    $(find src out/gen -name '*.java') 2>&1 | grep -v "^warning\|^1 warning\|^nota:\|^Note:" || true
[ -f out/classes/br/folego/MainActivity.class ] || { echo "javac falhou"; exit 1; }
cmd //c "$(cygpath -w "$BT/d8.bat")" --release --lib "$(cygpath -w "$JAR")" --min-api 23 --output out\\dex $(cd out && find classes -name '*.class' | sed 's|^|out/|' | tr '/' '\\')
cp out/base.apk out/semdex.apk
(cd out/dex && "$BT/aapt.exe" add ../semdex.apk classes.dex >/dev/null)
"$BT/zipalign.exe" -f 4 out/semdex.apk out/alinhado.apk
cmd //c "$(cygpath -w "$BT/apksigner.bat")" sign --ks "$(cygpath -w "$CHAVE/folego.jks")" --ks-pass "file:$(cygpath -w "$CHAVE/senha.txt")" \
    --out out\\Folego.apk out\\alinhado.apk
cmd //c "$(cygpath -w "$BT/apksigner.bat")" verify out\\Folego.apk
echo "ok: android/out/Folego.apk ($V, código $CODE)"
