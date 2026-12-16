# 설치 안내

## 한 줄 요약

외부망 PC에서 `build.bat` 더블클릭 → 나온 zip을 폐쇄망으로 복사 → IntelliJ에서 디스크로 설치.

---

## 0. 먼저 확인할 것

**IntelliJ 2025.3 기준으로 이미 맞춰 뒀습니다.** 그 버전을 쓰신다면 그대로 빌드하면 됩니다.

다른 버전이면 `gradle.properties` 위쪽 두 줄만 고치십시오.

| 폐쇄망 IDE 버전 | platformVersion | sinceBuild |
|---|---|---|
| 2026.1 | `2026.1` | `261` |
| **2025.3** (기본값) | `2025.3` | `253` |
| 2025.2 | `2025.2` | `252` |
| 2025.1 | `2025.1` | `251` |
| 2024.3 | `2024.3` | `243` |

### 에디션(Ultimate / Community)은 지정하지 않습니다

2025.3부터 IntelliJ IDEA는 **Community와 Ultimate가 합쳐진 통합 배포**로 바뀌었습니다.
IC / IU 구분이 없어졌고, `IC-2025.3` 같은 artifact는 더 이상 존재하지 않습니다.
그래서 빌드 파일은 `intellijIdea("2025.3")` 하나만 씁니다.

**2025.2 이하**를 타깃해야 한다면 `build.gradle.kts`에서

```kotlin
intellijIdea(providers.gradleProperty("platformVersion"))
```

를 아래 중 하나로 바꾸십시오.

```kotlin
intellijIdeaUltimate(providers.gradleProperty("platformVersion"))
intellijIdeaCommunity(providers.gradleProperty("platformVersion"))
```

## 1-A. IntelliJ 안에서 빌드 (권장)

**IntelliJ 2025.3을 이미 쓰고 계시면 이 방법이 가장 확실합니다.**
IntelliJ에 Gradle과 JDK(JBR 21)가 들어 있어서 아무것도 설치하지 않아도 됩니다.

1. IntelliJ → `File → Open` → **이 폴더**(`build.gradle.kts`가 있는 폴더) 선택
2. "Gradle 프로젝트를 불러올까요?" 같은 알림이 뜨면 **Load / Trust Project**
3. 오른쪽 **Gradle** 탭(코끼리 아이콘) 열기 → import가 끝날 때까지 기다립니다
   - 처음에는 Gradle 9.0.0과 IntelliJ SDK 약 1GB를 받습니다. **10분 이상 걸립니다.**
4. `Tasks → intellij platform → buildPlugin` **더블클릭**
5. 끝나면 이 파일이 생깁니다

```
build\distributions\websquare-intellij-0.0.1.zip
```

### Gradle JVM 확인

import가 JDK 때문에 실패하면:

`Settings → Build, Execution, Deployment → Build Tools → Gradle`
→ **Gradle JVM**을 JetBrains Runtime(버전 21)으로 지정하십시오.
목록에 `jbr-21` 또는 `JetBrains Runtime 21`로 나옵니다.

Gradle 9는 Java 17~21만 지원합니다. JDK 22 이상을 고르면 실패합니다.

### Distribution 확인

`Settings → ... → Gradle → Distribution`이 **Wrapper**여야 합니다.
IntelliJ가 `gradle/wrapper/gradle-wrapper.properties`를 읽어 Gradle 9.0.0을 받습니다.
IntelliJ에 내장된 Gradle은 버전이 낮아서 쓰면 안 됩니다.

---

## 1-B. 스크립트로 빌드

IntelliJ를 쓰지 않거나 명령줄을 선호하면 이 방법을 쓰십시오.

**Windows**: `build.bat` 더블클릭
**macOS / Linux**: 터미널에서 `./build.sh`

### Java 를 못 찾는다고 나오면

IntelliJ 설치 위치를 직접 알려주면 됩니다. **따옴표를 꼭 붙이십시오.**

```
build.bat "C:\Program Files\JetBrains\IntelliJ IDEA 2025.3"
```

`jbr` 폴더가 들어 있는 폴더를 지정하면 됩니다.
위치는 IntelliJ `Help → About`에 나오거나, 바로가기 아이콘 우클릭 →
`파일 위치 열기`로 확인할 수 있습니다.

JDK 21 폴더를 직접 줘도 됩니다.

```
build.bat "C:\Program Files\Java\jdk-21"
```

환경변수로 지정해도 됩니다.

```
set WS_JAVA_HOME=C:\Program Files\JetBrains\IntelliJ IDEA 2025.3
build.bat
```

스크립트가 알아서 하는 것:

- **설치된 IntelliJ의 `jbr` 폴더를 JDK로 씁니다** (JDK 따로 설치 안 해도 됩니다)
  - Gradle 9는 Java 17~21만 지원합니다. 2025.3의 jbr은 JDK 21이라 딱 맞습니다.
    PATH에 JDK 22 이상이 깔려 있으면 오히려 실패하므로 jbr을 먼저 찾습니다.
- Gradle 9.0.0을 내려받습니다 (약 130MB, 한 번만)
  - IntelliJ Platform Gradle Plugin 2.x가 Gradle 9.0.0 이상을 요구합니다
- IntelliJ Platform SDK를 내려받습니다 (**약 1GB, 처음 한 번만, 10분 이상 걸릴 수 있습니다**)
- 빌드하고 결과 경로를 알려줍니다

진행 내용은 `build-log.txt`에 함께 기록됩니다.

성공하면 이 파일이 생깁니다.

```
build\distributions\websquare-intellij-0.0.1.zip
```

**이 파일이 설치용입니다.** 수백KB 정도입니다.

---

## 2. 폐쇄망으로 옮기기

`build\distributions\websquare-intellij-0.0.1.zip` **하나만** 복사하면 됩니다.
소스 폴더 전체나 `.gradle-dist`는 옮기지 않아도 됩니다.

---

## 3. 폐쇄망에서 설치

1. IntelliJ → `Settings` (Ctrl+Alt+S)
2. `Plugins`
3. 오른쪽 위 **톱니바퀴 아이콘** → `Install Plugin from Disk...`
4. 복사해 온 zip 선택
5. **IDE 재시작**

설치에는 네트워크가 필요 없습니다.

---

## 4. 첫 설정

재시작 후 **반드시** 해야 합니다. 안 하면 자동완성 목록이 비어 있습니다.

1. `Settings → Languages & Frameworks → WebSquare`
2. **WebSquare Studio 폴더** 지정
   - `WebSquareConfig.xml`과 `WebSquare.json`을 찾으면 경로가 표시됩니다
   - 보통 `com.inswave.websquare.resource_*` 번들을 풀어 놓은 위치거나 `WEBSQUARE_DEV_PACK` 아래입니다
3. `Tools → WebSquare: JS 타입 정의 생성` (JS 자동완성용, 선택)
4. 화면 XML을 열면 멀티탭 에디터로 열립니다

---

## 빌드가 실패하면

`build-log.txt`의 오류 메시지를 그대로 보내 주십시오.

이 플러그인은 IntelliJ SDK 없이 작성해서 **플랫폼 API 시그니처를 검증하지 못한 상태**입니다.
첫 빌드에서 컴파일 오류가 날 수 있고, 로그를 보면 고칠 수 있습니다.

자주 나오는 것:

| 메시지 | 원인 |
|---|---|
| `Could not resolve ... IC-2025.3` | 2025.3부터 IC 빌드가 없습니다. `intellijIdea()` 를 쓰십시오 |
| `Could not resolve ...` | `platformVersion`이 실제 없는 버전 |
| `Gradle 9.0.0 requires Java 17..21` | Gradle JVM 이 너무 새 버전입니다. JDK 21 로 지정 |
| `Cannot find a Java installation ... languageVersion=21` | `settings.gradle.kts` 의 foojay resolver 가 빠졌습니다. 아래 "JDK 21 을 못 찾을 때" 참고 |
| `Toolchain download repositories have not been configured` | 같은 원인입니다 |
| `instrumentationTools() not found` | 이 헬퍼는 제거됐습니다. 빌드 파일에서 이미 뺐습니다 |
| `cannot find symbol` | 플랫폼 API 이름이 그 버전과 다름 — 로그를 보내 주십시오 |
| `Plugin is incompatible` (설치 시) | `sinceBuild`가 폐쇄망 IDE 빌드보다 큼 |
| `JCEF is not supported` (Design 탭) | JetBrains Runtime 이 아닌 JDK 로 IDE 실행 중 |


---

## JDK 21 을 못 찾을 때

이 오류가 나면:

```
Cannot find a Java installation on your machine matching: {languageVersion=21, ...}
Toolchain download repositories have not been configured.
```

IntelliJ 번들 JetBrains Runtime 은 Gradle 을 **실행**할 수는 있지만
`javac` 가 없어서 **컴파일용 toolchain 으로는 인정되지 않습니다.**
그래서 별도의 JDK 21 이 필요합니다.

이 프로젝트에는 `settings.gradle.kts` 에 아래가 들어 있어서
Gradle 이 JDK 21 을 **알아서 내려받습니다.** 외부망만 되면 그냥 됩니다.

```kotlin
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
```

그래도 안 되면 JDK 21 을 직접 넣으십시오. 둘 중 하나만 하면 됩니다.

### 방법 1 - IntelliJ 가 받아주기

`Settings → Build, Execution, Deployment → Build Tools → Gradle`
→ **Gradle JVM** 드롭다운 → **`Download JDK...`**
→ Version `21`, Vendor `Eclipse Temurin` → `Download`

받은 JDK 는 `C:\Users\<사용자>\.jdks\` 에 들어가고
Gradle 이 그 위치를 자동으로 찾습니다.

### 방법 2 - 경로를 직접 알려주기

이미 JDK 21 이 있으면 `gradle.properties` 에 한 줄 추가하십시오.

```
org.gradle.java.installations.paths=C:\\Program Files\\Java\\jdk-21
```

경로 구분자는 역슬래시 두 개(`\\`)로 씁니다.

### 폐쇄망에서 빌드해야 한다면

foojay resolver 는 인터넷이 필요합니다. 외부망에서 한 번 빌드하면
받은 JDK 가 `~/.gradle/jdks/` 에 남습니다. 그 폴더까지 함께 옮기면
폐쇄망에서도 `--offline` 로 빌드할 수 있습니다.
