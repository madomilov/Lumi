#!/usr/bin/env bash
# Runs Gradle, but only one build at a time on this PC, so parallel work doesn't run it out of memory.
# Usage, from any checkout of Lumi: tools/gradle.sh :app:compileDebugKotlin
export JAVA_HOME="${JAVA_HOME:-C:/Program Files/Android/Android Studio/jbr}"
export ANDROID_HOME="${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}"
lock="$LOCALAPPDATA/Temp/lumi-gradle.lock"
until mkdir "$lock" 2>/dev/null; do
  owner=$(cat "$lock/pid" 2>/dev/null)
  if [ -n "$owner" ] && ! kill -0 "$owner" 2>/dev/null; then rm -rf "$lock"; continue; fi
  sleep 2
done
echo $$ > "$lock/pid"
trap 'rm -rf "$lock"' EXIT
cd "$(dirname "$0")/.." && ./gradlew "$@" --console=plain
