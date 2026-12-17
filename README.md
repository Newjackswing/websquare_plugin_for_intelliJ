# WebSquare Studio for IntelliJ

> ## 이 플러그인은 [castle-bird/ForWebsquare5](https://github.com/castle-bird/ForWebsquare5) 를 바탕으로 만들었습니다
>
> 화면 디자이너·속성 패널·코드 편집기(WebSquare 탭)는 castle-bird 님의 VS Code 확장
> **[ForWebsquare5](https://github.com/castle-bird/ForWebsquare5)**(MIT) 웹뷰를 그대로 가져와
> IntelliJ 의 JCEF 위에 올린 것입니다. 이 플러그인의 핵심 화면은 원작자의 작업입니다.
>
> - 기준 커밋: `1d590f3`. 바꾼 내용은 [`ATTRIBUTION.txt`](src/main/resources/webview/ATTRIBUTION.txt) 와
>   [`webview-src/patches/`](webview-src/patches) 에 있습니다
> - 라이선스 원문: [`licenses/ForWebsquare5-LICENSE`](licenses/ForWebsquare5-LICENSE),
>   제3자 고지: [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)
> - 이 IntelliJ 판에서 생긴 문제는 원작이 아니라 **이 저장소**로 보내 주십시오.
>   원본을 고쳐 쓴 부분이 있어 원작자에게는 해당하지 않을 수 있습니다

WebSquare5 화면 XML 을 IntelliJ IDEA 2025.3 에서 편집하는 플러그인입니다.

Eclipse WebSquare Studio 플러그인을 IntelliJ 용으로 다시 만들었습니다.
IntelliJ IDEA 2025.3 버전에서만 테스트를 진행하여 이외 버전에서 생기는 문제는 Issue 에 남겨주세요.

IntelliJ IDEA 2025.3 이외 버전에서 발생하는 문제는 Issue 에 남겨주세요

설치·빌드 자세한 안내는 [INSTALL-ko.md](INSTALL-ko.md) 에 있습니다.

## 요구 사항

| 항목 | 내용 |
|---|---|
| IDE | IntelliJ IDEA **2025.3 이상**(빌드 253~) |
| 런타임 | 내장 브라우저(JCEF)가 되는 JetBrains Runtime — IDE 기본 런타임이면 됩니다 |
| WebSquare | 설치된 **WebSquare Studio 폴더**(컴포넌트 정의·API 문서를 여기서 읽습니다) |
| JavaScript 플러그인 | 있으면 `<script>` 를 JavaScript 로 다루고 JS 자동완성을 씁니다. 없어도 나머지는 동작합니다 |

현재 버전: **0.0.2** (`gradle.properties` 의 `pluginVersion`)

## 설치

1. zip 을 받거나 직접 빌드합니다(아래 [빌드](#빌드)). 결과물은 `build/distributions/*.zip`
2. `설정 → 플러그인 → ⚙ → 디스크에서 플러그인 설치` 로 zip 을 고르고 IDE 를 다시 시작합니다
3. [처음 설정](#처음-설정) 을 합니다

## Inswave 파일을 포함하지 않습니다

컴포넌트 정의와 API 문서는 **설치하신 WebSquare Studio 폴더에서 런타임에 읽습니다.**
`설정 → Languages & Frameworks → WebSquare` 에서 그 폴더를 지정하십시오.
저장소나 배포본에 Inswave 의 파일을 넣지 마십시오.

WebSquare 는 Inswave Systems 의 제품이며, 이 플러그인은 공식 제품이 아닙니다.
사용에는 WebSquare 사용 권한이 필요합니다.

## 화면 구성

화면 XML 을 열면 하단에 탭이 생깁니다.

```
WebSquare │ Script │ Source │ (연결 탭들…) │ + 연결
```

### WebSquare — 화면 디자이너

ForWebsquare5 웹뷰를 JCEF 로 띄웁니다. 웹뷰 안에 Design·Info·Script·Source 탭이 있습니다.

- **팔레트**에서 컴포넌트를 골라 캔버스나 Outline 에 넣고, **Outline** 에서 구조를 보고 옮깁니다
- **Property / Event / Style** 패널에서 속성을 고치면 XML 에 바로 반영됩니다
- **Data(DataCollection) / Submission** 편집, 그리드 만들기 대화상자
- 캔버스·Outline 에서 우클릭하면 메뉴가 나옵니다(IntelliJ 메뉴). `Ctrl+P` 는 부모 선택
- 팝업(그리드 만들기·Submission·DataList 편집·칸 속성 표 등)은 따로 된 **모달 창**으로 뜹니다
- 팔레트·Data 트리에서 캔버스로 **끌어놓기**가 됩니다(내장 브라우저가 못 하는 HTML 끌기를 흉내 냄)
- **JS API 패널** — 공통 JS 의 함수 목록입니다. 공통 JS 는
  `websquare/config.xml` 의 `<engine><module>` 과 화면 `<head>` 에서
  `<script src="...">` 로 불러온 JS 입니다. 누르면 정의 자리를 IDE 에서 엽니다
- 테마는 IntelliJ 테마를 따릅니다. 코드 편집기 테마 6개를 고를 수 있습니다

웹뷰가 XML 을 고칠 때는 사용자가 건드린 부분만 바꿉니다. 열었다 닫기만 해서
공백·들여쓰기가 바뀌는 일은 없습니다.

### Script

화면 안의 `<script>` 본문만 보이고 나머지는 접어 둡니다. 문서는 Source 탭과
같은 것이어서 편집·되돌리기·저장이 한 곳으로 모입니다.

빠르게 동작하도록 실시간 검사 밑줄과 줄 끝 블레임은 붙이지 않았습니다.
그 둘이 필요하면 Source 탭을 쓰십시오.

### Source

XML 원문을 IntelliJ 에디터로 편집합니다.

- 컴포넌트 태그·속성·이벤트·정해진 값 자동완성
- `class` 같은 styleclass 속성에는 화면에 적용된 CSS 의 클래스를 제안합니다
- `Ctrl+Q` 로 컴포넌트·속성·이벤트 설명
- `<script>` CDATA 안은 JavaScript 로 인식합니다(자동완성·이동). JavaScript 플러그인이 있을 때만입니다
- Submission `action` 에서 `Ctrl+클릭` 하면 그 주소를 처리하는 Controller 로 갑니다

### 연결 탭과 + 연결

화면에 서버 쪽 파일(Controller·Service·ServiceImpl·DAO/Mapper·매퍼 XML)을 붙여
하단 탭으로 엽니다. 연결 탭은 일반 IntelliJ 에디터라 자동완성·이동·검사가 그대로 됩니다.

`+ 연결` 탭에서 할 수 있는 것:

- **호출 흐름** — Submission 마다 흐름을 보여 줍니다. 이름을 누르면 그 메서드·쿼리로 갑니다.

  ```
  sbm_search  /user/selectUserList.do
    Controller   UserController.selectUserList()
      Service      UserService.selectUserList()
        ServiceImpl  UserServiceImpl.selectUserList()
          DAO/Mapper   UserDAO.selectUserList()
            SQL          com.acme.user.UserMapper.selectUserList  (UserMapper.xml)
  ```

- **자동 연결** — 위 흐름에 나온 파일을 한 번에 붙입니다. action 메서드가 실제로
  부르는 것만 따라가고, 메서드 안에서 호출을 못 찾은 곳만 클래스 전체 기준으로 찾습니다
- **쿼리 아이디 계산** — DAO 가 쿼리 아이디를 만드는 여러 꼴을 계산해서 매퍼 XML 의
  `namespace` + `id` 로 찾습니다
  - `NAMESPACE + "selectUser"`, `NS + ".selectUser"` (상수)
  - `"com.acme.UserMapper.selectUser"` (문자열 그대로)
  - 다른 클래스·부모 클래스·static import 상수
  - `UserMapper.class.getName() + ".id"`, `getNamespace() + "id"`
  - Mapper 인터페이스는 인터페이스 전체 이름 + 메서드 이름
  - iBatis `<sqlMap>` 도 봅니다
- **바뀜 알림** — 자동 연결 뒤에 Submission 이 바뀌었거나 연결한 파일이 없어지면
  알리고 "다시 찾기" 를 띄웁니다
- 파일 직접 추가·해제, 탭 추가·이름 바꾸기·삭제·숨기기

연결은 프로젝트마다 `.idea/workspace.xml` 에 프로젝트 기준 상대경로로 저장됩니다.
탭 목록은 모든 화면이 함께 씁니다.

자바 분석은 Java 플러그인 없이 글자로 합니다. 그래서 Java 플러그인이 없어도 동작합니다.

## 처음 설정

1. `설정 → Languages & Frameworks → WebSquare`
2. **WebSquare Studio 폴더** 지정. `WebSquareConfig.xml` 과 `WebSquare.json` 을 찾으면
   경로가 표시됩니다
3. 필요하면 **CSS / 스킨 폴더**, **미리보기 서버 URL** 지정(선택)
4. `도구 → WebSquare: JS 타입 정의 생성` — 프로젝트에 `.websquare/websquare.d.ts` 를
   만들어 JS 자동완성에 씁니다. `.gitignore` 에 `.websquare/` 를 넣으십시오
5. 화면 XML 을 열면 위 탭 구성으로 열립니다

정의 파일을 바꿨으면 `도구 → WebSquare: 컴포넌트 정의 다시 읽기`.

## 아직 안 되는 것

- **ERD(사용 테이블)** — 탭에 "기능 미구현" 만 나옵니다
- **웹뷰 안 Script·Source 탭의 코드 지능** — 자동완성·호버·정의 이동·검사가
  없습니다. 하단의 IntelliJ Script·Source 탭을 쓰십시오
- **브라우저 미리보기 자동 새로고침**
- 미리보기에서 스크립트·데이터·서버 통신은 동작하지 않습니다

## 빌드

```
./gradlew buildPlugin      # 결과: build/distributions/*.zip
./gradlew test             # 연결 분석 테스트
./gradlew runIde           # 샌드박스 IDE 로 바로 확인
./build.sh                 # macOS/Linux. IDE 안의 JBR 과 Gradle 을 찾아 씁니다
build.bat                  # Windows
```

- Gradle 9.0.0 은 **Java 17~21** 만 받습니다. JDK 21 이 없으면 `build.sh` / `build.bat` 를 쓰십시오.
- 첫 빌드는 Gradle(약 130 MB)과 IntelliJ IDEA 2025.3 배포본(1 GB 이상)을 받으므로 몇 분 걸립니다.
- 폐쇄망에서는 외부망 PC 에서 한 번 빌드한 뒤 `~/.gradle` 을 옮기고 `--offline` 으로 빌드합니다.
  자세한 절차는 [INSTALL-ko.md](INSTALL-ko.md).
- 다른 IDE 버전에 맞추려면 `gradle.properties` 의 `platformVersion`, `sinceBuild` 를 고칩니다.

### 릴리즈

`gradle.properties` 의 `pluginVersion` 과 같은 태그(예: `v0.0.1`)를 푸시하면
`.github/workflows/release.yml` 이 빌드해서 GitHub 릴리즈에 zip 을 붙입니다.

## 구조

```
src/main/java/com/websquare/idea/
  WsSettings / WsConfigurable   설정
  meta/     WebSquareConfig.xml 파싱(컴포넌트·속성·이벤트)
  lang/     XML 자동완성·문서, CDATA 에 JS 주입, action → Controller 이동
  js/       tern → .d.ts 생성, JS API 자동완성
  editor/   WsEditorProvider(화면 XML 을 이 에디터로 엶), WsMultiTabEditor(하단 탭),
            WsScriptTab, WsLinkTab, WsLinkManagerPanel(+ 연결), WsCssResolver
  web/      WsDesignerPanel(JCEF 호스트), WsWebServer(로컬 HTTP 서버), WsTheme,
            WsLinks·WsLinkStore(연결 저장), WsAutoLink·WsCallChain·WsJavaText(연결 분석),
            WsViewStore, WsOpen, WsProject·WsFiles, WsDevtoolsAction
src/main/resources/webview/   ForWebsquare5 웹뷰 번들(webview.js/css, chunks/, host.js)
src/main/resources/themes/    코드 편집기 테마 6개
src/test/                     연결 분석 테스트(WsJavaTextTest, WsCallChainTest)
webview-src/                  번들을 만든 쪽의 변경분(patches/, hostjs/). 설명은 UPSTREAM.md
tools/                        같은 변환을 하는 Python 스크립트(generate_dts.py, convert_metadata.py)
```

웹뷰 번들은 커밋되어 있습니다. 폐쇄망에서는 npm 을 쓸 수 없어서입니다.
번들을 다시 만드는 절차와 주의할 점은 [CLAUDE.md](CLAUDE.md) 의
"웹뷰 번들을 다시 만들 때" 를 보십시오.

### 웹뷰가 로컬 HTTP 서버를 쓰는 이유

웹뷰 번들이 ES 모듈을 쓰는데 JCEF 의 `loadHTML` 로는 모듈을 불러올 수 없습니다.
그래서 `127.0.0.1` 에만 묶인 작은 서버가 번들과 화면 CSS·이미지를 내려줍니다.
경로 앞에 난수 토큰을 두고, 허용 폴더 밖의 파일은 내려주지 않습니다.

## 문제가 생기면

- 디자이너가 하얗거나 안 그려지면 `도구 → WebSquare: 웹뷰 개발자 도구` 로 콘솔을 봅니다
- `도움말 → 로그 보기` 의 `idea.log` 에서 `단계에서 실패했습니다` 를 찾습니다
- `+ 연결` 이 이상하면 `+ 연결` 탭의 **상태 복사** 를 눌러 붙여 보내 주십시오

## 감사와 라이선스

화면 디자이너는 [castle-bird/ForWebsquare5](https://github.com/castle-bird/ForWebsquare5) 의 작업입니다.
좋은 확장을 MIT 로 공개해 주신 castle-bird 님께 감사드립니다.

이 플러그인은 [LICENSE](LICENSE) 를 따릅니다. 웹뷰 번들은 ForWebsquare5(MIT)를 바꾼 것이며,
바꾼 내용은 `src/main/resources/webview/ATTRIBUTION.txt` 에, 제3자 고지는
[THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) 에 있습니다. 지우지 마십시오.
