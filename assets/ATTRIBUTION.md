# 실제 사용 자산 및 출처

## 이미지: 전부 자체 제작

게임에 쓰는 이미지는 모두 `src/main/java/arcade/AssetGen.java`가 코드로 그린 도트입니다. 내려받은 이미지는 포함하지 않습니다. 시트는 `assets/sprites/`에 있고 JAR에도 들어갑니다.

| 파일 | 크기 | 내용 |
|---|---|---|
| packet.png | 288×256 | 패킷: 네모 머리·안테나 로봇. 48×64 셀, 4방향 6프레임 |
| socket.png | 336×268 | 소켓: 둥근 머리·외눈 렌즈·플러그 꼬리 로봇. 56×67 셀, 4방향 6프레임 |
| packet-out.png / socket-out.png | 528×100 / 616×98 | 탈락 11프레임(합선, 무너짐, 잔해). 마지막 프레임을 탈락 잔상으로 사용 |
| balloon.png | 132×41 | 물풍선 3프레임 |
| bubble.png | 648×72 | 감금 물방울 9프레임 |
| item-balloon.png / item-power.png / item-speed.png / item-needle.png | 126×45 | 물풍선 수 / 물줄기(물약) / 속도(부츠) / 바늘. 42×45 셀, 3프레임 |
| ground.png | 80×40 | 빌리지 잔디 바닥 2종(체커) |
| crate.png / wall.png | 40×44 | 파괴 상자 / 고정 블록 |
| match-frame.png | 800×600 | 경기 UI 틀 |

- 시트 행 순서: 아래 / 왼쪽 / 오른쪽 / 위. 오른쪽은 왼쪽의 좌우 반전입니다.
- 이동 중 6프레임 반복, 정지 시 첫 프레임. 아이템은 0.4초마다 프레임 전환.
- 전체 재생성: `sh run.sh --gen-assets`
- assets/cropped: 캐릭터 개별 프레임 48장과 contact-sheet.png. 재생성: `sh run.sh --crop-sprites assets/cropped`
- assets/cropped-items: 아이템 개별 프레임 12장과 items-preview.png. 재생성: `sh run.sh --crop-items assets/cropped-items`
- assets/characters.png, assets/trapped.png: 합성 시트. 재생성: `sh run.sh --export-art assets`

UI, 포레스트·캔디 테마, 물줄기·파편도 자체 Java2D 그래픽입니다. 효과음만 아래 다운로드 음원을 씁니다.

## 오디오 업데이트 (2026-10-30)

12개 WAV를 다운로드해 `assets/audio/`와 실행 JAR에 포함했습니다. 파일별 원본 주소와 Git blob SHA는 `assets/audio/provenance.json`에 있습니다. 원본 파일은 변환하지 않고 보관하며 Java 재생 시 PCM 44.1kHz/16bit로 디코딩합니다.

| 파일 | 이벤트 | 출처 |
|---|---|---|
| lay.wav | 물풍선 설치 성공 | visolleon/bnb Snd |
| explode.wav | 폭발·연쇄 폭발 | 동일 |
| get.wav | 아이템 획득 | 동일 |
| appear.wav | 물방울 감금 (이 프로젝트의 매핑) | 동일 |
| save.wav | 팀원 구출·바늘 탈출 | 동일 |
| die.wav | 탈락 | 동일 |
| start.wav | 카운트다운 종료 | 동일 |
| win.wav / draw.wav | 승리 / 무승부 | 동일 |
| bg.wav | 로비·경기 BGM, 30초 반복 | 동일 |
| lose.wav | 패배 | NPpj/CrazyArcade GameClient/src/assets/sound |
| click.wav | 메뉴 클릭 | 동일 |

음원 출처: [visolleon/bnb Snd](https://github.com/visolleon/bnb/tree/gh-pages/Snd), [NPpj/CrazyArcade sound](https://github.com/NPpj/CrazyArcade/tree/master/GameClient/src/assets/sound). 정확한 곡명과 원작 각 버전의 동일 이벤트 매핑까지 확인한 것은 아닙니다. 공개 저장소에서 받았다는 사실이 자유 배포·상업 이용 허가를 의미하지 않습니다.

효과음은 종류별 Clip을 재사용해 서로 겹쳐 재생합니다. 같은 처리 주기에 몰린 동일 효과는 합쳐 음량 폭주를 줄입니다. BGM -16dB, 일반 효과 -7dB, 클릭 -14dB. 일시정지 시 음악/효과음 정지, 재개 시 음악 이어 재생, 결과 화면에서는 음악 정지 후 결과 효과음만 재생합니다. M 또는 소리 버튼으로 현재 출력까지 음소거하며 대기 중 소리를 버립니다.

검증: 12개 WAV 전체 디코딩, 이벤트 회귀 테스트, 다른 작업 디렉터리에서 JAR 내 음원 로딩. 현재 도구 실행 환경은 Java 오디오 출력 장치를 제공하지 않아 실청취는 미검증입니다. 로컬 재생 확인: `sh run.sh --audio-smoke`.
