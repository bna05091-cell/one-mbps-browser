# 📱 1Mbps 브라우저 (1Mbps Browser)

밖에서 **1Mbps 속도 제한(QoS)** 에 걸렸을 때 버튼 하나로 저화질 모드를 켜고 끄는 전용 안드로이드 브라우저입니다.
YouTube 같은 웹사이트의 HLS(`.m3u8`) / DASH(`.mpd`) 영상 스트림을 현재 화질 상한 이하로 자동 선택해 덜 끊기게 해 주고, **영상을 틀면 전용 비디오 플레이어(Media3 ExoPlayer)로 자동 연결**해 재생 중 화질 변경과 외부 플레이어 연결까지 지원합니다.

## ⬇️ 다운로드 (APK)

- 최신 Release: <https://github.com/bna05091-cell/one-mbps-browser/releases/latest>
- 직접 다운로드: <https://github.com/bna05091-cell/one-mbps-browser/releases/download/v1.1.1/1Mbps-Browser-v1.1.1.apk>

## ✨ 주요 기능 (v1.1.1)

| 기능 | 설명 |
| --- | --- |
| **영상 자동 감지** | `<video>` 재생(`play`/`playing`) + `fetch`/`XMLHttpRequest` + `WebViewClient.shouldInterceptRequest`로 `.m3u8` · `.mpd` · `.mp4` · `.webm` · `.mov` 스트림 URL과 HLS 마스터의 variant 목록을 실시간 감지합니다(중복 제거 · 디바운스 · 광고/미리보기 제외). |
| **자동 연결 토글 `자동 ON/OFF`** | 켜면 영상을 틀 때 / 미디어 URL이 잡힐 때 **전용 플레이어(`VideoPlayerActivity`)** 로 자동 연결합니다. 기본 ON, SharedPreferences 저장. 같은 URL은 한 번만 자동으로 열어(뒤로가기 후 재오픈 방지) 무한 루프가 없습니다. |
| **`▶ 플레이어` 버튼** | 감지된 영상이 있으면 하이라이트(`▶ 플레이어 · HLS 1080p`)되고, 탭하면 마지막(또는 목록에서 고른) 영상으로 전용 플레이어를 엽니다. |
| **전용 플레이어 (Media3 ExoPlayer)** | User-Agent · Referer · **Origin** · Accept · Accept-Language · Cookie(pageUrl+videoUrl 병합·중복 제거) 헤더를 브라우저처럼 전달하고 교차 프로토콜 리다이렉트를 허용합니다. HLS 마스터의 실제 variant 목록으로 **`자동` + `144p/240p/360p/480p/…` 화질 칩**을 만들고, `DefaultTrackSelector`의 `maxVideoSize` · `maxVideoBitrate` · `forceHighestSupportedBitrate` 제한을 즉시 바꿔 **재생 중 화질을 바로 전환**합니다. 지금 재생 중인 해상도/비트레이트 표시, 전체화면 몰입, 화면 회전(자동/가로 고정/세로 고정), 재생·일시정지, 탐색 바. 실패 시 `HTTP 403 거부됨 — Origin/Referer 또는 토큰 만료 가능`처럼 원인·실패 호스트를 보여주는 **오류 패널**(`다시 시도` / `브라우저로 보기` / `↗ 외부로 열기`)을 띄우고 가운데 ▶ 버튼을 숨깁니다. |
| **`↗ 외부로 열기`** | 먼저 `application/x-mpegURL`·`application/dash+xml`·`video/mp4` MIME으로 `ACTION_VIEW`를 시도하고, 앱이 없으면 `video/*` MIME으로 `Intent.createChooser`를 재시도합니다(삼성 비디오·갤러리 등 `video/*`만 지원하는 앱 포함). 현재 선택한 화질(예: `360p`)의 **variant `.m3u8` 직통 주소를 우선 전달**해 외부에서도 저화질로 시작합니다. `title` · `headers`(UA/Referer) extras 포함, 그래도 앱이 없을 때만 토스트 안내. 쿠키는 넘기지 않습니다. |
| **원터치 1M ON / OFF** | 상단 에메랄드 버튼으로 저화질 모드를 즉시 토글. 상태는 저장되며, 켜거나 끌 때 자동 새로고침으로 바로 적용됩니다. |
| **화질 프리셋 칩** | 탭할 때마다 `144p (~300k)` → `240p (~500k)` → `360p (~850k)` → `480p (~1.2M)` 순환 (기본 `360p`, SharedPreferences 저장). 전용 플레이어의 시작 화질 상한으로도 적용됩니다. |
| **필터 횟수 배지** | 툴바의 `필터 N회` — 현재 페이지에서 저화질 필터가 적용된 스트림 수. |
| **주소/검색창** | 도메인이면 `https://` 자동 보완, 검색어면 Google 검색. 뒤로 · 홈 · 새로고침 버튼. |
| **내장 시작 페이지** | `assets/home.html` — 검색창, 바로 가기, 현재 1M 상태 표시, 사용법 안내. |
| **영상 전체화면** | `WebChromeClient.onShowCustomView` 지원, 가로모드 + 시스템 바 숨김(몰입 모드). |
| **저화질 스트림 필터** | `assets/filter.js` — fetch / XHR 가로채기로 HLS 마스터 · DASH 매니페스트 필터링 (fail-safe). |

## 📲 설치 방법 (Android 7.0+)

1. 위 APK를 폰으로 다운로드합니다.
2. 다운로드한 파일을 탭 → **출처를 알 수 없는 앱 허용**(파일을 연 브라우저에 대해) → **설치**.
3. 홈 화면의 **1Mbps 브라우저** 아이콘을 엽니다.
4. 영상이 있는 사이트로 이동한 뒤:
   - **`자동 ON`** 상태면 영상을 틀 때 전용 플레이어가 자동으로 열립니다.
   - 자동으로 안 열리면 상단 **`▶ 플레이어`** 버튼을 누릅니다.
   - 플레이어 안에서 화질 칩(`자동/144p/240p/360p/480p`)을 탭하거나 **`↗ 외부로 열기`**로 VLC·MX Player에 넘깁니다.
   - 브라우저 페이지 자체의 필터는 **`1M ON/OFF`**와 화질 칩으로 조절합니다.

## 📐 화질 프리셋

| 프리셋 | 최대 해상도 | 최대 비트레이트 | 전달값 (`__ONEMBPS_SET__`) |
| --- | --- | --- | --- |
| 144p | 144 | ~300 kbps | `144, 300000` |
| 240p | 240 | ~500 kbps | `240, 500000` |
| 360p (기본) | 360 | ~850 kbps | `360, 850000` |
| 480p | 480 | ~1.2 Mbps | `480, 1200000` |

## ⚙️ 동작 방식

### 1) `filter.js` (브라우저 페이지 안)
- **HLS 마스터 필터**: `#EXT-X-STREAM-INF`가 있는 마스터 플레이리스트에서 `BANDWIDTH`·`RESOLUTION`이 설정값 이하인 variant만 남기고, 하나도 없으면 최소 화질 1개를 유지합니다. `#EXT-X-MEDIA`(오디오/자막), 헤더, 상대 URL·쿼리스트링은 그대로 보존하고 미디어 세그먼트(`#EXTINF`)는 건드리지 않습니다.
- **DASH 필터**: DRM(`ContentProtection`)이 있으면 원본 통과. 비디오 `AdaptationSet`의 `Representation`만 필터링(최소 1개 유지), 오디오·자막은 보존합니다.
- **영상 감지 브리지 (앱 → 페이지 `window.AndroidBridge`)**:
  - `onMediaDetected(url, kind)` — `fetch`/XHR 요청·응답과 `<video>` 재생에서 미디어 URL 감지
  - `onMediaResponse(url, kind, status)` — 위 감지에 페이지가 실제 받은 HTTP 상태(예: `200 OK`)를 함께 전달(플레이어 오류 진단용)
  - `onHlsVariants(masterUrl, variantsJson)` — 마스터의 **모든** variant(절대 URL, height, width, bandwidth, label)를 JSON으로 전달
  - `onVideoPlay(src, preview)` — `<video>` `play`/`playing` 이벤트. 음소거+반복, 15초 미만, 아주 작은 영상은 `preview=true`(자동 연결 제외)
  - 1M OFF여도 감지·variant 전달은 계속 동작합니다(응답 원본은 그대로 통과).
- **fail-safe**: 파싱 실패·예외·비대상 응답은 모두 원본 그대로 통과시켜 재생이 깨지지 않습니다.

### 2) `MainActivity` (브라우저 + 자동 연결)
- `MediaBridge`(`@JavascriptInterface`)와 `shouldInterceptRequest`의 미디어 URL을 메인 스레드에서 **최근 감지 목록**(중복 제거, 최대 8개)으로 관리합니다.
- HLS variant/미디어 플레이리스트·DASH 세그먼트처럼 **부속 요청은 후보에서 제외**해 마스터만 남깁니다.
- 자동 연결은 디바운스(HLS/DASH 네트워크 감지 800ms, 재생 이벤트 450ms) 후 **URL당 1회**만 실행하며, 페이지 이동 시 상태를 초기화합니다.

### 3) `VideoPlayerActivity` (전용 플레이어, Media3 ExoPlayer 1.3.1)
- `DefaultHttpDataSource.Factory`에 User-Agent · Referer · Origin · Accept · Accept-Language · Cookie(중복 제거 병합)를 실어 `DefaultMediaSourceFactory` → ExoPlayer로 재생합니다. `setAllowCrossProtocolRedirects(true)`, 연결/읽기 15초 타임아웃.
- `PlaybackException`의 cause 체인에서 `HttpDataSource.InvalidResponseCodeException`을 찾아 실제 HTTP 코드(`responseCode`)와 실패 URL의 호스트를 오류 패널에 표시하고, 상단을 `HLS · 재생 실패 (HTTP 403)`로 바꿉니다. `브라우저로 보기`는 오류 URL을 자동 재오픈 블랙리스트에 넣고 1M ON 상태로 WebView 페이지를 다시 엽니다.
- 화질 칩 → `DefaultTrackSelector.Parameters`의 `maxVideoSize`/`maxVideoBitrate`/`forceHighestSupportedBitrate` 변경 → 재생을 끊지 않고 즉시 트랙 재선택(HLS variant · DASH representation 전환).
- `variantsJson`이 없으면 백그라운드 스레드로 마스터 `.m3u8`을 직접 받아 파싱합니다(리다이렉트 추적, 8초 타임아웃).
- `onTracksChanged`에서 실제 선택된 트랙의 해상도·비트레이트를 상단에 표시하고, 비디오 트랙이 1개뿐이면 `단일 화질 · 화질 변경 불가`로 전환합니다.

## 🏗️ 빌드

- 순수 Java + AndroidX Media3(`media3-exoplayer`, `media3-exoplayer-hls`, `media3-exoplayer-dash`, `media3-ui` `1.3.1`), AGP `8.5.2` / Gradle `8.7` / JDK 17 / `compileSdk 34` · `minSdk 24` · `targetSdk 34`.
- 워크플로 파일은 저장소 루트의 `github-actions-build-apk.yml` 에 본문이 들어 있습니다. GitHub 웹에서 `Add file → Create new file` 로 파일 이름을 `.github/workflows/build-apk.yml` 로 하고 이 파일의 내용을 붙여넣어 주세요(또는 `workflows` 권한이 있는 계정으로 `git mv github-actions-build-apk.yml .github/workflows/build-apk.yml` 후 커밋).
- `.github/workflows/build-apk.yml`: `main` 푸시 또는 수동 실행(`workflow_dispatch`) 시
  1. `node --check`로 `filter.js` 문법 검사
  2. `gradle --no-daemon assembleDebug`
  3. `1Mbps-Browser-v1.1.1.apk`로 복사 후 Artifact 업로드
  4. GitHub Release `v1.1.1`에 APK 업로드(없으면 생성, 있으면 덮어쓰기)

## 📁 프로젝트 구조

```
app/src/main/
├─ AndroidManifest.xml
├─ java/com/yejun/onembps/
│  ├─ MainActivity.java           # WebView 브라우저 + 툴바 + 영상 감지/자동 연결 + JS 브리지
│  ├─ VideoPlayerActivity.java    # 전용 플레이어 (Media3 ExoPlayer, 화질 변경, 외부로 열기)
│  └─ MediaUtils.java             # 미디어 URL 종류/MIME, HLS 마스터 파서, variant 선택 헬퍼
├─ assets/filter.js               # HLS/DASH 저화질 필터 + 미디어/재생 감지 브리지 (v1.1.1)
├─ assets/home.html               # 내장 시작 페이지
├─ res/layout/activity_main.xml        # 브라우저 툴바 (1M 토글 · 화질 칩 · 필터 배지 · 자동 토글 · ▶ 플레이어)
├─ res/layout/activity_video_player.xml # 플레이어 오버레이 (정보 · 화질 칩 · 탐색 바 · 외부로 열기)
└─ res/                                # 다크 테마 UI, 아이콘, 런처 아이콘
github-actions-build-apk.yml           # → .github/workflows/build-apk.yml 로 복사할 워크플로
```

## ⚠️ 한계

- 단일 MP4 고정 사이트, DRM 걸린 유료 OTT(넷플릭스 등)는 화질 조절 불가(재생·탐색·외부 연결은 가능).
- 외부 플레이어가 `headers`/`Referer`를 무시하면 Referer·쿠키가 필요한 스트림은 외부 앱에서 재생되지 않을 수 있습니다(쿠키는 보안상 외부 앱에 전달하지 않음).
- 전용 브라우저이므로 기존 크롬·삼성 인터넷의 로그인·북마크와 별도입니다.
- Release APK는 debug 서명 빌드입니다(스토어 배포용 아님).
