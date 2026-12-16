#!/usr/bin/env bash
# WebSquare Studio for IntelliJ - 빌드 (macOS / Linux)
set -u
cd "$(dirname "$0")"
LOG="$PWD/build-log.txt"
rm -f "$LOG"

echo "================================================"
echo " WebSquare Studio for IntelliJ - 빌드"
echo "================================================"
echo

# ---------- 1. JDK ----------
JAVA_EXE=""
# IDE 에 들어 있는 JetBrains Runtime(JDK 21)을 먼저 씁니다.
# Gradle 9 는 Java 17~21 만 지원해서, PATH 의 최신 JDK 는 오히려 실패합니다.
if true; then
  for d in \
    "$HOME/Library/Application Support/JetBrains/Toolbox/apps"/*/*/*.app/Contents/jbr/Contents/Home \
    /Applications/IntelliJ*.app/Contents/jbr/Contents/Home \
    /Applications/WebStorm*.app/Contents/jbr/Contents/Home \
    "$HOME/.local/share/JetBrains/Toolbox/apps"/*/*/jbr \
    /opt/idea*/jbr ; do
    if [ -x "$d/bin/java" ]; then JAVA_EXE="$d/bin/java"; break; fi
  done
fi
if [ -z "$JAVA_EXE" ] && [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
  JAVA_EXE="$JAVA_HOME/bin/java"
fi
if [ -z "$JAVA_EXE" ] && command -v java >/dev/null 2>&1; then
  JAVA_EXE="$(command -v java)"
fi
if [ -z "$JAVA_EXE" ]; then
  echo "[오류] Java 를 찾지 못했습니다. JDK 17 이상을 설치하거나"
  echo "       IntelliJ 가 설치된 PC 에서 실행하십시오."
  exit 1
fi
export JAVA_HOME="$(cd "$(dirname "$JAVA_EXE")/.." && pwd)"
echo "[1/4] Java : $JAVA_EXE"
echo "      JAVA_HOME=$JAVA_HOME"
echo

# ---------- 2. Gradle ----------
GRADLE_VER=9.0.0
GRADLE_DIR="$PWD/.gradle-dist/gradle-$GRADLE_VER"
# PATH 의 gradle 은 9 이상일 때만 씁니다.
# IntelliJ Platform Gradle Plugin 2.x 는 Gradle 9.0.0 이상을 요구합니다.
PATH_GRADLE_MAJOR=""
if command -v gradle >/dev/null 2>&1; then
  PATH_GRADLE_MAJOR="$(gradle --version 2>/dev/null | sed -n 's/^Gradle \([0-9][0-9]*\)\..*/\1/p' | head -1)"
fi
if [ -x "$GRADLE_DIR/bin/gradle" ]; then
  GRADLE_EXE="$GRADLE_DIR/bin/gradle"
elif [ -n "$PATH_GRADLE_MAJOR" ] && [ "$PATH_GRADLE_MAJOR" -ge 9 ]; then
  GRADLE_EXE="$(command -v gradle)"
  echo "[2/4] Gradle : $GRADLE_EXE"
else
  [ -n "$PATH_GRADLE_MAJOR" ] && echo "      PATH 의 gradle 은 $PATH_GRADLE_MAJOR 버전이라 쓰지 않습니다(9 이상 필요)."
  echo "[2/4] Gradle $GRADLE_VER 내려받는 중... (약 130MB, 한 번만)"
  mkdir -p .gradle-dist
  URL="https://services.gradle.org/distributions/gradle-$GRADLE_VER-bin.zip"
  if command -v curl >/dev/null 2>&1; then
    curl -fL "$URL" -o .gradle-dist/gradle.zip || { echo "[오류] 내려받기 실패"; exit 1; }
  else
    wget -O .gradle-dist/gradle.zip "$URL" || { echo "[오류] 내려받기 실패"; exit 1; }
  fi
  ( cd .gradle-dist && unzip -q gradle.zip && rm gradle.zip )
  GRADLE_EXE="$GRADLE_DIR/bin/gradle"
fi
[ -n "${GRADLE_EXE:-}" ] || { echo "[오류] Gradle 준비 실패"; exit 1; }
echo

# ---------- 3. 빌드 ----------
echo "[3/4] 빌드 중... (처음에는 IntelliJ SDK 약 1GB 를 받아 10분 이상 걸릴 수 있습니다)"
echo "      진행 내용은 build-log.txt 에 함께 기록됩니다."
echo
"$GRADLE_EXE" buildPlugin --console=plain 2>&1 | tee "$LOG"

# ---------- 4. 결과 ----------
echo
OUT="$(ls -1 build/distributions/*.zip 2>/dev/null | head -1 || true)"
if [ -z "$OUT" ]; then
  echo "[4/4] 빌드 실패. build-log.txt 를 확인하십시오."
  echo "      오류 메시지를 그대로 보내 주시면 고쳐 드립니다."
  exit 1
fi
echo "================================================"
echo " 빌드 완료"
echo "================================================"
echo
echo " 설치용 파일: $PWD/$OUT"
echo
echo " 이 zip 을 폐쇄망 PC 로 옮긴 뒤"
echo "   Settings → Plugins → ⚙ → Install Plugin from Disk"
echo " 에서 선택하고 IDE 를 재시작하십시오."
echo
echo " 설치 후 Settings → Languages & Frameworks → WebSquare 에서"
echo " WebSquare Studio 폴더를 지정해야 동작합니다."
echo
