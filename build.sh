#!/bin/bash
set -eu
cd "$(dirname "$0")"
if [ -d /Library/Java/JavaVirtualMachines/jdk-21.jdk/Contents/Home ]; then
 export JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-21.jdk/Contents/Home
 export PATH="$JAVA_HOME/bin:$PATH"
fi
(cd web && pnpm install --frozen-lockfile && pnpm build)
mvn -B -ntp -q -DtrimStackTrace=true -Dmaven.test.redirectTestOutputToFile=true package spotless:check
