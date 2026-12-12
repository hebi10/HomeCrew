# HomeCrew Play 내부 등록

| 항목 | 준비 값 |
| --- | --- |
| 저장소 | `hebi10/HomeCrew` · ID `1452185829` |
| 패키지 | `com.hebi.homecrew` |
| 버전 | `0.1.0` · 최초 코드 `1`, 이후 전체 Play 인벤토리보다 큰 코드 자동 할당 |
| 기본 언어·가격 | 한국어 `ko-KR` · 무료 |
| 카테고리 후보 | 생산성 |
| 운영 연락처 | `asdlkj0104@gmail.com` |
| 개인정보처리방침 예정 URL | https://hebi10.github.io/HomeCrew/privacy-policy.html |
| 배포 범위 | 내부 테스트만, 비공개·공개·프로덕션 승격 없음 |

[한국어](listing-ko.json)와 [영어](listing-en-US.json) 문안은 한 기기에 저장하는 다음 Play 후보 버전 기준입니다. 등록정보와 실제 설치본을 함께 확인한 뒤 별도 승인을 받아 반영합니다. 영어 문안은 검토용이며 한국어 워크플로에서 게시되지 않습니다.

## 계정과 앱별 서명

다음 값은 이 앱 전용 설정입니다. 2026-11-10 계정 설정 담당자가 앱 생성, 전용 서비스 계정 활성화, WIF 연결, GitHub secret/변수 등록 및 main 전용 환경 제한을 확인했습니다. 실제 서명 빌드와 Play 제출 결과는 별도로 확인합니다.

- Cloud 프로젝트 `hebi-app-release-80847404` · 번호 `973619009476`
- 전용 서비스 계정 `play-homecrew@hebi-app-release-80847404.iam.gserviceaccount.com`
- WIF 풀 `homecrew-github` · 공급자 `github-main`
- 저장소 ID `1452185829` · 소유자 ID `80847404` · ref `refs/heads/main` · 환경 `google-play`
- 예정 provider: `projects/973619009476/locations/global/workloadIdentityPools/homecrew-github/providers/github-main`

GitHub의 `google-play` 환경은 main 브랜치만 허용합니다. WIF의 신뢰 조건은 위 저장소 ID·소유자 ID·main과 `repo:hebi10/HomeCrew:environment:google-play`를 한정합니다. 서비스 계정은 HomeCrew 앱에만 조회·테스트 출시·테스터 관리 권한이 활성화되어 있으며 프로덕션 권한은 없습니다. 정적 서비스 계정 JSON 인증은 사용하지 않습니다.

| 종류 | 이름 |
| --- | --- |
| Secrets | `ANDROID_RELEASE_KEYSTORE_BASE64`, `ANDROID_RELEASE_STORE_PASSWORD`, `ANDROID_RELEASE_KEY_ALIAS`, `ANDROID_RELEASE_KEY_PASSWORD`, `ANDROID_RELEASE_CERT_SHA256` |
| Variables | `PLAY_WORKLOAD_IDENTITY_PROVIDER`, `PLAY_SERVICE_ACCOUNT` |
| 실행 중 값 | `PLAY_CONSOLE_INITIALIZED`: 인증된 실제 AAB/APK 조회와 edit 정리가 성공한 스텝의 출력만 사용. 영구 변수로 설정하지 않음 |

실행 중 키를 생성하거나 디버그 키 또는 다른 앱의 키로 대체하지 않습니다. 비공개로 준비한 HomeCrew 전용 업로드 키와 고정 인증서 SHA-256이 모두 일치해야 합니다. 키·암호·인증값은 코드/문서/로그에 넣지 않습니다. Google Play 설치용 앱 서명 인증서와 업로드 인증서는 구분하여 Console에서 확인합니다.

## 수동 검증과 내부 배포

1. 최종 main을 확정하고 Android CI와 같은 커밋의 UI-R09 다섯 환경 결과를 확인합니다. 실패·대기 중인 작업, 예전 커밋의 성공은 통과 근거로 쓰지 않습니다.
2. [등록 문안과 캡처 기준](asset-02-listing-ko.md)을 확인합니다. 계정 삭제와 개인정보 문서의 공개 URL, Play 서명 Google 로그인 및 데이터 보안 신고는 별도 확인 항목입니다.
3. 사용자 승인 범위 안에서 OPS-03 서명 빌드와 OPS-04 내부 테스트를 구분합니다. 이미 전체 검증을 진행한 경우 같은 검증을 중복 실행하지 않습니다. 내부 테스트 일괄 승인을 받은 경우에는 AGENTS.md에 정의된 OPS-09 절차를 따릅니다.
4. Play에 수락된 코드와 번들 해시, Console 게시 상태, 테스터 설치 가능 여부를 구분합니다. 결과가 불확실하면 재제출 전 Console에서 확인합니다.

main 병합과 CI 통과만으로 Play가 변경되지는 않습니다. 예전 Play internal release의 initialize와 deploy는 차단됩니다. 비공개 테스트, 정식 출시, 등록정보 변경 및 웹·Firebase 배포에는 각각 해당 범위의 승인이 필요합니다.

## 개인정보와 데이터

- 집과 구성원 설정, 집안일과 회차, 완료·건너뛰기 기록은 기기에 저장됩니다. 직접 저장한 백업은 암호화되지 않습니다. 복원은 같은 구성원의 집안일을 교체하며 개별 알림은 다시 설정합니다.
- Firebase가 설정된 빌드에서는 선택적으로 Google 로그인을 사용합니다. 로그인만으로 로컬 집안일이 전송되지는 않습니다. 배포용 빌드에서는 실시간 공동 공간 기능을 켜지 않습니다.
- 개발용 Friends APK와 테스트 데이터는 Play 제출 대상에서 제외합니다. 실제 계정과 권한 검증, 계정 삭제와 공동 공간 소유권 정리 전에는 공유 서비스를 공개하지 않습니다.
- 실제 APK/AAB의 package·versionName·versionCode와 업로드 인증서, ELF32 최소 4 KB/ELF64 최소 16 KB 및 APK ZIP 정렬을 검사합니다. 네이티브가 없으면 `--allow-no-native`에서만 비적용으로 기록하고 ZIP 정렬 검사는 유지합니다.
- Play 데이터 보안 양식은 출시할 실제 APK/포함 SDK/동작을 재확인한 뒤 신고합니다. 앱의 로컬 처리와 플랫폼 자체 처리를 구분합니다.

## 준비 상태와 남은 확인

아래 기존 준비 기록과 새 버전의 검증 결과를 구분합니다.

- [x] HomeCrew 앱 Console 생성 및 패키지 `com.hebi.homecrew` 확인
- [x] HomeCrew 전용 업로드 키 준비, 소유자 전용 비공개 백업 및 5개 signer secret 등록
- [x] 전용 Cloud 서비스 계정/WIF/앱별 Play 테스트 권한, 2개 인증 변수 및 main 전용 환경 설정
- [x] GitHub Pages의 Source를 GitHub Actions로 설정
- [ ] App Signing 등록 상태, 무료 설정과 스토어 연락처 최종 확인
- [ ] 정책 Pages 배포 후 위 URL의 공개 HTTPS 응답 확인
- [ ] 동일 main Android CI 및 UI-R09 다섯 환경 성공
- [ ] 새 버전의 실제 서명 AAB와 내부 트랙 결과 확인
- [ ] 내부 테스터 지정, Console 초안/심사/게시 상태 및 실제 설치 확인
- [ ] 화면별 실제 기기/에뮬레이터 QA와 필요 시 16 KB 기기 실행

계정 연결과 비공개 키 보관은 담당자의 확인을 반영했습니다. 공개 정책 URL·실제 서명 빌드·Play 제출·전체 기기 QA의 완료를 의미하지 않습니다.
