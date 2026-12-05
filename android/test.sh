#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
export PATH="${JAVA_HOME:?Set JAVA_HOME to JDK 17}/bin:$PATH"
mkdir -p build/test
javac --release 8 -d build/test src/dev/pilk/camera/{Fuji,Copies}.java test/dev/pilk/camera/*.java
java -ea -cp build/test dev.pilk.camera.Tests
