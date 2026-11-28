#!/usr/bin/env bash
# Usage: ./run.sh [port]   (default 8080)
cd "$(dirname "$0")"
[ -d out ] || ./build.sh
java -cp out com.khushi.exchange.Main "$@"
