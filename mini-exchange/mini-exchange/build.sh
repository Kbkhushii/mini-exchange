#!/usr/bin/env bash
# Usage: ./build.sh        -> compile to out/
#        ./build.sh test   -> compile and run tests
set -e
cd "$(dirname "$0")"
rm -rf out && mkdir -p out
javac -d out $(find src -name '*.java')
[ "$1" = "test" ] && java -cp out com.khushi.exchange.EngineTests
exit 0
