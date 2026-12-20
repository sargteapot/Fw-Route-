#!/usr/bin/env sh
set -eu
cd "$(dirname "$0")/.."
node --test server/planner.test.mjs
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -d "$out" app/src/main/java/nz/co/fordwalls/route/RouteEngine.java app/src/main/java/nz/co/fordwalls/route/JourneyClock.java tests/RouteEngineTest.java
java -cp "$out" nz.co.fordwalls.route.RouteEngineTest
