# 웹뷰 쪽 변경분

`src/main/resources/webview/` 의 번들을 만들 때 원본에 더한 것들입니다.
원본: https://github.com/castle-bird/ForWebsquare5 — 기준 커밋 `1d590f3`

- `patches/` — 원본 파일에 대한 diff 17개
- `hostjs/` — 이 포트에서 새로 쓴 호스트 쪽 코드(원본의 VS Code 의존을 대신)
- `esbuild.host.mjs` — 그 호스트 코드를 묶는 빌드 스크립트
- `esbuild.probe.mjs` — `hostjs/__test/styles.probe.ts` 를 묶습니다. CSS·스타일
  해석 파이프라인을 IDE 없이 Node 에서 확인하는 하네스입니다

되살리는 방법은 저장소 뿌리의 `CLAUDE.md` 의 "웹뷰 번들을 다시 만들 때" 를
보세요. 폐쇄망에서는 npm 을 못 쓰므로, 커밋된 번들이 결과물입니다.

패치 17개는 기준 커밋에 깨끗이 붙고, 붙여서 다시 빌드한 결과가 커밋된 번들과 같은 것을
확인했습니다. 청크 파일 이름(`chunk-XXXXXXXX.js`)의 해시만 다를 수 있습니다 — 빌드한
폴더 경로에 따라 바뀝니다. 그래서 다시 빌드했으면 `chunks/` 를 통째로 바꿔 넣으세요.

패치를 바꿨으면 `src/main/resources/webview/ATTRIBUTION.txt` 에도 적으세요.
