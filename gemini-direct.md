# VisionClaw Gemini Direct Android 빌드

`gemini-direct` 브랜치의 Android 설치용 APK를 만드는 절차입니다. Gemini Live 직접 연결과 검색, Android 웨어러블 SDK 업데이트는 `d48c4c2`에 포함되어 있습니다. 첫 화면의 설정 버튼은 스크롤 콘텐츠 위에 배치해 터치를 받을 수 있게 수정했습니다.

## 준비

- Android Studio의 SDK Manager로 Android SDK Platform 35와 SDK Build Tools를 설치합니다.
- Gradle 실행에는 JDK 21을 사용합니다. 이 프로젝트의 Gradle 8.14.1은 사용한 JDK 25 환경에서 시작 단계에 실패했습니다.
- Android Studio에서 `samples/CameraAccessAndroid`를 열어 SDK를 연결하거나, 같은 폴더의 로컬 `local.properties`에 `sdk.dir`을 설정합니다.
- 설치할 기기는 Android 12(API 31) 이상이어야 합니다.

## Windows PowerShell에서 빌드

`gemini-direct`가 체크아웃된 작업 폴더의 루트에서 실행합니다.

```powershell
# 설치된 JDK 21 경로에 맞게 수정합니다.
$env:JAVA_HOME = "$env:USERPROFILE\.jdks\jbr-21.0.11"
Set-Location .\samples\CameraAccessAndroid
.\gradlew.bat :app:assembleRelease
```

APK는 `samples/CameraAccessAndroid/app/build/outputs/apk/release/app-release.apk`에 생성됩니다. 배포에 사용할 이름은 `VisionClaw-gemini-direct-release.apk`입니다.

현재 release 빌드는 저장소의 샘플 키로 서명됩니다. 테스트 배포에 사용하고, 운영 배포에는 별도로 관리하는 서명 키를 사용합니다.

## 설치 및 확인

Android 프로젝트 폴더에서 아래 명령을 실행합니다. Build Tools 버전은 설치 환경에 맞게 조정합니다.

```powershell
$apk = '.\app\build\outputs\apk\release\app-release.apk'
& "$env:LOCALAPPDATA\Android\Sdk\build-tools\36.0.0\apksigner.bat" verify --verbose $apk
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" devices -l
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" install -r $apk
```

- 앱을 열고 스트리밍을 시작하기 전에 첫 화면 오른쪽 위 톱니바퀴를 눌러 설정이 열리는지 확인합니다.
- **Gemini API**에서 본인의 API 키를 입력하고 Gemini Live 연결을 확인합니다. 실제 키는 저장소나 릴리스 설명에 기록하지 않습니다.
- `INSTALL_FAILED_UPDATE_INCOMPATIBLE`이면 기존 앱과 서명 키가 다릅니다. 같은 키로 서명한 APK를 설치하거나 앱 데이터를 지워도 되는 경우에만 기존 앱을 제거합니다.

## GitHub Release

APK를 만든 커밋에 태그를 붙이고, GitHub Releases에서 해당 태그의 초안을 만듭니다. 빌드한 APK를 설명란 아래 바이너리 첨부 영역에 추가합니다. 기기 검증 후 공개하거나 테스트 배포용으로 Pre-release를 선택합니다.
