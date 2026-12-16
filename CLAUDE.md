# WebSquare Studio for IntelliJ

이클립스 WebSquare Studio 플러그인을 IntelliJ IDEA 2025.3 용으로 다시 만든 것입니다.
웹뷰 쪽은 [castle-bird/ForWebsquare5](https://github.com/castle-bird/ForWebsquare5)(MIT,
VS Code 확장)를 바탕으로 합니다. `THIRD-PARTY-NOTICES.md` 를 보세요.

## 쓰는 사람과 환경

**빌드 한 번, 설치 한 번이 비쌉니다.** 추측으로 고쳐 보내는 것보다
여기서 확인하고 보내는 것이 훨씬 낫습니다. 소통은 한국어, 간결하게.

IDE 에 넣는 방법: `./build.sh`(macOS/Linux) 또는 `build.bat`(Windows) →
`build/distributions/*.zip` → 설정 → 플러그인 → 톱니 → 디스크에서 플러그인 설치.

릴리즈: `gradle.properties` 의 `pluginVersion` 과 같은 태그(`v0.0.1`)를 푸시하면
`.github/workflows/release.yml` 이 빌드해서 GitHub 릴리즈에 zip 을 붙입니다.

```
./gradlew buildPlugin      # 결과: build/distributions/*.zip
./gradlew test             # 연결 분석(WsJavaText·WsCallChain) 테스트
./gradlew runIde           # 샌드박스 IDE. 설치·재시작 없이 가장 빠른 확인
./build.sh                 # 래퍼를 안 쓰고 IDE 의 JBR 과 Gradle 을 직접 찾는 길
```

Gradle 9 는 **Java 17~21 만** 받습니다. PATH 의 최신 JDK 로는 실패합니다.
JDK 21 이 없으면 `./build.sh`(또는 `build.bat`)를 쓰세요 — 설치된 IDE 안의
JetBrains Runtime 을 찾아 씁니다.

### 첫 빌드는 오래 걸립니다 (내려받는 양이 큽니다)

| 받는 것 | 크기 | 어디서 |
|---|---|---|
| Gradle 9.0.0 | 약 130 MB | `services.gradle.org` |
| IntelliJ Platform Gradle Plugin | 작음 | `plugins.gradle.org` |
| IntelliJ IDEA 2025.3 배포본 | **1 GB 이상** | `cache-redirector.jetbrains.com`, `download.jetbrains.com` |

한 번만 받고 그 뒤로는 `~/.gradle` 에서 재사용합니다. **첫 빌드가 몇 분씩 걸리는
것은 정상입니다.** 멈춘 것처럼 보이면 `./gradlew buildPlugin --info` 로 받는
중인지 봅니다.

**망이 막힌 곳에서는 첫 빌드가 되지 않습니다.** 위 네 도메인이 열려 있어야
합니다. 클라우드에서 돌리는 클로드코드라면 claude.ai 의 설정 → Capabilities 에서
허용 도메인에 넣어야 합니다. 그럴 수 없는 기계라면
`~/.gradle` 과 플러그인 캐시를 한 번 받아 둔 기계에서 옮기는 수밖에 없습니다.

## 깨뜨리지 말 것

하나씩 다 비싸게 배운 것들입니다. 되돌리기 전에 이유를 읽으세요.

**1. 사용자가 편집하지 않은 공백·서식을 절대 바꾸지 않습니다.**
화면 XML 에 쓰는 유일한 경로는 `WsDesignerPanel.applyEdits` 입니다. 들여쓰기를
벗기고 다시 입히는 왕복은 항등이 아니어서, 파일을 열었다 닫기만 해도 git diff 가
생겼습니다. 그래서 그 코드(`WsScriptPanel` 계열 13개 파일)를 통째로 지웠습니다.

**2. 하단 탭은 하나입니다.** `WebSquare` / `Script` / `Source` / 연결 탭들 /
`+ 연결`. 디자이너 탭을 따로 만들지 않습니다.

**3. Script 탭은 `EditorFactory.createEditor` 로 만든 맨 에디터입니다.**
문서는 Source 탭과 공유하고, 접힘만 따로 둡니다. 맨 에디터에는 데몬 분석도,
VCS 줄 추적도, **접기 패스도** 붙지 않습니다. 그래서 빠르고 접힘이 유지됩니다.

- `PsiAwareTextEditorProvider` 로 바꾸면 같은 문서에 분석기가 둘이 되어 편집이
  몇 분씩 멈춥니다.
- Source 탭 에디터를 빌려 접으면 접기 패스가 내 영역을 지우거나 펼치고, 다시
  거는 리스너와 서로를 계속 깨워 느려집니다.
- 대신 실시간 검사 밑줄과 줄 끝 인라인 블레임은 없습니다. 그 둘과 속도는 같이
  가질 수 없습니다. 속도를 고른 것이 사용자의 선택입니다.

**4. `WsMultiTabEditor.getEditor()` 는 항상 같은 에디터를 돌려줍니다**(Source).
탭에 따라 바꾸면 플랫폼의 "FileEditor 하나에 Editor 하나" 전제가 깨져
`LineStatusMarkerRenderer - Highlighter is damaged` 가 쏟아집니다.

**5. 초기화는 단계마다 가둡니다.** `WsDesignerPanel.onLoaded` 는
다리 걸기 → 호스트 설정 → **문서 보내기** 순서로 꼭 필요한 것을 먼저 하고,
테마·글꼴·옵션은 뒤에서 `safely()` 로 각각 가둡니다. 곁다리 한 단계를 맨 앞에
두었다가 거기서 터져 탭이 통째로 죽은 적이 있습니다.
**새 준비 단계를 더할 때는 반드시 `safely()` 안에, 문서 보내기 뒤에 둡니다.**

**6. EDT 에서 `WsOpen.find` 가 `null` 인 것은 "파일 없음"이 아닙니다.**
프리징을 막으려고 EDT 에서는 VFS 새로고침을 하지 않습니다. 그 `null` 을 보고
연결을 지웠다가, 자동 연결이 저장한 것을 패널이 그려지는 순간 되지우는 버그가
있었습니다. 지우려면 `Files.exists` 로 확인하세요.

**7. 전체 프로젝트 순회 금지.** `ProjectFileIndex.iterateContent` 는 긴 읽기
잠금을 쥐고 EDT 를 멈춥니다. 인덱스만 씁니다 —
`FilenameIndex.getVirtualFilesByName`, `CacheManager.getVirtualFilesWithWord`.

**8. 자동 연결은 `WsLinks.tabIdFor` 로 실제 있는 탭 id 에 맞춰 저장합니다.**
기본 id(`controller`)로 저장했는데 탭 목록이 사용자 손에 덮여 그 id 가 없으면,
저장은 되고 어디에도 안 보입니다.

**9. 웹뷰 글꼴 `@font-face` 는 테마 CSS 와 다른 `<style>` 요소에 넣습니다.**
한 요소에 같이 넣으면 CSS 가 깨질 때 뒤따르는 테마 변수까지 통째로 먹힙니다 —
CSS 는 닫히지 않은 문자열을 끝까지 삼킵니다.

**10. 백그라운드 스레드에서 PSI·문서를 읽을 때는 `ReadAction.compute`,
EDT 에서 모델을 만질 때는 `runWriteIntentReadAction`.**

**11. `+ 연결` 분석은 자바 PSI 없이 글자로 합니다(`WsJavaText`).** 플러그인은 Java
플러그인에 기대지 않습니다. DAO 가 쿼리 아이디를 만드는 꼴(상수 `NAMESPACE + "id"`,
`"패키지.Mapper.id"` 문자열, 다른·부모 클래스 상수, `X.class.getName()`)을 새로 받으려면
`WsJavaTextTest` 에 그 꼴을 먼저 넣고 고치세요. 메서드 단위로 못 찾은 곳은
`WsAutoLink.fallback` 이 예전 파일 단위로 메웁니다 — 지우면 예전보다 덜 찾습니다.
연결 경로는 프로젝트 기준 상대경로로 `WsLinkStore` 에 담고, 밖으로는 늘 절대경로를 냅니다.

## 구조

```
src/main/java/com/websquare/idea/
  editor/   WsEditorProvider, WsMultiTabEditor(하단 탭), WsScriptTab,
            WsLinkTab, WsLinkManagerPanel(+ 연결), WsCssResolver
  web/      WsDesignerPanel(JCEF 호스트), WsWebServer(/fs /state /preview /res),
            WsTheme(IntelliJ 테마 → --vscode-* 변수), WsLinks, WsAutoLink,
            WsCallChain(action → 메서드 → 쿼리 흐름), WsJavaText(자바·매퍼 XML 글자 분석),
            WsLinkStore(화면별 연결, 프로젝트 workspace.xml), WsViewStore(설정 저장),
            WsOpen, WsJson, WsDevtoolsAction,
            WsPopupWindow(디자인 탭 팝업을 따로 된 창으로)
  lang/     WsScriptInjector(CDATA 에 JS 주입), WsActionGotoHandler,
            자동완성 기여자들
src/main/resources/
  webview/  ForWebsquare5 번들(webview.js/css, host.js) + ATTRIBUTION.txt
  themes/   코드 편집기 테마 6개
webview-src/ 번들을 만든 쪽의 변경분 — patches/ 와 hostjs/
```

웹뷰 ↔ 플러그인은 메시지 63종입니다. 글을 고치는 모든 것은 웹뷰 안의
`host.js` 가 받아 `applyEdits` 하나로 모읍니다. 플러그인이 직접 처리하는 것은
파일 열기, 액션 이동, 설정, 테마, 글꼴 크기 같은 것들입니다.

## 웹뷰 번들을 다시 만들 때

번들은 커밋되어 있습니다(`src/main/resources/webview/`). npm 을 못 쓰는
곳에서도 그 번들을 그대로 씁니다. 다시 만들어야 할 때만:

```
git clone https://github.com/castle-bird/ForWebsquare5
cd ForWebsquare5 && git checkout 1d590f3     # 패치의 기준 커밋
git apply /path/to/webview-src/patches/*.patch
cp -r /path/to/webview-src/hostjs src/
cp /path/to/webview-src/esbuild.host.mjs .
npm install
npx tsc --noEmit -p src/webview # 타입 검사. 오류가 하나라도 있으면 멈춥니다
npx tsc --noEmit -p src/hostjs
node esbuild.js --production    # → dist/webview.js, dist/webview.css
node esbuild.host.mjs           # → dist-host/host.js
```

`dist/webview.js`, `dist/webview.css`, **`dist/chunks/` 통째로**, `dist-host/host.js`
를 `src/main/resources/webview/` 로 옮깁니다. `chunks/` 는 지우고 새로 넣습니다.
바꾼 내용은 `src/main/resources/webview/ATTRIBUTION.txt` 에 기록하세요 — MIT 조건입니다.

**`chunks/` 를 빼먹으면 디자이너가 하얗게 뜹니다.** 청크 이름은 내용의 해시라,
패치가 닿은 청크는 이름이 바뀝니다. `webview.js` 만 옮겼더니 새 이름의 청크를
못 찾아 첫 import 에서 죽었습니다(`chunk-VJK57U6C.js` 누락).
옮긴 뒤 빠진 청크가 없는지 확인합니다:

```
cd src/main/resources/webview
grep -ohE '"\./(chunks/)?[A-Za-z0-9_-]+\.js"' webview.js chunks/*.js | tr -d '"' \
  | sed 's#^\./chunks/##; s#^\./##' | sort -u \
  | while read f; do [ -f "chunks/$f" ] || echo "빠짐: $f"; done
```

아무것도 안 나오면 됩니다.

**웹뷰 탭바에는 연결 탭이 없습니다.** 연결 탭은 IntelliJ 하단 탭과
`+ 연결` 이 맡습니다. 웹뷰 저장소의 `linkTabs` 초기값을 `[]` 로 두고(`store.ts.patch`)
탭바의 `+` 를 뺐습니다. 그래서 웹뷰의 연결 메시지(`addTab`, `renameTab`,
`removeTab`, `link`, `unlink`, `saveLink`, `openLink`, `findFiles`)는 보낼 자리가
없습니다. 플러그인이 `linkTabs` 메시지를 보내면 다시 생기니 보내지 마세요.

**타입 검사를 건너뛰면 안 됩니다.** esbuild 는 타입을 보지 않아서, 정의 안 된
함수를 불러도 빌드가 됩니다. 패치에 `eventsOf`·`dataIdsOf` 가 빠진 채 번들이
나갔고, 디자인 탭에서 우클릭하는 순간 `ReferenceError` 로 웹뷰가 통째로
사라졌습니다.

## 남은 일

- ERD "사용 테이블" 기능 — 지금은 탭에 "기능 미구현" 만 띄웁니다.
  만들려면 `main.tsx.patch` 의 ERD 줄을 원래 `UsedTablesPane` 으로 되돌리고
  메시지 4개(`loadUsedTables`, `saveUsedTables`, `chooseTablesFolder`,
  `saveTablesImage`)를 받아야 합니다. 그때 SQL 방언 설정도 다시 필요합니다
  (설정 메뉴에서 뺐고, 플러그인은 늘 `standard` 를 보냅니다)
- 테스트는 연결 분석에만 있습니다(`src/test/.../web`). 더 할 것: script 범위 계산,
  경로 JSON 왕복
- IntelliJ Platform Gradle Plugin 2.18.1 → 2.20.1 (합의 하에 보류)

## 막혔을 때

- 웹뷰가 안 그려지면 `도구 → WebSquare: 웹뷰 개발자 도구` 로 콘솔을 봅니다.
  웹뷰 안에서 난 오류를 볼 유일한 창구입니다.
- 준비 단계가 빠졌으면 `도움말 → 로그 보기` 에서 `단계에서 실패했습니다` 를
  찾습니다.
- 느려졌으면 먼저 **언제부터** 느려졌는지 묻습니다. 추측으로 범인을 고르다
  하루를 버린 적이 있습니다. `idea.log` 에서 `Highlighter is damaged` 와
  `Slow operations` 를 봅니다.
