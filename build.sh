#!/usr/bin/env bash
# Builds the native libraries and the Android library, and runs the tests.
#
#   ./build.sh test         the tests of the Kotlin API, on this machine
#   ./build.sh aar          the AAR, published into .local_build/repository
#   ./build.sh coverage     the same tests, and which lines of Kotlin and Rust they reach, into .local_build/coverage
#   ./build.sh check        formatting, lints and documents; run it after test or aar
#   ./build.sh device-test  the tests of the audio output, on the connected device (installs a test app, and plays sound)
#   ./build.sh switch-test  plays a scale for a minute, for someone who switches the output meanwhile and listens; the
#                           seconds, and the volume from 0 to 1, can follow
#   ./build.sh engine       only fetches the engine's sources
#
# Needs Rust with the target aarch64-linux-android, a JDK (17 or later), and the Android SDK with its NDK (ANDROID_HOME, or
# sdk.dir in local.properties). FFmpeg is built by the engine's own recipe, under the LGPL 2.1 or later only.
set -euo pipefail

readonly ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
readonly WORK="$ROOT/.local_build"
readonly ENGINE="$WORK/engine"
# Where the engine's recipe puts FFmpeg, and its crates look for it. Not among the engine's sources: those may be a checkout
# that is used for other things as well.
export DPE_BUILD_DIR="$WORK/engine-build"
# The ABIs of the AAR, and the lowest Android version it runs on. The engine's FFmpeg recipe has the same one.
readonly ANDROID_TARGETS=(aarch64-linux-android)
readonly ANDROID_API=26
# FFmpeg's libraries, as the engine links them, each before those it needs.
readonly FFMPEG_LIBRARIES=(avformat avcodec swresample avutil)

log() { printf '[build] %s\n' "$*"; }
die() { printf '[build] error: %s\n' "$*" >&2; exit 1; }

property() { [ ! -f "$ROOT/$1" ] || sed -n "s/^$2=//p" "$ROOT/$1" | tail -1; }

# Puts the engine's sources into $ENGINE: a link to the checkout local.properties names, or the pinned revision.
provide_engine() {
    local checkout repository revision
    checkout="$(property local.properties engine.dir)"
    if [ -n "$checkout" ]; then
        checkout="$(cd "$ROOT" && cd "$checkout" && pwd)" || die "engine.dir in local.properties does not exist"
        mkdir -p "$WORK"
        if [ -L "$ENGINE" ] || [ ! -e "$ENGINE" ]; then ln -sfn "$checkout" "$ENGINE"; else die "$ENGINE is in the way of engine.dir: remove it"; fi
        return
    fi
    repository="$(property engine.properties ENGINE_REPOSITORY)" revision="$(property engine.properties ENGINE_REVISION)"
    [ -n "$revision" ] || die "engine.properties names no revision of the engine"
    if [ -L "$ENGINE" ]; then rm "$ENGINE"; fi
    [ -d "$ENGINE/.git" ] || git clone --quiet "$repository" "$ENGINE"
    [ "$(git -C "$ENGINE" rev-parse HEAD)" = "$revision" ] && return
    git -C "$ENGINE" fetch --quiet origin
    git -C "$ENGINE" checkout --quiet --detach "$revision"
}

find_android() {
    export ANDROID_HOME="${ANDROID_HOME:-$(property local.properties sdk.dir)}"
    [ -d "$ANDROID_HOME" ] || die "there is no Android SDK: set ANDROID_HOME, or sdk.dir in local.properties"
    export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$(find "$ANDROID_HOME/ndk" -mindepth 1 -maxdepth 1 -type d 2>/dev/null | sort -V | tail -1)}"
    [ -d "$ANDROID_NDK_HOME" ] || die "there is no NDK in $ANDROID_HOME/ndk"
}

abi_of() { case "$1" in aarch64-linux-android) echo arm64-v8a ;; x86_64-linux-android) echo x86_64 ;; *) die "no ABI for $1" ;; esac; }

# The libraries for this machine, for the tests that run on it.
build_host() {
    local host out="$WORK/jni/host"
    host="$(rustc -vV | sed -n 's/^host: //p')"
    "$ENGINE/third-party/ffmpeg/build.sh" "$host"
    log "building the native library for $host"
    cargo build --quiet --manifest-path "$ROOT/native/Cargo.toml"
    rm -rf "$out" && mkdir -p "$out"
    find "${CARGO_TARGET_DIR:-$ROOT/native/target}/debug" -maxdepth 1 -name 'libdrive_player_engine_jni.*' ! -name '*.d' \
        -exec cp {} "$out/" \;
    cp -P "$DPE_BUILD_DIR/ffmpeg/$host/lib/"*-dpe.* "$out/"
}

# The libraries for the AAR: ours, and FFmpeg's beside it, where whoever receives them can replace them.
build_android() {
    local target tools out library
    find_android
    tools="$(find "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt" -mindepth 1 -maxdepth 1 -type d | head -1)/bin"
    for target in "${ANDROID_TARGETS[@]}"; do
        "$ENGINE/third-party/ffmpeg/build.sh" "$target"
        log "building the native library for $target"
        env "CARGO_TARGET_$(echo "$target" | tr a-z- A-Z_)_LINKER=$tools/$target$ANDROID_API-clang" \
            cargo build --quiet --release --target "$target" --manifest-path "$ROOT/native/Cargo.toml"
        out="$WORK/jni/android/$(abi_of "$target")"
        rm -rf "$out" && mkdir -p "$out"
        cp "$ROOT/native/target/$target/release/libdrive_player_engine_jni.so" "$out/"
        for library in "${FFMPEG_LIBRARIES[@]}"; do cp "$DPE_BUILD_DIR/ffmpeg/$target/lib/lib$library-dpe.so" "$out/"; done
        verify "$tools" "$out"
    done
}

# What an Android linker asks of a library, and is only noticed on a device otherwise.
verify() {
    local library needed alignment
    for library in "$2"/*.so; do
        for needed in $("$1/llvm-readelf" -d "$library" | sed -n 's/.*NEEDED.*\[\(.*\)\]/\1/p'); do
            case "$needed" in libc.so | libm.so | libdl.so | liblog.so) ;; *) [ -f "$2/$needed" ] || die "$(basename "$library") needs $needed, which is not there" ;; esac
        done
        for alignment in $("$1/llvm-readelf" -lW "$library" | awk '$1 == "LOAD" { print $NF }'); do
            [ $((alignment)) -ge 16384 ] || die "$(basename "$library") cannot be loaded on devices with pages of 16 KiB"
        done
    done
}

gradle() { "$ROOT/gradlew" --project-dir "$ROOT" --console=plain "$@"; }

# The Kotlin half by AGP's JaCoCo, the Rust half by the compiler. Rust's own version of the LLVM tools has to read the latter:
# the component llvm-tools of the toolchain, or what LLVM_TOOLS names. The engine's sources are left to its own coverage.
coverage() {
    local out="$WORK/coverage" tools="${LLVM_TOOLS:-$(rustc --print target-libdir)/../bin}"
    [ -x "$tools/llvm-cov" ] || die "there is no llvm-cov in $tools: rustup component add llvm-tools"
    rm -rf "$out" && mkdir -p "$out"
    (
        export CARGO_TARGET_DIR="$ROOT/native/target/coverage" RUSTFLAGS="-C instrument-coverage"
        LLVM_PROFILE_FILE="$out/build/%p.profraw" build_host
    )
    LLVM_PROFILE_FILE="$out/%p-%m.profraw" gradle :library:testDebugUnitTest --rerun :library:createDebugUnitTestCoverageReport
    cp "$ROOT/library/build/reports/coverage/test/debug/report.xml" "$out/kotlin.xml"
    "$tools/llvm-profdata" merge --sparse "$out"/*.profraw --output "$out/rust.profdata"
    set -- "$WORK"/jni/host/libdrive_player_engine_jni.* "--instr-profile=$out/rust.profdata" "$ROOT/native/src"
    "$tools/llvm-cov" report "$@"
    "$tools/llvm-cov" export --format=lcov "$@" > "$out/rust.info"
}

# Shows what the test says while it runs: nobody can switch anything at the right time afterwards.
switch_test() {
    local arguments=-Pandroid.testInstrumentationRunnerArguments status=0 watching
    "$ANDROID_HOME/platform-tools/adb" logcat -T 1 -v raw -s SwitchingByHand:I &
    watching=$!
    gradle --quiet :library:connectedDebugAndroidTest --rerun "$arguments.byHand=true" \
        "$arguments.class=com.keitat.driveplayer.engine.SwitchingByHandTest" \
        "$arguments.seconds=${1:-60}" "$arguments.volume=${2:-1}" || status=$?
    kill "$watching"
    return "$status"
}

check() {
    cargo fmt --manifest-path "$ROOT/native/Cargo.toml" --package drive-player-engine-jni --check
    cargo clippy --quiet --manifest-path "$ROOT/native/Cargo.toml" -- --deny warnings
    # The device's tests cannot run everywhere, but they have to compile.
    gradle :library:lintRelease :library:compileDebugAndroidTestKotlin
    python3 "$ROOT/scripts/check_docs.py"
}

case "${1:-}" in
    engine) provide_engine ;;
    coverage) provide_engine; find_android; coverage ;;
    check) provide_engine; check ;;
    test) provide_engine; find_android; build_host; gradle :library:testDebugUnitTest ;;
    aar) provide_engine; build_android; gradle :library:publish; log "published into $WORK/repository" ;;
    device-test) provide_engine; build_android; gradle :library:connectedDebugAndroidTest ;;
    switch-test) provide_engine; build_android; switch_test "${@:2}" ;;
    *) sed -n '2,16s/^# \{0,1\}//p' "${BASH_SOURCE[0]}"; exit 2 ;;
esac
