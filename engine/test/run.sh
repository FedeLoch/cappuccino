#!/usr/bin/env bash
# Builds and runs the engine's tests on this computer, each on its own core.
set -euo pipefail
cd "$(dirname "$0")/../.."
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
test_() {
    local name="$1"; shift
    "${CXX:-clang++}" -std=c++20 -O2 -Wall -Wextra -Iengine/src "engine/test/${name}_test.cpp" "${@/#/engine/src/}" -o "$OUT/$name"
    "$OUT/$name"
}
pids=()
test_ fill fill.cpp & pids+=($!)
test_ liquify liquify.cpp & pids+=($!)
test_ papers papers.cpp & pids+=($!)
test_ photo photo.cpp papers.cpp & pids+=($!)
test_ stroke stroke.cpp & pids+=($!)
test_ sketch3d sketch3d.cpp & pids+=($!)
test_ model3d model3d.cpp human.cpp human_data.cpp town.cpp people.cpp face.cpp growth.cpp things.cpp clothes.cpp & pids+=($!)
for pid in "${pids[@]}"; do wait "$pid"; done
