# BubbleNet · Java Swing

> **UI·재생 속도 업데이트:** 800×600 화면, 40px 타일, 자체 제작한 파란 경기 프레임, 오른쪽 타이머·8칸 참가자 패널·아이템 슬롯과 대기실 UI를 적용했습니다. 실제 참가자는 4명입니다. 걷기는 프레임당 60ms, 풍선은 200ms, 아이템은 400ms로 재생합니다. 풍선이 3배 빠르게 재생되던 시간 계산을 수정했고 일시정지 시 경기 애니메이션도 정지합니다. [적용 기준과 차이](docs/CLASSIC_UI.md). 최신 화면은 `build/classic-previews/`입니다.

> **자체 도트 에셋:** 캐릭터 패킷·소켓(각 4방향×6프레임), 물풍선, 감금 물방울, 아이템 4종, 빌리지 타일, 경기 프레임은 모두 `AssetGen.java`가 코드로 그린 자체 제작 도트입니다. 목록과 규격은 [자산 기록](assets/ATTRIBUTION.md)을 확인하세요. 캐릭터 선택은 2종이며 참가자는 4명입니다.

스프라이트 시트: `assets/sprites/`. `sh run.sh --gen-assets`로 전부 다시 그립니다. 개별 프레임 48장: `assets/cropped/` (`sh run.sh --crop-sprites assets/cropped`). PNG는 JAR에도 포함되므로 추가 다운로드가 필요 없습니다.

물풍선 대전 규칙을 구현한 **Java Swing 게임**입니다. 한 PC에서 하는 오프라인 경기와, 소켓으로 연결한 방 단위 대전(아래 '네트워크')을 지원합니다. 이미지는 자체 제작 도트이고 효과음은 다운로드한 음원이며, 외부 라이브러리와 추가 다운로드가 필요 없습니다.

## 실행

JDK 17 이상을 설치한 뒤 프로젝트 폴더에서:

```sh
sh run.sh
```

실행용 JAR 생성 및 실행:

```sh
sh build.sh
java -jar build/bubblenet.jar            # 게임 전체
java -jar build/bubblenet-server.jar     # 대전 서버만 (화면 클래스 없이 44KB)
```

Windows에서는 터미널에서 다음 명령을 사용하거나 IntelliJ IDEA에서 `src/main/java`를 Sources Root로 지정하고 `arcade.Main`을 실행합니다.

```bat
mkdir build\classes
javac -encoding UTF-8 --release 17 -d build\classes src\main\java\arcade\*.java
java -cp build\classes arcade.Main
```

## 플레이

로비에서 캐릭터, 게임 모드, 맵 테마를 선택한 뒤 시작합니다. 3초 카운트다운 후 3분 동안 대전합니다.

| 기능 | 1P | 2P |
|---|---|---|
| 이동 | 방향키 | WASD |
| 물풍선 | Space | F |
| 바늘 탈출 | N | G |

- Enter: 시작 / 결과 화면에서 재경기 / 일시정지 해제
- Esc: 일시정지 / 재개. 도움말이 열려 있으면 도움말을 닫습니다.
- H: 도움말. 경기 중 열면 일시정지되며, 닫은 후 Enter로 재개합니다.
- M: 효과음 켜기/끄기
- 창이 포커스를 잃으면 입력을 비우고 경기를 일시정지합니다.

### 모드

- 혼자 놀기: 플레이어 1명 + AI 3명, 개인전.
- 둘이 대결: 같은 키보드의 플레이어 2명 + AI 2명, 개인전.
- 함께 구출: 플레이어 2명 vs AI 2명, 팀전. 팀원이 갇힌 플레이어에게 닿으면 구출합니다.

### 규칙과 기능

- 15×13 격자, 무작위 상자 배치, 스폰 주변 안전 공간.
- 2.4초 지연 물풍선, 십자 물줄기, 연쇄 폭발, 벽 차단과 상자 파괴.
- 물줄기를 맞으면 6초 감금. 바늘 또는 팀원 접촉으로 탈출. 적 접촉/시간 만료 시 탈락.
- 바늘은 시작 시 1개. 탈출 후 1.2초 보호.
- 물풍선 수·물줄기 길이·속도·바늘 아이템.
- 아이템 도트: 물풍선·물약·부츠·바늘 모두 3프레임. 맵 드랍과 보유 슬롯에 같은 그림을 씁니다.
- 패킷·소켓 2종의 도트 캐릭터와 빌리지/포레스트/캔디 테마. 참가자는 4명이며 캐릭터가 중복될 수 있습니다. 원작의 특정 맵 배치를 재현하지 않습니다.
- 걷기, 방향 전환, 풍선 맥동, 감금, 파편, 물줄기, 탈출 깜박임 애니메이션.
- 공개 저장소에서 받은 효과음 11개와 30초 반복 BGM. 설치/폭발/획득/감금/구출/탈락/시작/승패/클릭에 연결. M 또는 소리 버튼으로 전체 음소거.
- AI의 폭발 예상, 연쇄 반응 시간 반영, 안전 경로 탐색, 아이템 수집, 블록 파괴, 구출/적 추적.
- 승패/무승부, 재경기, 도움말, 화면 크기 비례 조정, WAV 효과음과 BGM.

## 자료와 그래픽

[조사 및 설계 기록](docs/RESEARCH.md)에 웹 출처, 관찰 내용, 게임에 적용한 결정, 원작과의 차이를 정리했습니다. [자산 목록](assets/ATTRIBUTION.md)에 자체 제작 이미지의 규격과 다운로드한 음원의 출처를 기록했습니다.

`AssetGen.java`가 정수 ARGB 캔버스에 도형 마스크·베벨·외곽선으로 도트를 찍어 시트를 만들고, `Sprites.java`가 셀 단위로 잘라 nearest-neighbor 방식으로 표시합니다. 프레임 규격은 `assets/ATTRIBUTION.md`에 있습니다.

## 개발과 검증

```sh
sh test.sh
sh run.sh --render build/previews
sh run.sh --export-art assets
sh run.sh --crop-items assets/cropped-items
```

`--render`는 창 없이 실제 Swing 패널로 로비/경기/감금/결과 PNG를 생성합니다. `--export-art`는 투명 배경 캐릭터 시트를 생성합니다.

| 파일 | 책임 |
|---|---|
| `Game.java` | UI와 분리한 게임 상태, 충돌, 폭발, 아이템, AI, 승패 |
| `Main.java` | Swing 창, 키 바인딩, 60Hz 고정 업데이트, 화면과 메뉴 |
| `Art.java` | UI, 자체 테마, 스프라이트 렌더러 연결 |
| `Sprites.java` | 스프라이트 시트 로딩·셀 분할·도트 애니메이션 |
| `AssetGen.java` | 캐릭터·물풍선·아이템·타일·경기 프레임 도트 생성 |
| `Sound.java` | WAV 디코딩, 효과음 동시 재생, BGM 반복/일시정지/음소거, 출력 장치 오류 처리 |
| `GameTest.java` | 규칙 회귀 검증, 12개 시드 전체 경기, UI 입력 전이 |

JDK 26에서 Java 17 타깃 컴파일 및 헤드리스 테스트/PNG 렌더링을 검증했습니다. 현재 작업 환경에서는 네이티브 AWT 창 실행이 `Abort trap: 6`으로 종료되어 **실제 창에서의 키보드·마우스 조작 및 오디오 청취는 미검증**입니다. 일반 데스크톱 세션에서 `sh run.sh`로 실행해야 합니다.

현재 범위에 계정/상점, 원작의 탈것·특수 맵·랭크 시스템은 포함하지 않습니다. 이동은 격자 판정 + 부드러운 화면 보간 방식이므로 원작의 픽셀 단위 모서리 통과 판정과 다릅니다.

오디오 파일 검증은 `sh run.sh --check-audio`, 실제 로컬 장치 재생 점검은 `sh run.sh --audio-smoke`로 실행합니다. 현재 도구 환경에서는 오디오 출력 장치를 찾지 못했으므로 실청취는 미검증입니다. 오디오 장치가 없으면 로그와 “소리 없음” 상태를 표시하고 게임은 계속 실행됩니다. 음원은 JAR에 포함돼 오프라인 실행됩니다.

## 네트워크

대기실(접속·방·채팅)과 경기 시작·입력·결과는 TCP 5555, 경기 상태 전송은 UDP 5556을 사용합니다. 같은 닉네임은 한 명만 접속할 수 있습니다. 방에 들어가면 자리 네 개가 보이고, 빈 자리를 골라 "선택한 자리로 이동"을 누르면 자리(팀전에서는 1·2번이 1팀, 3·4번이 2팀)를 바꿀 수 있습니다. 방장이 고른 맵과 모드는 다른 참가자의 대기실에도 표시됩니다. 방장이 대기실에서 맵과 모드(개인전, 팀전)를 고르고 "게임 시작"을 누르면 방 사람들끼리(빈 자리는 AI) 대전하고, 끝나면 대기실로 돌아옵니다. 사람이 모두 탈락하면 경기는 바로 끝납니다. 조작은 방향키, Space(풍선), N(바늘)이고 경기 화면 아래의 "방 나가기"로 언제든 대기실로 돌아올 수 있습니다.

```sh
sh test.sh                                              # 전체 컴파일 + 규칙 테스트
java -cp build/classes arcade.server.GameServer         # 대전 서버 (인자: TCP포트 UDP포트)
java -cp build/classes arcade.client.ClientMain         # 접속 화면 -> 대기실 -> 대전
java -cp build/classes arcade.server.UdpStateServer     # UDP 상태 전송 시험 서버 (20Hz)
java -cp build/classes arcade.Spectate localhost        # UDP로 받은 상태를 경기 화면에 표시
```

| 패키지 / 파일 | 책임 |
|---|---|
| `core/Game.java`, `core/StateCodec.java` | 규칙 엔진, 경기 상태 ↔ 바이트 배열. Swing을 쓰지 않으며 서버와 클라이언트가 함께 쓴다 |
| `net/Protocol.java`, `net/BadMessageException.java` | 메시지 이름, 필드 검사, 형식 오류용 체크 예외 |
| `server/GameServer.java`, `ClientHandler.java`, `Room.java`, `Rooms.java` | 접속 수락, 클라이언트별 스레드, 방과 채팅, 방장 위임 |
| `server/Match.java`, `Pacer.java`, `MatchUdp.java` | 방마다 경기 1판과 틱 스레드, 틱 간격 조절, 모든 방이 함께 쓰는 UDP 소켓과 token 확인 |
| `server/UdpStateServer.java` | 경기 1개를 60Hz로 진행하며 STATE 데이터그램 전송(시험용) |
| `client/NetClient.java`, `LoginPanel.java`, `LobbyPanel.java` | 접속(3초 제한), 수신 스레드, 대기실 화면(방장 전용 조작, 맵·모드 선택) |
| `MatchView.java`, `Spectate.java` | 대전 화면: UDP 수신 스레드, 받은 상태 그리기, 키 상태를 INPUT으로 전송 |

메시지 형식은 `net/Protocol.java`의 주석에 모두 적혀 있습니다.

실험 코드(`src/test/java/arcade`):

```sh
java -cp build/classes arcade.ExpServerEx                            # 서버 예외 처리
java -cp build/classes arcade.ExpUdp                                 # STATE 크기, UDP 손실·잘림·무응답
java -Djava.awt.headless=true -cp build/classes arcade.ExpClientEx   # 접속 실패, 형식이 틀린 메시지
java -Djava.awt.headless=true -cp build/classes arcade.ExpMatch    # 봇으로 대전을 끝까지 진행(약 4분), 지연·끊김·동시성
java -Djava.awt.headless=true -cp build/classes arcade.ExpMirror     # 20Hz 수신 화면 오차, 서버 무응답 감지
# 아래는 서버를 먼저 띄워 둔다: java -cp build/classes arcade.server.GameServer 6601 6602
java -cp build/classes arcade.ExpTune 6601 ABCE                      # 방장 위임, 맵·모드, 조기 종료, 손실·지연 중계기
java -cp build/classes arcade.ExpTune 6601 D <서버 PID>              # 서버를 150ms 멈췄을 때의 STATE 간격
java -Djava.awt.headless=true -cp build/classes arcade.ExpLobby 6601 build/shots   # 대기실 패널 두 개로 버튼 동작 확인
java -cp build/classes arcade.ExpSeat 6601 ABCD                      # 닉네임 중복 거절, 방 설정 알림, 자리 선택, 네 명 팀전 세 판
java -Djava.awt.headless=true -cp build/classes arcade.ExpRoomUi 6601 build/shots  # 접속 거절 안내, 방 설정 표시, 자리 이동
```
