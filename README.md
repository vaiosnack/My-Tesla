# 마이테슬라 (MyTesla) v1.2.5

테슬라 차량(모델 Y 등)을 쓰는 운전자를 위한 **개인용 안드로이드 동반 앱**입니다.
차량 블루투스에 탑승하면 알림이 자동으로 켜지고, 출발 순간에만 실시간으로
**차량 상태 → 결빙 주의·날씨 → 최신뉴스 → 경제뉴스**를 음성으로 브리핑합니다.
하차하면 알림이 꺼지면서 **정확한 주차 위치**를 저장합니다.

- 패키지명: `com.example.teslacam` (기존 설치본 위 덮어쓰기 설치로 저장된 API 키·토큰 보존)
- 버전: `versionName "1.2.5"`, `versionCode 19` (minSdk 26 / targetSdk 35)
- 저장소: `https://github.com/vaiosnack/My-Tesla` (`main`)

---

## 1. 화면 구성

하단 탭은 **홈 / 설정 / 기록** 3개이고, 별도로 **차량 상태 전체 화면**, **테슬라 API 설정 팝업**, 다크 테마 **운전 간편 화면**이 있습니다.

### ① 홈
- 상단: `마이테슬라` + **온라인/오프라인** 상태 배지
- **알림 스위치 카드**: 기본값 **OFF**. 수동으로 켜고 끌 수 있고, 탑승 시 자동으로 ON 됩니다.
- **차량 카드**: 차량번호/이름 + **`자세히 ›`**, 배터리 % · 주행가능거리(km) · `한도 XX%` 배지, 배터리 바,
  상태 배지(`잠금됨`/`잠금 해제`, `센트리 ON/OFF`, `실내 XX°`, `외부 XX°`), `충전 상태 · 타이어 42/42/43/42 psi`
- **빠른 버튼 3개**: `공조 예열` / `브리핑`(수동 즉시 재생) / `주차 공유`
- **제어 버튼**: `도어 잠금` · `도어 해제` · `트렁크 열기` · `트렁크 닫기` · `프렁크 열기` + 진행 상태 한 줄(`차량 깨우는 중…` → `명령 실행 중…` → `도어 잠금 완료`/실패 사유)
- **브리핑 미리보기**: `브리핑`을 누르면 읽은 문장과 불러온 항목(`차량 · 날씨 · 뉴스 3 · 경제 3`)을 아래에 표시
- **마지막 주차 위치 카드**: 위치(좌표), 시각 · 배터리 %, `지도에서 열기`
- 다크 버튼: **`운전 간편 화면`**
- **화면을 아래로 당기면 새로고침**: 절전 차량이면 자동으로 깨워(wake_up) 최신 상태를 갱신하고, 성공·실패 모두 스피너를 멈춥니다.

### ② 차량 상태 전체 (`자세히 ›`)
- 헤더 `‹ 차량 상태` + **`새로고침`**(절전 차량이면 자동 `wake_up` 후 최대 ~28초 대기해 갱신) — 화면을 아래로 당겨도 새로고침됩니다.
- v1.1.1 화면 여백: Android 15 edge-to-edge에서도 모든 화면의 상단(상태 표시줄·컷아웃)과 하단(내비게이션 바·키보드)이 잘리지 않도록 시스템 바 여백을 적용하고, 밝은/어두운 배경에 맞춰 상태 표시줄 아이콘 대비를 맞춥니다.
- 4개 카드: **배터리 · 충전**(잔량/주행가능, 충전 상태·한도, 남은 시간, 충전 출력, 배터리 히터, 충전 포트),
  **온도 · 공조**(실내/실외, 공조·목표 온도, 시트 열선, 핸들 열선),
  **열림 · 보안**(도어 잠금·센트리, 도어 4개, 트렁크/프렁크, 창문 4개, 발렛 모드),
  **타이어 · 주행 · 차량**(타이어 4륜 psi, 기어·속도 km/h, 누적 주행거리 km·SW 버전)
- 응답에 없는 값은 모두 `-`로 안전하게 표시

### ③ 설정 (단일 화면 · 기능 ON/OFF)
- **차량 블루투스** 기기 선택 행(`선택` 버튼 → 페어링 목록. MAC 주소 최우선, 미선택 시 이름 키워드 폴백)
- **브리핑 시작** 세그먼트 3개: `운전 시작`(기본) / `BT 연결 시` / `수동`
- 기능 ON/OFF 토글 + 기준값:
  | 기능 | 기준값 | 기본값 |
  |---|---|---|
  | 탑승 시 알림 자동 ON | – | ON |
  | 차량 상태 브리핑 | – | ON |
  | 날씨 브리핑 | – | ON |
  | 최신뉴스 브리핑 | 건수 | 3 |
  | 경제뉴스 브리핑 | 건수 | 3 |
  | 결빙 주의 안내 | 온도 °C | 3.0 |
  | 타이어 저압 경고 | PSI | 36 |
  | 충전 미연결 알림 | 배터리 % | 30 |
- 하단 파란 버튼 **`저장`** — 모든 토글·숫자를 검증(SettingsValidator)한 뒤 저장하고 짧은 Toast
- 그 아래 **`테슬라 API 설정`** → 별도 팝업 다이얼로그

### ④ 테슬라 API 설정 (별도 팝업 다이얼로그)
- 리전(한국/북미 · 유럽 · 중국), Client ID, Client Secret, Refresh Token, 차량 VIN,
  **가상 키 개인키(PEM)**(선택, v1.2.0), 프록시 URL(선택)
- **가상 키 개인키(PEM)**: 차량에 등록한 가상 키의 EC P-256 개인키를 붙여넣거나 **`PEM 파일 선택`**(SAF)으로 불러옵니다.
  - PKCS#8(`-----BEGIN PRIVATE KEY-----`)·SEC1(`-----BEGIN EC PRIVATE KEY-----`) 둘 다 지원하며, EC P-256(prime256v1)만 받습니다.
  - 저장 전에 해석·공개키 일치까지 검증하고, 실패하면 이유를 칸 아래에 표시하며 아무것도 저장하지 않습니다.
  - 저장된 뒤에는 다른 비밀값처럼 `•••••••••• (저장됨)` 안내만 보이고, 칸을 비운 채 다른 값만 저장해도 기존 PEM을 덮어쓰지 않습니다.
  - 입력칸 아래 상태 줄: **`직접 서명 사용 가능`**(PEM 저장됨) / `프록시 사용`(프록시 URL 우선) / `서명 설정 필요`.
- 다시 열면 저장된 리전·Client ID·VIN·프록시를 그대로 채우고, 비밀값이 저장돼 있으면 `•••••••••• (저장됨)` 안내만 보여 줍니다.
  비밀값 칸을 비워 두고 다른 칸만 저장해도 저장된 비밀값을 덮어쓰지 않습니다(새 값을 입력했을 때만 교체).
- 상태 배지: `연결됨 (값 자동 유지)`(연결 테스트 성공) / `저장됨 (연결 테스트 전)` / `미설정` / `오류` — 열자마자 빨간 오류를 띄우지 않습니다.
- 하단 버튼: `연결 테스트` / `저장`, 우상단 `X` 닫기
- Client Secret · Refresh Token · Access Token · **가상 키 개인키 PEM**은 `TeslaSecureStore`(Android Keystore AES-GCM)에만 암호화 저장하며
  평문·백업·로그에 남기지 않습니다. 기존 키 이름을 그대로 써서 이전 설치본의 저장값이 유지됩니다.

### ⑤ 운전 간편 화면 (`SimpleDriveActivity`, 다크 테마)
- 상단 카드: 배터리 %, 주행가능거리, `실내 XX° · 외부 XX° · 잠금 · 센트리 ON`, `타이어 ○○/○○/○○/○○ psi · 한도 XX%`
- 대형 버튼: `알림 중지/시작` · `공조 예열` · `도어 잠금` · `도어 해제` · `트렁크 열기` · `트렁크 닫기` · `프렁크 열기`
- 하단 행: `브리핑` · `주차 공유` (브리핑 미리보기는 상단 상태 줄 아래에 표시)

### ⑥ 기록 탭
- 최근 주행 요약 목록(출발~도착 시각 · 거리 · 시간, 최신순 최대 100건)
- 하단 `백업` / `복원` 버튼 — SAF(Storage Access Framework)로 JSON 파일 1개.
  **비밀값(Client Secret·토큰)은 백업에서 제외**하며, 복원은 `tmp → fsync → rename` 원자적 교체,
  손상 파일·형식 불일치·비밀값 키 포함 파일은 거부합니다.

---

## 2. 알림 기본 OFF → 탑승 시 자동 ON / 하차 시 자동 OFF

- 알림 스위치(`alertsEnabled`)의 **기본값은 `false`(OFF)** 입니다.
- 차량 블루투스 오디오 연결(`ACL_CONNECTED`, A2DP, HEADSET — 중복 이벤트는 `BluetoothEventDeduplicator`로 방어) 시
  `탑승 시 알림 자동 ON`이 켜져 있으면 **자동으로 알림 ON** + 포그라운드 서비스(`MyTeslaService`) 시작.
  - 사용자가 직접 끈 상태(`autoStartManualStop`)는 같은 연결이 유지되는 동안 존중합니다(새 연결에서 해제).
  - 앱을 열었을 때(`MainActivity.onResume`) 이미 차량 블루투스가 연결돼 있고 수동 중지 상태가 아니면 알림 ON.
- 블루투스 **최종 해제** 시 **자동으로 알림 OFF** + 서비스 종료 + 주차 위치 저장(아래 4번).
- v1.2.5: 차량 블루투스가 연결될 때마다(1회성이 아니라 연결 → 해제 → 재연결 마다) **푸시 알림(헤드업 배너)**과 **음성 안내**("차량 블루투스가 연결되었습니다.")를 냅니다.
  알림 자동 ON/OFF·수동 중지·권한 상태와 무관하며, 같은 연결의 ACL/A2DP/HEADSET 연속 중복만 5초 창으로 걸러 냅니다.
- 규칙은 순수 클래스 `BoardingAlertPolicy`로 분리해 단위 테스트로 검증합니다.

---

## 3. 운전 시작 시 실시간 브리핑 (저장하지 않음)

> **브리핑 내용은 파일로 저장(캐시)하지 않습니다.** 시작되는 그 순간에만 HTTPS로 읽어 와 TTS로 읽고 버립니다.

### 시작 시점 (`브리핑 시작`)
| 모드 | 트리거 |
|---|---|
| `운전 시작` (기본) | 차량 BT 연결 상태에서 GPS 속도 **≥ 7 km/h가 2.5초 유지**(`DriveStartDetector`, 5~10 km/h·2~3초 범위). 지하주차장 등 GPS 미수신 시 **25초 폴백** |
| `BT 연결 시` | 차량 BT 연결 직후 |
| `수동` | 홈/운전 간편 화면의 `브리핑` 버튼 |

자동 브리핑은 같은 출발에서 5분 쿨다운으로 중복 재생을 막습니다. (v1.2.2부터 30분, v1.2.4부터는 **실제 발화 요청이 성공했을 때만** 쿨다운 시각을 기록합니다.)

### 순서와 문장
1. **차량 상태** — 배터리 %, 주행가능거리, 타이어 공기압(PSI), 문/트렁크/프렁크/창문 열림 경고, 타이어 저압 경고
2. **결빙 주의 + 날씨** — 테슬라 실외 온도(없으면 날씨 현재 기온)가 기준(기본 3.0°C) 이하이면 결빙·블랙아이스 주의.
   날씨는 Open-Meteo HTTPS(무료·키 없음)에서 오늘 최고/최저·현재 기온·강수 한 줄
3. **최신뉴스** — Google 뉴스 한국어 RSS 상위 N건(기본 3)
4. **경제뉴스** — Google 뉴스 비즈니스 토픽 RSS(비면 검색 RSS 폴백) 상위 N건(기본 3)

- RSS 제목 정제(`NewsRssParser`): CDATA·HTML 태그 제거, HTML 엔티티 디코딩, 언론사 접미사(` - 연합뉴스` 등) 제거
- 오프라인·타임아웃(연결 3초 · 읽기 3.5초)·XML/JSON 파싱 실패 항목은 **크래시 없이 조용히 생략**하고 성공한 항목만 읽습니다.

---

## 4. 원격 제어 · 자동 깨우기 (v1.1.0)

- 제어 버튼(`공조 예열`, `도어 잠금/해제`, `트렁크 열기/닫기`, `프렁크 열기`)이나 「차량 상태」의 `새로고침`을 누르면
  먼저 차량 상태를 확인하고, **절전/오프라인이면 `POST /api/1/vehicles/{id}/wake_up` 후 온라인이 될 때까지 폴링**(2초 간격, 최대 28초)합니다.
- 온라인이 되면 명령을 보내고, 그래도 `408`이면 짧게 쉬었다가 `wake_up` 후 **한 번만** 재시도합니다.
- **백그라운드 주기 조회는 절대 차량을 깨우지 않습니다**(`wakeIfAsleep = false`).
- `트렁크 열기/닫기`, `프렁크 열기`는 보내기 전에 현재 상태를 확인해 이미 원하는 상태면 명령을 보내지 않고 `이미 열려 있어요`/`이미 닫혀 있어요`를 안내합니다(뒤집힘 방지). 단, 상태 조회가 403 등으로 실패하면 확인을 건너뛰고 명령을 보냅니다(v1.2.1). 도어 잠금/해제는 차량 상태 갱신 지연으로 잘못 막히지 않도록 상태 확인 없이 항상 보냅니다.
- Fleet API 본문: `actuate_trunk` `{"which_trunk":"rear"|"front"}`, `door_unlock`·`door_lock` `{}`.
- `actuate_trunk`·`door_unlock`·`door_lock`은 서명된 차량 명령이 필요합니다. v1.2.0부터는
  ① 프록시 URL이 있으면 프록시 ② 없으면 저장된 **가상 키 개인키(PEM)**로 휴대폰에서 직접 서명 ③ 둘 다 없으면
  `가상 키 개인키(PEM) 또는 프록시 URL 설정이 필요해요`로 안내하고 보내지 않습니다.
- 진행 상태: `명령 준비 중…` → `차량 깨우는 중…` → `명령 실행 중…` → `완료`(또는 오류 문구)
- `auto_conditioning_start` 등 공조 명령은 기존처럼 Fleet API REST로 보냅니다.

### 4-1. 온디바이스 직접 서명 — Vehicle Command Protocol (v1.2.0)

프록시 서버·Mac mini 없이 **휴대폰 안에서 테슬라 Vehicle Command Protocol(VCP) 세션을 맺고 명령을 서명**해
`POST /api/1/vehicles/{vin}/signed_command`로 보냅니다. `tesla/vcp/`의 순수 Kotlin 구현(외부 protobuf 런타임 없음)이며
공식 오픈소스 `github.com/teslamotors/vehicle-command`(pkg/protocol, internal/authentication, connector/inet)의 Fleet API 경로를 그대로 따릅니다.

- **키**: 설정에 저장한 EC P-256 개인키 PEM에서 비압축 공개키(`0x04‖X‖Y`)를 유도합니다. PEM은 `TeslaSecureStore`에만 암호화 저장되고
  APK·저장소·로그에 남지 않습니다.
- **핸드셰이크**: `SessionInfoRequest`(도메인 `DOMAIN_VEHICLE_SECURITY`)를 `/signed_command`로 보내 `SessionInfo`(counter·publicKey·epoch·clock_time·flags)와
  `session_info_tag`를 받고, `HMAC-SHA256(HMAC-SHA256(K,"session info"), 메타데이터‖SessionInfo)`로 응답을 검증합니다.
  키 합의는 ECDH P-256 → `K = SHA1(X)[:16]`.
- **명령 서명**: `BUILD` 시 명령마다 반증 카운터 +1, `expires_at = (now + 10초 − timeZero)`(초)으로 메타데이터(TLV: signature type·domain·VIN·epoch·expires_at·counter·flags)를 만들고
  - 도메인에 detached 플래그가 없으면(이 차량 VCSEC 세션 flags=0) **HMAC-SHA256** (`K' = HMAC-SHA256(K, "authenticated command")`, tag = HMAC(K', metadata‖payload)) → `HMAC_Personalized_data`
  - detached 플래그가 있으면 명령 종류는 평문 prefix로 두고 파라미터만 **AES-128-GCM**(AAD = SHA256(metadata), 12바이트 nonce, 16바이트 tag) → `AES_GCM_Detached_data`
  을 넣어 `RoutableMessage`를 만듭니다(flags=2 `FLAG_ENCRYPT_RESPONSE`).
- **VCSEC 명령 매핑**(공식 `tesla-control`과 동일):
  - `도어 잠금해제` → `UnsignedMessage.RKEAction = RKE_ACTION_UNLOCK(0)`
  - `도어 잠금` → `UnsignedMessage.RKEAction = RKE_ACTION_LOCK(1)` (v1.2.1 추가)
  - `트렁크 열기` → `ClosureMoveRequest.rearTrunk = CLOSURE_MOVE_TYPE_MOVE(1)`
  - `트렁크 닫기` → `ClosureMoveRequest.rearTrunk = CLOSURE_MOVE_TYPE_CLOSE(4)`
  - `프렁크 열기` → `ClosureMoveRequest.frontTrunk = CLOSURE_MOVE_TYPE_MOVE(1)`
- **응답 처리**: `signedMessageStatus.signed_message_fault` 확인 → OK면 `AES_GCM_Response_data`가 있을 때 응답 메타데이터(TAG_REQUEST_HASH = `[signature type]‖tag[:16]` 등)로 AES-GCM 복호화 →
  `FromVCSECMessage`의 `commandStatus`(WAIT=바쁨, ERROR=오류) · `nominalError`(예: 주차 상태 아님)를 한국어 문구로 안내합니다.
- **재동기화**: `INVALID_SIGNATURE`·`INVALID_TOKEN_OR_COUNTER`·`BAD_PARAMETER`·`INCORRECT_EPOCH`·`TIME_EXPIRED`·`TIME_TO_LIVE_TOO_LONG`(또는 VCSEC 앱 계층 카운터/에포크 오류)이면
  세션을 버리고 **새 핸드셰이크를 한 뒤 딱 한 번만** 다시 보냅니다.
- 세션은 프로세스 메모리에 도메인별로 캐시하며(epoch·counter·clock offset), PEM·VIN이 바뀌면 새로 맺습니다.
- HTTP 408/503(`vehicle unavailable`)은 절전으로 보고 기존 자동 깨우기·재시도 흐름을 탑니다. 401은 토큰 갱신 후 한 번 재시도합니다.
- 검증: 순수 클라이언트/암호/메시지 로직은 JVM 단위 테스트로, 그리고 독립 Python `cryptography` 벡터와
  공식 Go `vehicle-command`의 `authentication.Verifier`로 4개 명령의 서명 요청을 교차 검증했습니다(개발 시 일회성 하네스, 저장소 미포함).
- 상태 조회는 `vehicle_data?endpoints=charge_state;climate_state;vehicle_state;drive_state`로 요청합니다(v1.1.1에서 `location_data` 제거).
  토큰에 `vehicle_location` 스코프가 없어 HTTP 403(`missing scopes vehicle_location`)이 오면 위치 의존 섹션을 뺀 `charge_state;climate_state;vehicle_state`로 한 번 자동 재시도해 배터리·충전·온도·공조·열림·보안·타이어·주행거리·SW는 그대로 표시합니다. 다른 403·오류는 재시도하지 않고 그대로 안내합니다.

### 4-2. v1.2.1 실차 테스트 후 수정

- **도어 잠금 추가**: `DOOR_LOCK`(`door_lock` · VCP `RKE_ACTION_LOCK(1)` · payload `1001`)을 명령 모델·VCP 매핑·저장소·홈/운전 간편 화면 버튼까지 연결했습니다. `도어 해제` 버튼 문구도 `도어 해제`로 맞췄습니다.
- **트렁크 상태 가드 완화**: `checkStateGuard`에서 `vehicle_data`가 403·408·기타 오류로 실패해도 명령을 막지 않고 그대로 보냅니다(401만 토큰 갱신 재시도). 차량 상태 값 `rt`·`ft`·도어 열림은 boolean뿐 아니라 숫자(0/1)·문자열(`"0"`/`"1"`)도 파싱합니다. 공식 매핑(`trunk-open`=MOVE 1, `trunk-close`=CLOSE 4, `frunk-open`=MOVE 1)을 재검증해 테스트로 고정했습니다.
- **명령 결과 표시**: 버튼마다 `도어 잠금 완료` / `트렁크 열기 실패 — 사유`처럼 명령 이름과 결과를 상태 줄·토스트로 보여 줍니다.
- **브리핑 무음 수정**
  - Android 11+ 패키지 가시성: 매니페스트에 `<queries>` 로 `android.intent.action.TTS_SERVICE`를 선언했습니다. 이 선언이 없으면 갤럭시 등에서 TextToSpeech 초기화가 실패해 브리핑이 조용히 무음이 됩니다.
  - TTS를 내비 안내 스트림(`USAGE_ASSISTANCE_NAVIGATION_GUIDANCE`)에서 **일반 미디어 스트림(`USAGE_MEDIA`)**으로 바꿨습니다.
  - 오디오 포커스가 거절돼도 경고 로그만 남기고 발화를 계속합니다.
  - 엔진 초기화 실패·한국어 데이터 누락·재생 요청 거절·재생 오류를 화면 상태 줄에 표시하고, 미디어 볼륨이 0이면 `미디어 볼륨이 꺼져 있어요`를 함께 안냅니다.
  - 「운전 시작」 모드에서 서비스가 실행되면 차량 BT 연결 판정과 무관하게 `DriveStartDetector`를 무장합니다(판정 불일치로 자동 브리핑이 영원히 울리지 않던 문제). 5분 쿨다운으로 건너뛰면 로그를 남깁니다.
  - 수동 `브리핑`은 서비스 상태·쿨다운과 무관하게 화면에서 즉시 실행되고, 불러온 항목과 읽을 문장을 미리보기로 보여 줍니다. 차량·날씨·뉴스 중 일부만 성공해도 성공한 것만 읽습니다.

### 4-3. v1.2.2 브리핑·공기압·TTS·알림 자동 활성화 수정

- **브리핑 반복 발화 수정**: 주행 세션(서비스 인스턴스)당 자동 브리핑 정확히 1회(`DepartureBriefingGate`), 자동 브리핑 쿨다운 5분 → **30분**, 「운전 시작」 25초 폴백은 실제 차량 BT가 연결된 경우에만 허용(BT 끊김 시 실제 주행 속도 7km/h 유지 또는 수동 브리핑만).
- **브리핑에서 타이어 공기압 제외**: `formatBriefing()`은 배터리 %·주행가능거리 km만 읽고, 안전 경고(`safetyWarning` — 타이어 저압·문/트렁크 열림)는 음성 문장에 합치지 않고 **푸시 알림으로만** 보냄.
- **더 사람스러운 TTS**: Google 한국어 TTS(`com.google.android.tts`) 자동 우선, 한국어 음성 품질 점수화(고품질·ko-KR·네트워크 시 우선, 오프라인은 로컬 폴백), 설정에 **말하기 속도(0.90~1.20, 기본 0.96)·피치(0.90~1.10, 기본 1.00)·엔진·음성 선택·미리 듣기** 추가, 발화 직전 단위(`km`→킬로미터, `%`→퍼센트, `°C`→도, `psi`→피에스아이)와 문장부호 호흡 정리.
- **알림 자동 활성화 수정**: 연결 이벤트(ACL/A2DP/HEADSET)에서 `autoStartManualStop`을 지우지 않고 실제 하차 시에만 해제, `startServiceSafely()` 성공 시에만 `alertsEnabled=true` 저장, BT 중복 방어 상태를 SharedPreferences에 저장해 프로세스 재시작에도 유지, UI 스위치를 실제 서비스 실행 상태와 동기화.
- **수동 중지 시 주차 스냅샷 보호**: `ACTION_STOP`·스위치 OFF로 종료하면 `saveOnServiceDestroy()`를 건너뛰어 주행 중 좌표가 주차 위치를 덮어쓰지 않음.
- **종료 배터리 보정 안전장치**: 최근 15분 안에 끝났고 아직 종료 배터리가 없으며 하차 시각 이전인 기록만 1건 보정해, Doze로 늦어진 확인이 새 주행을 오염시키지 않음.
- **수동 브리핑 직후 중복 방지**: 수동 브리핑도 실제 발화가 시작되면 `lastDepartureBriefingAtMillis`를 기록(수동 자체는 쿨다운 없음).
- **GPS 정확도 필터**: `TripTracker.onLocation(..., accuracyMeters)`가 정확도 > 50m 좌표를 이동 거리 누적에서 제외.

### 4-4. v1.2.3 음성 미리듣기 앱 멈춤 수정

- **원인**: v1.2.2 `TtsHelper.toCandidate()`가 음성 하나마다 `engine.defaultVoice?.name` Binder IPC를 반복 호출했다.
  Google TTS는 음성이 수백 개(300~500개)라 메인 스레드에서 이 IPC가 수백 번 동기 실행돼 앱이 그대로 멈췄다(ANR/프리징).
  `engine.voices`·`setVoice`·`koreanVoices()`·`updateSettings()`·`old.shutdown()`도 모두 메인 스레드에서 실행됐다.
- **한국어 선행 필터 + `defaultVoice` 1회 조회**: 음성 목록에서 `locale.language == "ko"`만 먼저 추린 뒤 후보로 변환하고,
  `defaultVoice` 조회는 한국어 음성이 있을 때 **딱 한 번만** 한다(`TtsVoiceCatalog`).
- **단일 작업 스레드로 이동**: 엔진 생성·`engine.voices`·`setVoice`·`setSpeechRate/Pitch`·`setLanguage`·발화 요청·`old.shutdown()`을
  전용 작업 스레드(`MyTeslaTts`)에서 순서대로 처리한다. 메인 스레드는 `engine.voices` 같은 Binder IPC를 하지 않는다.
- **음성 선택 목록 비동기 조회**: `TtsHelper.loadKoreanVoices()`가 작업 스레드에서 목록을 읽고 콜백으로 전달하며,
  설정 화면(`showTtsVoicePicker`)은 결과가 오면 다이얼로그를 연다. 미리 듣기 버튼은 연타 보호(1.2초)로 한 번만 처리한다.
- **엔진 세대 번호**: `TtsEngineGeneration`으로 재초기화할 때마다 세대를 올려 이전 엔진의 늦게 도착한 `onInit` 콜백을 무시한다.
- **변경분만 적용**: `TtsSettingsDiff`로 속도·피치만 바뀌면 음성 재선택(`engine.voices` 조회) 없이 `setSpeechRate`·`setPitch`만 적용한다.
- **로컬 음성 폴백**: 고른 음성의 `setVoice`가 실패·예외(네트워크 음성 지연 포함)면 네트워크가 필요 없는 로컬 한국어 음성으로 즉시 폴백한다.
- **단위 테스트**: `V123FixesTest` — 한국어 선행 필터·`defaultVoice` 1회 조회·한국어 없을 때 0회, 표시 정렬·로컬 폴백,
  속도/피치 변경 시 음성 재선택 생략, 음성/엔진 변경 분류, 엔진 세대 무효화(동시 재초기화 포함).

### 4-5. v1.2.4 자동 브리핑이 안 나오던 버그 수정

- **30분 쿨다운 선기록 제거**: `MyTeslaService.triggerAutoBriefing()`이 브리핑을 만들기 전에 `lastDepartureBriefingAtMillis`를 먼저 저장해,
  생성 실패·빈 문장·TTS 거절 시에도 30분 동안 자동 브리핑이 통째로 막혔다.
  이제 `AutoBriefingCoordinator`가 판단만 하고, `BriefingEngine.build()` 성공 후 **TTS 발화 요청이 실제로 성공(`spoken || hasPendingOrActiveSpeech`)했을 때만** 쿨다운 시각을 기록한다.
  `DepartureBriefingGate`에 `markSpoken()`/`resetIfNotSpoken()`을 분리해 실패 시 같은 세션의 다음 트리거에서 재시도한다(성공 후에는 세션당 1회·30분 쿨다운 유지).
- **수동 `브리핑`과 자동 쿨다운 분리**: 홈·운전 간편 화면의 수동 `[브리핑]`은 `lastDepartureBriefingAtMillis`를 갱신하지 않는다.
  집에서 수동으로 들어 본 뒤 30분 안에 차에 타도 탑승·출발 자동 브리핑이 정상 발화한다.
- **실제 BT 연결 사실 전달(`fromBtConnect`)**: `BluetoothReceiver`가 실제 차량 BT 연결 이벤트를 받으면 `AutoStartSupport.startServiceSafely(..., fromBtConnect = true)` → `MyTeslaService.start(context, fromBtConnect = true)`로 서비스에 전달한다.
  연결 직후 A2DP/HEADSET 프로필 바인딩이 아직 끝나지 않아 `isTargetDeviceConnected()`가 false여도(`BtConnectSessionPolicy`), fromBtConnect 세션은 25초 폴백을 허용하고 BT 명시적 해제(`onDestroy`·`ACTION_STOP`) 전까지 재조회 false로 폴백 허용을 덮어쓰지 않는다.
  `BootReceiver`, 앱을 열었을 때의 자동 ON, 스위치 수동 ON(차량 BT 연결 확인 시)도 `fromBtConnect=true`를 넘긴다.
- **서비스 실행 중 BT 재연결 재무장**: 서비스가 이미 실행 중(`locationUpdatesStarted == true`)이어도 `ACTION_START`가 `fromBtConnect = true`로 들어오면 즉시 빠져나가지 않고,
  「운전 시작」이면 감지를 다시 무장(폴백 허용), 「BT 연결 시」면 브리핑을 즉시 시도한다. `BluetoothReceiver`도 `ALREADY_ON`일 때 재무장 요청을 보낸다(같은 연결의 늦은 프로필 이벤트는 시각을 유지하고 폴백 허용만 보장).
- **서비스 TTS 리스너**: `MyTeslaService`의 `TtsHelper`에 `TtsListener`를 연결해 준비·대기·시작·경고·오류를 `Log.i`/`Log.w`로 남긴다.
- **단위 테스트**: `V124FixesTest` — 쿨다운 선기록 방지·실패 후 재시도·성공 후 세션 1회/30분, 수동 브리핑 후 자동 정상 동작,
  fromBtConnect 폴백 허용 유지, 실행 중 fromBtConnect 재수신 재무장/BT_CONNECT 트리거.

### 4-6. v1.2.5 차량 블루투스 연결 알림 + 음성 안내

- **매 연결마다 푸시 알림**: `BluetoothReceiver.handleConnected()`가 `BluetoothEventDeduplicator.shouldHandleConnect()`를 통과한 직후
  `AutoStartNotifier.notifyBtConnected(context, 기기명)`을 호출합니다. 알림 자동 ON/OFF·수동 중지·권한 부족·서비스 실행 여부와 무관하게
  매 연결마다 표시하며, 60초 같은 별도 반복 차단은 두지 않습니다(같은 연결의 ACL/A2DP/HEADSET 연속 중복만 5초 창으로 필터).
  - 전용 채널 `bt_connected_channel`(`IMPORTANCE_HIGH` — 헤드업 배너·기본 소리/진동), 전용 ID `2012`(권한 안내 `2010`과 분리),
    `setOnlyAlertOnce(false)`라 재연결 시마다 다시 울립니다. 탭하면 `MainActivity`가 열립니다.
  - 문구: 제목 `차량 블루투스 연결됨`, 내용 `{기기명}에 연결됐어요.` — 기기명은 실제 연결 기기 이름 → 설정 키워드 → `차량 블루투스` 순.
  - `POST_NOTIFICATIONS` 권한이 없으면 로그만 남기고 안전하게 넘어갑니다.
- **매 연결마다 음성 안내**: `차량 블루투스가 연결되었습니다.`를 기존 `TtsHelper`(설정의 음성·속도·피치·볼륨, `USAGE_MEDIA` 스트림)로 말합니다.
  A2DP 연결 직후 차량 오디오 라우팅을 기다리도록 1.2초(`BtConnectAnnouncePolicy.ANNOUNCE_DELAY_MS`) 지연 뒤 발화합니다.
  - **서비스 경로**: `BluetoothReceiver`가 `AutoStartSupport.startServiceSafely(..., fromBtConnect = true, announceBtConnect = true)`로 서비스를
    시작하거나 이미 실행 중인 서비스에 전달하면 **서비스의 TtsHelper만** 발화합니다(새 extra `EXTRA_ANNOUNCE_BT_CONNECT` — 앱 열기·재부팅의
    `fromBtConnect=true`와 분리해 새 연결이 아닌 경우에는 안내하지 않음).
  - **Receiver fallback 경로**: `autoAlertsOnBoard=false`·`manualStopped=true`·`canAutoStart=false`·서비스 시작 실패처럼 서비스가 맡지 못하면
    Receiver가 `goAsync()`로 짧게 `TtsHelper`를 초기화해 발화하고, 완료·오류·최대 8초 타임아웃(`RECEIVER_TIMEOUT_MS`)에 반드시 `shutdown()` 후
    `pendingResult.finish()`합니다. 서비스로 전달된 연결에서는 fallback이 돌지 않아 한 연결에서 두 번 말하지 않습니다.
  - **브리핑과 조율**: `BT_CONNECT` 자동 브리핑이 같은 순간 준비되면 연결 안내를 먼저 큐에 넣고 브리핑은 `QUEUE_ADD`로 이어 말해
    `QUEUE_FLUSH`가 안내를 자르지 않게 합니다. 엔진 초기화 전 대기도 `TtsHelper`가 목록으로 보관해 안내 뒤에 브리핑을 순서대로 발화합니다.
- **단위 테스트**: `V125FixesTest` + `BluetoothEventDeduplicatorTest` — 전용 채널/ID, 기기명 선택, 실행 주체 분기, 지연·타임아웃·안내 창 경계,
  extra 키 분리, 연결 → 중복 → 해제 → 재연결 → 해제 → 재연결에서 매 연결 정확히 1회 통과.

---

## 5. 주차 위치 정확도 설계 (`ParkingLocationSelector`)

예전에는 블루투스 해제 순간 주행 중 받았던 오래된 위치 캐시(도로 위 좌표)가 주차 위치로 저장되는 문제가 있었습니다.
v1.0.0은 아래 규칙으로만 주차 위치를 저장·보강합니다.

1. **폰 위치는 신선(측정 시각 ≤ 60초)하고 정차(speed < 2.0 m/s)** 일 때만 채택.
   BT 해제 즉시 폰에 **새 현재 위치(`getCurrentLocation`, 짧은 타임아웃)** 를 요청합니다.
2. **이동 중(speed ≥ 4.0 m/s)** 이거나 **오래된 캐시(> 120초)** 는 거부 — 기존 유효 주차 위치를 보존하거나
   `정확한 주차 위치 미확인` 상태로 표시합니다(덮어쓰지 않음).
3. 테슬라 API 응답의 `drive_state.latitude / longitude`가 있고 **주차 상태(`shift_state == "P"` 또는 null,
   `speed == 0` 또는 null)** 이면 **차량 실제 좌표로 덮어쓰기 보강**(가장 정확하므로 우선).
4. 90초 뒤 `TeslaParkingCheckReceiver`가 온라인일 때만 차량 정보를 병합하고,
   배터리가 기준 미만 + 충전 미연결이면 알림을 보냅니다(절전 차량은 깨우지 않음).

---

## 6. 프라이버시 · HTTPS 통신 노트

- 앱은 평문 HTTP를 허용하지 않습니다(`usesCleartextTraffic="false"`). 모든 외부 통신은 HTTPS입니다.
- **Open-Meteo**(`api.open-meteo.com`) — 날씨 브리핑/결빙 판단에 필요할 때만, 좌표를 소수 넷째 자리(≈11m)로 낮춰 1회 전송합니다. API 키 없음.
- **Google 뉴스 RSS**(`news.google.com/rss`) — 최신뉴스·경제뉴스 브리핑을 켰을 때만, 브리핑 시작 순간에 1회 요청합니다.
- **Tesla Fleet API**(`fleet-api.prd.*.vn.cloud.tesla.com`, 선택 시 프록시 URL) — Client ID·Secret·Refresh Token·차량 VIN으로
  토큰 갱신·차량 상태 조회·공조 명령을 보냅니다. refresh token은 갱신마다 1회용으로 회전하며 암호화 저장소에 즉시 덮어씁니다.
- 위치·설정·주차 스냅샷은 기기 안에만 저장되고, 날씨·뉴스 요청에는 계정 정보·차량 식별자가 붙지 않습니다.
- `allowBackup="false"` — 클라우드 백업 대상에서 제외. 설정 백업 JSON에도 비밀값은 포함되지 않습니다.

---

## 7. 빌드 · 고정 서명키

```bash
export JAVA_HOME=<JDK 17>
export ANDROID_HOME=<Android SDK: platform 35, build-tools 35.0.0>
./gradlew clean testDebugUnitTest lintDebug assembleDebug
```

- **고정 디버그 서명키**: `app/build.gradle.kts`가 아래 순서로 키를 찾아 debug 빌드에 서명합니다.
  1. 환경변수 `MYTESLA_KEYSTORE_PATH` (없는 파일이면 빌드 중단)
  2. 워크스페이스 고정 키 `/workspace/tesla-camera-alert-signing/debug.keystore`
  3. 둘 다 없는 외부 환경(GitHub 클론 등)에서는 AGP 기본 디버그 키로 폴백

  비밀번호 환경변수는 `MYTESLA_KEYSTORE_PASSWORD` · `MYTESLA_KEY_ALIAS` · `MYTESLA_KEY_PASSWORD`(기본값은 Android 표준 디버그 키).
  기존 설치본과 같은 서명키여야 덮어쓰기 설치가 되고 저장된 API 키·토큰이 보존됩니다.
  키스토어 파일(`*.keystore`)은 `.gitignore`로 저장소·소스 zip에서 제외됩니다.
- 서명 확인: `apksigner verify --print-certs app/build/outputs/apk/debug/app-debug.apk`

---

## 8. 코드 구조

```
app/src/main/java/com/example/teslacam/
  briefing/   DriveStartDetector · BriefingEngine · BriefingComposer · NewsRssParser · NewsClient
  data/       AppPreferences · SettingsValidator · BoardingAlertPolicy · BriefingTriggerMode
              BackupCodec · BackupManager
  service/    MyTeslaService · BluetoothReceiver · BootReceiver · AutoStartSupport/Notifier
              TtsHelper · TripTracker · TripHistoryStore · WeatherBriefing · WeatherClient
              BtConnectAnnouncePolicy
  tesla/      TeslaRepository · TeslaHttpClient · TeslaAuthManager · TeslaSecureStore · TeslaDataParser
              TeslaModels · TeslaApiConfig · TeslaRemoteCommands · TeslaStatusScreenFormatter · TeslaEndpoints
              ParkingLocationSelector · ParkingSnapshotHelper · TeslaParkingCheckReceiver
              TeslaAlertEvaluator · TeslaNotifier · TeslaStatusFormatter · ParkingShareFormatter
              TeslaFileStore · TpmsUnitMigrator
  tesla/vcp/  ProtoWire · TeslaVcpMessages · TeslaVcpCrypto · TeslaVcpSessionClient
              (프로토콜 버퍼 와이어 · VCP 메시지 · P-256/키 해석/AES-GCM/HMAC · 핸드셰이크·서명 명령 클라이언트)
  ui/         MainActivity · SimpleDriveActivity · ParkingShareLauncher · EdgeToEdgeInsets
  util/       PermissionHelper · BluetoothConnectionChecker/Rules · BluetoothDeviceMatcher
              BluetoothEventDeduplicator
```

순수 로직(트리거 감지·RSS 파싱·문장 조합·주차 위치 선별·설정 검증·백업 코덱·주행 추적 등)은 Android 의존 없이
JVM 단위 테스트(`app/src/test`)로 검증합니다.
