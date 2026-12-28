# 1Mbps 브라우저 v1.1.1 (Android APK — 핫픽스)

실기기에서 확인된 3가지 문제를 고친 핫픽스입니다.

## 다운로드
- `1Mbps-Browser-v1.1.1.apk` (debug 서명 — Android 7.0+ / minSdk 24)

## v1.1.1 핫픽스
- **`ERROR_CODE_IO_BAD_HTTP_STATUS` 대응 (HTTP 403/4xx·5xx)**
  - 플레이어 요청에 브라우저와 같은 헤더를 더 넣습니다: `Origin(scheme://host[:port])` · `Referer` · `User-Agent` · `Accept: */*` · `Accept-Language: ko-KR,ko;q=0.9,en;q=0.8` · 교차 프로토콜 리다이렉트 허용.
  - **Cookie**: MainActivity가 넘긴 쿠키 + WebView `CookieManager`의 `pageUrl`·`videoUrl` 쿠키를 중복 없이 합쳐 전달합니다.
  - 페이지가 이미 받은 스트림의 HTTP 상태(예: `200 OK`)를 `onMediaResponse(url, kind, status)`로 함께 받아, 플레이어만 실패한 경우 원인을 더 정확히 안내합니다.
  - 오류 화면에 실제 원인을 표시: `HTTP 403 거부됨 — Origin/Referer 또는 토큰 만료 가능`, 실패한 주소의 호스트/경로, 페이지에선 200 OK였다는 힌트.
  - 상단 표시가 `HLS · 재생 실패 (HTTP 403)`처럼 오류 상태에 맞게 바뀝니다.
- **외부 플레이어 열기 실패(`외부에서 열 수 있는 플레이어 앱이 없어요`) 수정**
  - Android 11+ 패키지 가시성용 `<queries>`에 MIME(`video/*`, `application/x-mpegURL`, `application/vnd.apple.mpegurl`, `application/dash+xml`)과 VLC·MX Player(무료/유료)·삼성 비디오 패키지를 추가했습니다.
  - `application/x-mpegURL`로 먼저 `ACTION_VIEW` 시도 → 실패(`ActivityNotFoundException`)하면 `video/*` MIME으로 `Intent.createChooser` 재시도 → 그래도 없을 때만 안내 토스트를 띄웁니다.
  - 미리 `queryIntentActivities`로 막던 로직을 제거했습니다.
- **오류 화면 UI 겹침 수정**
  - 전용 오류 패널(`재생할 수 없어요` + 원인 상세)을 띄우고 가운데 `▶` 버튼을 숨겨 겹침을 없앴습니다.
  - 오류 패널 안에 **`다시 시도` / `브라우저로 보기` / `↗ 외부로 열기`** 버튼을 나란히 배치했습니다.
  - **`브라우저로 보기`**: 한 탭으로 브라우저로 돌아가 **1M ON 저화질 필터 모드**로 페이지를 다시 열어 WebView에서 재생합니다. 같은 실패 영상은 자동으로 다시 열리지 않도록 블랙리스트 처리됩니다.
- 버전: `versionCode 3`, `versionName "1.1.1"`.
