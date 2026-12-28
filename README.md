# 📱 1Mbps 브라우저 (1Mbps Browser)

밖에서 **1Mbps 속도 제한(QoS)** 에 걸렸을 때 버튼 하나로 저화질 모드를 켜고 끄는 전용 안드로이드 브라우저입니다.
YouTube 같은 웹사이트의 HLS(`.m3u8`) / DASH(`.mpd`) 영상 스트림을 현재 화질 상한 이하로 자동 선택해 덜 끊기게 해 줍니다.

## ⬇️ 다운로드 (APK)

- 최신 Release: <https://github.com/bna05091-cell/one-mbps-browser/releases/latest>
- 직접 다운로드: <https://github.com/bna05091-cell/one-mbps-browser/releases/download/v1.0.0/1Mbps-Browser-v1.0.0.apk>

## ✨ 주요 기능

| 기능 | 설명 |
| --- | --- |
| **원터치 1M ON / OFF** | 상단 에메랄드 버튼으로 저화질 모드를 즉시 토글. 상태는 저장되며, 켜거나 끌 때 자동 새로고침으로 바로 적용됩니다. |
| **화질 프리셋 칩** | 탭할 때마다 `144p (~300k)` → `240p (~500k)` → `360p (~850k)` → `480p (~1.2M)` 순환 (기본 `360p`, SharedPreferences 저장). |
| **필터 횟수 배지** | 툴바의 `필터 N회` — 현재 페이지에서 저화질 필터가 적용된 스트림 수. |
| **주소/검색창** | 도메인이면 `https://` 자동 보완, 검색어면 Google 검색. 뒤로 · 홈 · 새로고침 버튼. |
| **내장 시작 페이지** | `assets/home.html` — 검색창, 바로 가기, 현재 1M 상태 표시, 사용법 안내. |
| **영상 전체화면** | `WebChromeClient.onShowCustomView` 지원, 가로모드 + 시스템 바 숨김(몰입 모드). |
| **저화질 스트림 필터** | `assets/filter.js` — fetch / XHR 가로채기로 HLS 마스터 · DASH 매니페스트 필터링 (fail-safe). |

## 📲 설치 방법 (Android 7.0+)

1. 위 APK를 폰으로 다운로드합니다.
2. 다운로드한 파일을 탭 → **출처를 알 수 없는 앱 허용**(파일을 연 브라우저에 대해) → **설치**.
3. 홈 화면의 **1Mbps 브라우저** 아이콘을 엽니다.
4. 영상이 있는 사이트로 이동한 뒤 상단 **`1M ON`** 버튼과 **화질 칩**을 사용합니다.

## 📐 화질 프리셋

| 프리셋 | 최대 해상도 | 최대 비트레이트 | 전달값 (`__ONEMBPS_SET__`) |
| --- | --- | --- | --- |
| 144p | 144 | ~300 kbps | `144, 300000` |
| 240p | 240 | ~500 kbps | `240, 500000` |
| 360p (기본) | 360 | ~850 kbps | `360, 850000` |
| 480p | 480 | ~1.2 Mbps | `480, 1200000` |

## ⚙️ 필터 동작 방식 (`app/src/main/assets/filter.js`)

- **HLS 마스터 `.m3u8`**: `#EXT-X-STREAM-INF`가 있는 마스터 플레이리스트만 처리합니다. `BANDWIDTH`·`RESOLUTION` 기준으로 설정값 이하 variant만 남기고, 하나도 없으면 최소 화질 1개는 유지합니다. `#EXT-X-MEDIA`(오디오/자막), `#EXT-X-I-FRAME-STREAM-INF`, 헤더, 상대 URL·쿼리스트링은 그대로 보존합니다. 미디어 세그먼트(`#EXTINF`)는 절대 건드리지 않습니다.
- **DASH `.mpd`**: `ContentProtection`(DRM)이 있으면 원본 통과. 비디오 `AdaptationSet`의 `Representation`만 `height`·`bandwidth`로 필터링(최소 1개 유지), 오디오·자막은 보존합니다.
- **주요 플레이어 보조**: Video.js(`qualityLevels`), JW Player(`getQualityLevels`/`setCurrentQuality`), Plyr를 try/catch로 안전하게 감지해 저화질을 시도합니다.
- **fail-safe**: 파싱 실패·예외·비대상 응답은 모두 원본 그대로 통과시켜 재생이 깨지지 않습니다.
- **카운터**: 필터가 적용된 매니페스트 수를 `window.__ONEMBPS_COUNT__`에 기록합니다(앱 툴바 배지 표시용).

## 🏗️ 빌드 (GitHub Actions)

- 순수 Java + Android SDK (AndroidX/외부 라이브러리 없음), AGP `8.5.2` / Gradle `8.7` / JDK 17 / `compileSdk 34` · `minSdk 24` · `targetSdk 34`.
- 워크플로 파일은 저장소 루트의 `github-actions-build-apk.yml` 에 본문이 들어 있습니다. GitHub 웹에서 `Add file → Create new file` 로 파일 이름을 `.github/workflows/build-apk.yml` 로 하고 이 파일의 내용을 붙여넣어 주세요(또는 `workflows` 권한이 있는 계정으로 `git mv github-actions-build-apk.yml .github/workflows/build-apk.yml` 후 커밋).
- `.github/workflows/build-apk.yml`: `main` 푸시 또는 수동 실행(`workflow_dispatch`) 시
  1. `node --check`로 `filter.js` 문법 검사
  2. `gradle --no-daemon assembleDebug`
  3. `1Mbps-Browser-v1.0.0.apk`로 복사 후 Artifact 업로드
  4. GitHub Release `v1.0.0`에 APK 업로드(없으면 생성, 있으면 덮어쓰기)

## 📁 프로젝트 구조

```
app/src/main/
├─ AndroidManifest.xml
├─ java/com/yejun/onembps/MainActivity.java   # WebView 브라우저 + 툴바 로직
├─ assets/filter.js                            # HLS/DASH 저화질 필터 (주입용)
├─ assets/home.html                            # 내장 시작 페이지
└─ res/                                        # 다크 테마 UI, 아이콘, 런처 아이콘
github-actions-build-apk.yml                    # → .github/workflows/build-apk.yml 로 복사할 워크플로
```

## ⚠️ 한계

- 단일 MP4 고정 사이트, DRM 걸린 유료 OTT(넷플릭스 등)는 화질 조절 불가.
- 전용 브라우저이므로 기존 크롬·삼성 인터넷의 로그인·북마크와 별도입니다.
- Release APK는 debug 서명 빌드입니다(스토어 배포용 아님).
