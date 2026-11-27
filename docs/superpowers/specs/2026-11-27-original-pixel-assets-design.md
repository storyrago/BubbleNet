# 자체 제작 도트 에셋 설계

## 목표

내려받은 원작 이미지(`assets/original/`)를 전부 걷어내고, 코드로 직접 그린 자체 도트 에셋으로 교체한다. 효과음·BGM은 범위 밖이다.

## 방식

Java 생성기 클래스 `arcade.AssetGen`이 도트를 찍어 `assets/sprites/`에 PNG 시트를 쓴다. 게임은 지금처럼 PNG를 읽는다. 재생성 명령은 `sh run.sh --gen-assets`.

셀 격자는 기존과 같게 유지해 `Sprites.java`는 경로·파일명·셀 상수만 바뀐다.

## 에셋

| 파일 | 내용 | 규격 |
|---|---|---|
| packet.png | 패킷: 네모 머리 로봇, 안테나, 하늘색 몸통, 화면형 얼굴 | 48×64 셀, 행 = 아래/왼쪽/오른쪽/위, 6프레임 |
| socket.png | 소켓: 둥근 머리 로봇, 플러그 꼬리, 주황색 몸통, 외눈 렌즈 | 56×67 셀, 같은 배치 |
| packet-out.png / socket-out.png | 탈락: 합선 후 부품이 흩어지며 꺼짐 | 48×100 / 56×98 셀, 11프레임 |
| balloon.png | 꼭지 달린 파란 물풍선, 출렁이는 광택 | 44×41 셀, 3프레임 |
| bubble.png | 감금 물방울, 반투명, 테두리 하이라이트 | 72×72 셀, 9프레임 |
| item-balloon.png / item-power.png / item-speed.png / item-needle.png | 작은 풍선 / 물약병 / 번개 부츠 / 바늘 | 42×45 셀, 3프레임 |
| ground.png | 잔디 바닥 | 40×40 셀, 2종(체커) |
| crate.png / wall.png | 나무 상자 / 벽돌 블록 | 40×44 |
| match-frame.png | 경기 UI 틀 | 800×600 |

팔레트는 전 에셋 공유, 외곽선은 `Art.INK` 계열 남색.

## 코드 변경

- `Sprites.java`: 로드 경로를 `assets/sprites/`로, 행 매핑을 순서 그대로(0,1,2,3)로, 바늘을 3프레임 시트로 변경. 내보내기 파일명 `bazzi`·`lodumani` → `packet`·`socket`.
- `Art.NAMES`: `패킷`, `소켓`.
- `Main.java`: `MATCH_FRAME`을 새 800×600 틀로 로드, `--gen-assets` 인자 추가.
- `assets/original/` 삭제. `assets/cropped`, `cropped-items`, `characters.png`, `trapped.png` 재생성.
- `ATTRIBUTION.md`와 이미지 provenance 기록을 자체 제작 기준으로 갱신. 오디오 절은 유지.

## 검증

- 생성 후 `Sprites`의 시트 크기 검사를 통과한다.
- 기존 테스트가 통과한다.
- 게임을 띄워 로비·경기 화면 렌더(`Main`의 render 경로)로 PNG를 뽑아 육안 확인한다.
- 캐릭터 시트를 먼저 사용자에게 보여 주고 피드백을 반영한다.
