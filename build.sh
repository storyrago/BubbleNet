#!/usr/bin/env sh
set -eu
cd "$(dirname "$0")"
rm -rf build/package-classes
mkdir -p build/package-classes
javac -encoding UTF-8 --release 17 -d build/package-classes src/main/java/arcade/*.java src/main/java/arcade/*/*.java
# 게임 전체(오프라인 경기, 접속 화면, 대기실, 대전 화면)
jar --create --file build/bubblenet.jar --main-class arcade.Main -C build/package-classes arcade assets/sprites assets/audio assets/ATTRIBUTION.md
# 서버만: 규칙(arcade.core), 메시지 규약(arcade.net), 서버(arcade.server). 화면 클래스와 그림·소리 파일은 넣지 않는다
jar --create --file build/bubblenet-server.jar --main-class arcade.server.GameServer \
    -C build/package-classes arcade/core -C build/package-classes arcade/net -C build/package-classes arcade/server
printf '%s\n' 'Built: build/bubblenet.jar, build/bubblenet-server.jar'
