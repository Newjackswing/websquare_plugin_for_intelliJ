# 제3자 고지

## ForWebsquare5

이 플러그인의 WebSquare 탭(디자이너·속성 패널·코드 편집기)은
[castle-bird/ForWebsquare5](https://github.com/castle-bird/ForWebsquare5) 를
바탕으로 합니다. MIT 라이선스입니다. 원문은 `licenses/ForWebsquare5-LICENSE` 에
있습니다.

가져온 것:

- `src/main/resources/webview/webview.js`, `webview.css`, `chunks/` — 웹뷰 번들
- `src/main/resources/themes/*.json` — 코드 편집기 테마
- `webview-src/patches/*.patch` — 번들을 만들 때 원본에 더한 변경분

원본에서 바꾼 내용은 `src/main/resources/webview/ATTRIBUTION.txt` 에 항목별로
적어 두었습니다. 기준 커밋은 `1d590f3` 입니다.

`src/main/resources/webview/host.js` 와 `webview-src/hostjs/` 는 이 포트에서
새로 쓴 것입니다(원본의 VS Code 의존 부분을 대신합니다).

## 테마 파일

`src/main/resources/themes/github-*.json` 은 GitHub 의 VS Code 테마에서
왔습니다. 라이선스는 같은 폴더의 `github-LICENSE.txt` 를 보세요.
