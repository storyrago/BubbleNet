# 자체 제작 도트 에셋 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 내려받은 원작 이미지를 전부 걷어내고 코드로 그린 자체 도트 에셋으로 교체한다.

**Architecture:** `arcade.AssetGen`이 정수 ARGB 캔버스에 도트를 찍어 `assets/sprites/*.png`를 쓴다. `Sprites`는 그 PNG를 기존과 같은 셀 격자로 읽는다. 도트 그림은 생성 → 렌더 확인 → 수정의 반복으로 다듬는다.

**Tech Stack:** Java 17, java.awt.image, javax.imageio. 외부 의존성 없음.

## Global Constraints

- 스펙: `docs/superpowers/specs/2026-11-27-original-pixel-assets-design.md`
- 셀 규격: 패킷 48×64, 소켓 56×67, 탈락 48×100 / 56×98 ×11, 물풍선 44×41 ×3, 물방울 72×72 ×9, 아이템 42×45 ×3, 바닥 40×40, 상자·블록 40×44, 경기 틀 800×600
- 캐릭터 시트 행 순서: 아래 / 왼쪽 / 오른쪽 / 위 (게임 방향 순서 그대로)
- 효과음·BGM, 포레스트·캔디 테마, 물줄기·파편은 건드리지 않는다
- 커밋은 사용자가 요청할 때만 한다

---

### Task 1: AssetGen 캔버스와 타일·물풍선·물방울·아이템

**Files:**
- Create: `src/main/java/arcade/AssetGen.java`
- Modify: `src/main/java/arcade/Main.java` (`--gen-assets` 인자)

**Interfaces:**
- Produces: `AssetGen.generate(File dir)` — `dir`에 스펙의 PNG 전부를 쓴다. `Sprites`를 참조하지 않는다.

- [ ] `Canvas`(set/rect/roundRect/ellipse/line/bevel/outline/blit/flip/image) 작성
- [ ] ground, crate, wall, balloon, bubble, item-* 그리기
- [ ] `sh run.sh --gen-assets` 실행, 각 PNG 크기 확인(`sips -g pixelWidth -g pixelHeight`)
- [ ] 확대 미리보기로 육안 확인 후 수정

### Task 2: 캐릭터 2종과 탈락 시트

**Files:**
- Modify: `src/main/java/arcade/AssetGen.java`

- [ ] 패킷·소켓 4방향×6프레임 걷기, 오른쪽은 왼쪽 좌우 반전
- [ ] 탈락 11프레임(합선 → 무너짐 → 잔해)
- [ ] 시트 확대본을 사용자에게 보여 줄 수 있게 저장

### Task 3: 경기 UI 틀

**Files:**
- Modify: `src/main/java/arcade/AssetGen.java`

- [ ] `Main.Panel.sidebar`/`arena`의 좌표(타이머 745,69 · 참가자 줄 y=83+44i · 아이템 칸 692,506 · 보드 20,30,600×520)에 맞춘 800×600 틀

### Task 4: 게임 연결과 원작 자산 제거

**Files:**
- Modify: `src/main/java/arcade/Sprites.java`, `Art.java`, `Main.java`, `build.sh`
- Delete: `assets/original/`, `assets/provenance.json`, `assets/items-provenance.json`, `assets/ui-provenance.json`, `assets/cropped/bazzi-*`, `assets/cropped/lodumani-*`
- Regenerate: `assets/cropped`, `assets/cropped-items`, `assets/characters.png`, `assets/trapped.png`

- [ ] `Sprites`: 경로 `assets/sprites/`, 새 파일명, 행 매핑 0·1·2·3, 바늘 3프레임, 내보내기 이름 `packet`·`socket`
- [ ] `Art.NAMES` = 패킷·소켓, 로비 제목과 도움말 문구에서 원작 명칭 제거
- [ ] `build.sh`: JAR에 `assets/sprites` 포함
- [ ] `sh test.sh` 통과, `sh run.sh --render`로 lobby/game/bubble/result 확인, `sh build.sh` 후 JAR에서 다른 디렉터리 기준 렌더 확인

### Task 5: 문서

**Files:**
- Modify: `assets/ATTRIBUTION.md`, `README.md`, `docs/CLASSIC_UI.md`, `docs/RESEARCH.md`

- [ ] 이미지 절을 자체 제작 기준으로 다시 쓰고 오디오 절은 유지
