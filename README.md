# 마이테슬라 (MyTesla) v1.1.1

테슬라 차량(모델 Y 등)을 쓰는 운전자를 위한 **개인용 안드로이드 동반 앱**입니다.
차량 블루투스에 탑승하면 알림이 자동으로 켜지고, 출발 순간에만 실시간으로
**차량 상태 → 결빙 주의·날씨 → 최신뉴스 → 경제뉴스**를 음성으로 브리핑합니다.
하차하면 알림이 꺼지면서 **정확한 주차 위치**를 저장합니다.

- 패키지명: `com.example.teslacam` (기존 설치본 위 덮어쓰기 설치로 저장된 API 키·토큰 보존)
- 버전: `versionName "1.1.1"`, `versionCode 13` (minSdk 26 / targetSdk 35)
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
- **제어 버튼 2×2**: `트렁크 열기` · `트렁크 닫기` · `프렁크 열기` · `도어 잠금해제` + 진행 상태 한 줄(`차량 깨우는 중…` → `명령 실행 중…` → `완료`/오류)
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
- 리전(한국/북미 · 유럽 · 중국), Client ID, Client Secret, Refresh Token, 차량 VIN, 프록시 URL(선택)
- 다시 열면 저장된 리전·Client ID·VIN·프록시를 그대로 채우고, 비밀값이 저장돼 있으면 `•••••••••• (저장됨)` 안내만 보여 줍니다.
  비밀값 칸을 비워 두고 다른 칸만 저장해도 저장된 비밀값을 덮어쓰지 않습니다(새 값을 입력했을 때만 교체).
- 상태 배지: `연결됨 (값 자동 유지)`(연결 테스트 성공) / `저장됨 (연결 테스트 전)` / `미설정` / `오류` — 열자마자 빨간 오류를 띄우지 않습니다.
- 하단 버튼: `연결 테스트` / `저장`, 우상단 `X` 닫기
- Client Secret · Refresh Token · Access Token은 `TeslaSecureStore`(Android Keystore AES-GCM)에만 암호화 저장하며
  평문·백업·로그에 남기지 않습니다. 기존 키 이름을 그대로 써서 이전 설치본의 저장값이 유지됩니다.

### ⑤ 운전 간편 화면 (`SimpleDriveActivity`, 다크 테마)
- 상단 카드: 배터리 %, 주행가능거리, `실내 XX° · 외부 XX° · 잠금 · 센트리 ON`, `타이어 ○○/○○/○○/○○ psi · 한도 XX%`
- 2×3 대형 버튼: `알림 중지/시작` · `공조 예열` · `트렁크 열기` · `트렁크 닫기` · `프렁크 열기` · `도어 잠금해제`
- 하단 행: `브리핑` · `주차 공유`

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

자동 브리핑은 같은 출발에서 5분 쿨다운으로 중복 재생을 막습니다.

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

- 제어 버튼(`공조 예열`, `트렁크 열기/닫기`, `프렁크 열기`, `도어 잠금해제`)이나 「차량 상태」의 `새로고침`을 누르면
  먼저 차량 상태를 확인하고, **절전/오프라인이면 `POST /api/1/vehicles/{id}/wake_up` 후 온라인이 될 때까지 폴링**(2초 간격, 최대 28초)합니다.
- 온라인이 되면 명령을 보내고, 그래도 `408`이면 짧게 쉬었다가 `wake_up` 후 **한 번만** 재시도합니다.
- **백그라운드 주기 조회는 절대 차량을 깨우지 않습니다**(`wakeIfAsleep = false`).
- `트렁크 열기/닫기`, `프렁크 열기`는 보내기 전에 현재 상태를 확인해 이미 원하는 상태면 명령을 보내지 않고 `이미 열려 있어요`/`이미 닫혀 있어요`를 안내합니다(뒤집힘 방지).
- Fleet API 본문: `actuate_trunk` `{"which_trunk":"rear"|"front"}`, `door_unlock` `{}`.
- `actuate_trunk`·`door_unlock`은 서명된 차량 명령이 필요해 **프록시 URL**(https, tesla-http-proxy 등)이 없으면 `프록시 URL 설정이 필요해요`로 안내하고 보내지 않습니다.
- 진행 상태: `명령 준비 중…` → `차량 깨우는 중…` → `명령 실행 중…` → `완료`(또는 오류 문구)
- 상태 조회는 `vehicle_data?endpoints=charge_state;climate_state;vehicle_state;drive_state`로 요청합니다(v1.1.1에서 `location_data` 제거).
  토큰에 `vehicle_location` 스코프가 없어 HTTP 403(`missing scopes vehicle_location`)이 오면 위치 의존 섹션을 뺀 `charge_state;climate_state;vehicle_state`로 한 번 자동 재시도해 배터리·충전·온도·공조·열림·보안·타이어·주행거리·SW는 그대로 표시합니다. 다른 403·오류는 재시도하지 않고 그대로 안내합니다.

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
  tesla/      TeslaRepository · TeslaHttpClient · TeslaAuthManager · TeslaSecureStore · TeslaDataParser
              TeslaModels · TeslaApiConfig · TeslaRemoteCommands · TeslaStatusScreenFormatter · TeslaEndpoints
              ParkingLocationSelector · ParkingSnapshotHelper · TeslaParkingCheckReceiver
              TeslaAlertEvaluator · TeslaNotifier · TeslaStatusFormatter · ParkingShareFormatter
              TeslaFileStore · TpmsUnitMigrator
  ui/         MainActivity · SimpleDriveActivity · ParkingShareLauncher · EdgeToEdgeInsets
  util/       PermissionHelper · BluetoothConnectionChecker/Rules · BluetoothDeviceMatcher
              BluetoothEventDeduplicator
```

순수 로직(트리거 감지·RSS 파싱·문장 조합·주차 위치 선별·설정 검증·백업 코덱·주행 추적 등)은 Android 의존 없이
JVM 단위 테스트(`app/src/test`)로 검증합니다.
