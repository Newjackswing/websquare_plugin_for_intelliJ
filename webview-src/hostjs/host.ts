/**
 * IntelliJ 플러그인 안에서 도는 호스트 로직.
 *
 * ForWebsquare5 의 확장 호스트(src/vscode)가 하던 일 가운데 파일만 읽으면 되는 부분을
 * 웹뷰와 같은 페이지에서 그대로 돌립니다. src/project 와 src/core 는 vscode 를 쓰지 않아
 * 고치지 않고 가져다 씁니다. 파일 읽기는 플러그인이 띄운 로컬 HTTP 서버로 넘깁니다.
 */
import { configureFs } from './shim/fs';
import { configurePath, configureCwd } from './shim/path';
import type { CodeTarget, ToExtension, ToWebview, CssRuleSource } from '../core/protocol';
import type { XmlNode } from '../core/xmlModel';
import { parseXml, defOf, pathTo, nodeAt } from '../core/xmlModel';
import { prepareNodeEdit, type NodeEdit } from '../core/nodeEdit';
import {
	applyLineChanges, editableScript, encodeScript, scriptBody, sourceChange, type TextEdit,
} from '../core/edit';
import {
	findPaletteDef, insertComponent, insertPositions, insertTarget, paletteKey,
} from '../core/palette';
import type { InsertPosition } from '../core/paste';
import { ENGINE_PAGE } from '../core/webPath';
import { annotate, loadComponents, loadDefaultStyles, type ComponentDef } from '../project/components';
import { stylesheetFiles, scopeCss, resolveStyleUrls, findEngineRoot } from '../project/styles';
import { attachFrames, resolveSrc } from '../project/frames';
import { engineModules } from '../project/modules';
import { findWebImages } from '../project/images';
import { shadowMarkup } from '../project/snapshot';
import { contextPathsOf, useContextPaths, webPath, fromWebPath } from '../project/paths';
import { detectContextPaths } from '../project/contextPath';
import { fromVsCodeTheme, parseJsonc, type VsTheme } from '../core/codeTheme';
import type { ThemeOverlay } from '../core/codeTheme';
import { readFile } from './shim/fs';

interface HostConfig {
	fsUrl: string;
	stateUrl?: string;
	resBase: string;
	sep: string;
	cwd: string;
	webRoot?: string;
	installRoot?: string;
	skinPath?: string;
	definitionFile?: string;
	screenFile?: string;
	contextPath?: string[];
}

declare global {
	interface Window {
		__wsHost?: HostConfig;
		__wsUndo?: (redo: boolean) => void;
		__wsToHost?: (payload: string) => void;
		__wsHostReady?: () => void;
		__wsHostDoc?: (json: string) => void;
		__wsCodeTheme?: (payload: string) => void;
	}
}

let cfg: HostConfig | undefined;
let defs: ComponentDef[] = [];
let udcs = new Set<string>();
let engineRoot: string | undefined;
let detected: string[] = [];

/** 따로 된 팝업 창(IntelliJ)에도 보내야 하는 답. 플러그인이 열린 팝업 창으로 넘긴다(없으면 버린다). */
const POPUP_RELAY = new Set<string>(['popupAck']);
const toWebview = (msg: ToWebview) => {
	window.postMessage(msg, '*');
	if (POPUP_RELAY.has(msg.type)) { toJava(JSON.stringify({ type: 'popupRelay', msg })); }
};

/**
 * 플러그인이 고른 코드 편집기 테마를 적용한다.
 *
 * VS Code 테마 .json 을 층(ThemeOverlay)으로 바꾸는 일은 core 에 이미 있다
 * (fromVsCodeTheme). 그래서 플러그인은 파일 글자만 넘기고 바꾸는 것은 여기서
 * 한다 — 같은 코드를 Java 로 옮겨 적지 않으려는 것이다.
 *
 * payload: { json?, id?, label?, common?, own? }
 * json 이 없으면 덧칠 없이 IntelliJ 테마(밝음·어두움)만 따라간다.
 */
window.__wsCodeTheme = (payload: string) => {
	let imported: ThemeOverlay | undefined;
	let dark: boolean | undefined;
	let id: string | undefined;
	let label: string | undefined;
	let common: ThemeOverlay | undefined;
	let own: ThemeOverlay | undefined;
	try {
		const p = JSON.parse(payload) as { json?: string; id?: string; label?: string; common?: ThemeOverlay; own?: ThemeOverlay };
		id = p.id;
		label = p.label;
		common = p.common;
		own = p.own;
		if (p.json) {
			const { dark: isDark, ...overlay } = fromVsCodeTheme(parseJsonc(p.json) as VsTheme);
			imported = overlay;
			dark = isDark;
		}
	} catch (e) {
		toWebview({ type: 'toast', message: `테마를 읽지 못했습니다: ${message(e)}` });
		return;
	}
	toWebview({
		type: 'codeTheme', theme: 'vscode',
		...id !== undefined && { id }, ...label !== undefined && { label },
		...dark !== undefined && { dark },
		...imported && { imported }, ...common && { common }, ...own && { own },
	});
};

/** 플러그인이 올린 로컬 서버 주소로 바꿉니다. 웹 루트 밖이면 던집니다. */
function toUri(fsPath: string): string {
	if (!cfg) { throw new Error('호스트 설정 없음'); }
	return cfg.resBase + encodeURIComponent(fsPath);
}

const message = (e: unknown) => (e instanceof Error ? e.message : String(e));

// ---------- 메시지 ----------

async function sendDefinitions(): Promise<void> {
	if (!cfg?.definitionFile) {
		toWebview({ type: 'definitions', defs: [], error: '컴포넌트 정의(WebSquareConfig.xml)를 찾지 못했습니다. 설정에서 WebSquare Studio 폴더를 지정하세요.' });
		return;
	}
	try {
		defs = await loadComponents(cfg.definitionFile);
		toWebview({ type: 'definitions', defs });
	} catch (e) {
		defs = [];
		toWebview({ type: 'definitions', defs: [], error: `컴포넌트 정의 읽기 실패: ${message(e)}` });
	}
}

async function sendStyles(): Promise<void> {
	if (!cfg?.webRoot || !cfg.screenFile) {
		toWebview({ type: 'styles', css: [], error: '웹 루트를 찾지 못해 CSS 를 적용하지 못했습니다.' });
		return;
	}
	const css: string[] = [], rules: CssRuleSource[] = [], imports: string[] = [];
	const failed: string[] = [], broken: string[] = [];
	try {
		const text = await currentText();
		const files = await stylesheetFiles(cfg.webRoot, cfg.screenFile, text, engineRoot, cfg.skinPath);
		for (const { file, root } of files) {
			let source: string;
			try {
				source = await readFile(file, 'utf8') as string;
			} catch {
				failed.push(file);
				continue;
			}
			const errors: string[] = [];
			css.push(scopeCss(source, file, root, toUri, imports, errors, rules));
			broken.push(...errors.map(x => `${file} ${x}`));
		}
	} catch (e) {
		toWebview({ type: 'styles', css, rules, imports, error: `CSS 목록(websquare/config.xml) 읽기 실패: ${message(e)}` });
		return;
	}
	const error = [
		failed.length && `CSS 를 읽지 못함: ${failed.join(', ')}`,
		broken.length && `CSS 문법 오류(그 부분만 빼고 적용): ${broken.join(', ')}`,
		!css.length && 'CSS 를 하나도 찾지 못했습니다. 설정에서 WebSquare Studio 폴더 또는 CSS 폴더를 지정하세요.',
	].filter(Boolean).join(' / ');
	lastRules = rules;
	toWebview({ type: 'styles', css, rules, imports, ...error && { error } });
}

/**
 * 화면이 <script src="..."> 로 불러오는 JS 의 주소(나온 순서, 중복 없이).
 * 주석 안의 것은 뺍니다. 다른 서버(http:, https:, //)는 읽을 수 없어 뺍니다.
 */
function screenScriptSrcs(text: string): string[] {
	const head = text.slice(0, Math.max(0, text.indexOf('</head>'))).replace(/<!--[\s\S]*?-->/g, '');
	const srcs: string[] = [];
	for (const m of head.matchAll(/<script\b[^>]*?\bsrc\s*=\s*(["'])(.*?)\1/gi)) {
		const src = m[2].trim();
		if (src && !/^([a-z][\w+.-]*:|\/\/)/i.test(src) && !srcs.includes(src)) { srcs.push(src); }
	}
	return srcs;
}

/** 마지막으로 공통 JS 를 읽은 화면 import 목록. 바뀔 때만 다시 읽습니다. */
let lastScriptSrcs: string | undefined;
let modulesRequest = 0;

/**
 * 공통 JS: websquare/config.xml 의 engine module + 이 화면이 <script src> 로 불러온 JS.
 *
 * 화면 import 는 원본(VS Code 판)에 없던 것입니다. 경로는 화면 기준으로 풀고, 웹 루트
 * 기준 절대 주소(/...)로 바꿔 둡니다. 그래야 정의 파일 열기(openModule)가
 * config.xml 것과 같은 방식으로 찾습니다.
 */
async function sendModules(): Promise<void> {
	if (!cfg?.webRoot) { return; }
	const webRoot = cfg.webRoot;
	const request = ++modulesRequest;
	const srcs = screenScriptSrcs(docText);
	lastScriptSrcs = srcs.join('\n');
	try {
		const { files, failed } = await engineModules(webRoot);
		const seen = new Set(files.map(f => { try { return fromWebPath(webRoot, f.path, ENGINE_PAGE); } catch { return f.path; } }));
		if (cfg.screenFile && srcs.length) {
			const screenUrl = webPath(webRoot, cfg.screenFile);
			const loaded = await Promise.all(srcs.map(async src => {
				try {
					const file = fromWebPath(webRoot, src.replace(/[?#].*$/, ''), screenUrl);
					if (seen.has(file)) { return undefined; }
					seen.add(file);
					return { path: webPath(webRoot, file), text: await readFile(file, 'utf8') as string };
				} catch {
					return { src };
				}
			}));
			for (const r of loaded) {
				if (!r) { continue; }
				if (r.text !== undefined) { files.push({ path: r.path, text: r.text }); } else { failed.push(r.src); }
			}
		}
		if (request !== modulesRequest) { return; }
		toWebview({ type: 'modules', files, ...failed.length && { error: `공통 JS 를 읽지 못함: ${failed.join(', ')}` } });
	} catch (e) {
		if (request !== modulesRequest) { return; }
		toWebview({ type: 'modules', files: [], error: `공통 JS 목록 읽기 실패: ${message(e)}` });
	}
}

async function sendImages(): Promise<void> {
	if (!cfg?.webRoot) { return; }
	try {
		const items = (await findWebImages(cfg.webRoot)).map(web => ({
			path: web,
			uri: toUri(`${cfg!.webRoot}${cfg!.sep}${web.split('/').join(cfg!.sep)}`),
		}));
		toWebview({ type: 'images', items, contextPaths: [...contextPathsOf(cfg.webRoot)] });
	} catch {
		// 이미지 피커는 없어도 편집에 지장 없음
	}
}

// ---------- 화면 문서 ----------

let docText = '';
let docVersion = -1;

/**
 * Script 탭에 보일 본문.
 *
 * 저장은 editableScript() 를 기준으로 범위를 잡으므로, 보여 주는 글도 같은
 * 함수(scriptBody)로 뽑아야 합니다. 다른 구현으로 뽑아 보내면 편집한 줄 번호가
 * 어긋나 엉뚱한 곳이 바뀝니다.
 */
function currentScript(root: ReturnType<typeof parseXml>): { text: string; note?: string } {
	if (!root) { return { text: '', note: 'XML 을 읽지 못했습니다.' }; }
	const body = scriptBody(docText, root);
	return typeof body === 'string' ? { text: '', note: body } : { text: body.text };
}

const currentText = async () => docText;

/** 플러그인이 보낸 원문에 파일을 읽어야 아는 정보(하위 화면·이미지 주소)를 붙여 웹뷰로 넘깁니다. */
async function sendDocument(): Promise<void> {
	const parsed = parseXml(docText);
	const base = { type: 'document', version: docVersion, text: docText,
		script: currentScript(parsed) } as const;
	if (!cfg?.webRoot || !cfg.screenFile) {
		toWebview(base);
		return;
	}
	try {
		const root = parsed;
		const frames: Record<number, { frame?: XmlNode; frameError?: string }> = {};
		const urls: Record<number, string> = {};
		const styleUrls: Record<number, string> = {};
		const imageUrl = (src: string) => {
			try {
				return toUri(fromWebPath(cfg!.webRoot!, src, ENGINE_PAGE));
			} catch {
				return undefined;
			}
		};
		if (root) {
			udcs = new Set<string>();
			annotate(root, defs, udcs);
			await attachFrames(root, cfg.screenFile, cfg.webRoot, defs, udcs);
			const resolve = (n: XmlNode, inFrame = false): void => {
				const url = defOf(n, defs)?.realType === 'image' && n.attrs.src ? imageUrl(n.attrs.src) : undefined;
				const renderStyle = n.attrs.style ? resolveStyleUrls(n.attrs.style, cfg!.webRoot!, toUri) : undefined;
				if (inFrame) {
					if (url) { n.url = url; }
					if (renderStyle) { n.renderStyle = renderStyle; }
				} else {
					if (url) { urls[n.index] = url; }
					if (renderStyle) { styleUrls[n.index] = renderStyle; }
					if (n.frame || n.frameError) {
						frames[n.index] = { ...n.frame && { frame: n.frame }, ...n.frameError && { frameError: n.frameError } };
					}
				}
				n.children.forEach((c: XmlNode) => resolve(c, inFrame));
				if (n.frame) { resolve(n.frame, true); }
			};
			resolve(root);
		}
		toWebview({
			...base,
			...udcs.size && { udcs: [...udcs] },
			...Object.keys(frames).length && { frames },
			...Object.keys(urls).length && { urls },
			...Object.keys(styleUrls).length && { styleUrls },
		});
	} catch (e) {
		toWebview({ ...base, error: message(e) });
	}
}

// ---------- 보기 설정 ----------

/**
 * 눌러서 바꾸는 설정(팔레트 즐겨찾기·탭 순서·패널 상태 등)을 플러그인이 기억합니다.
 * 값은 웹뷰가 쓰는 모양 그대로 보내고, 플러그인은 뜻을 해석하지 않습니다.
 */
type ViewState = Record<string, unknown>;

let view: ViewState = {};

/** 마지막으로 보낸 CSS 규칙. openCss 가 가리키는 자리를 찾는 데 씁니다. */
let lastRules: CssRuleSource[] = [];

async function loadViewState(): Promise<void> {
	if (!cfg?.stateUrl) { return; }
	try {
		const res = await fetch(cfg.stateUrl);
		const json = await res.json() as { ok: boolean; result?: ViewState };
		view = json.ok && json.result ? json.result : {};
	} catch {
		view = {};
	}
	sendViewState();
}

function save(key: string, value: unknown): void {
	if (value === undefined) {
		delete view[key];
	} else {
		view[key] = value;
	}
	if (!cfg?.stateUrl) { return; }
	void fetch(cfg.stateUrl, {
		method: 'POST',
		headers: { 'Content-Type': 'application/json' },
		body: JSON.stringify({ key, value: value === undefined ? null : value }),
	}).catch(() => undefined);
}

const strings = (v: unknown): string[] => (Array.isArray(v) ? v.filter(x => typeof x === 'string') : []);
const bool = (v: unknown, fallback: boolean) => (typeof v === 'boolean' ? v : fallback);

/** 이 화면만 따로 기억하는 값의 키. */
const perFile = (key: string) => `${key}:${cfg?.screenFile ?? ''}`;

function sendViewState(): void {
	toWebview({ type: 'paletteFavorites', keys: strings(view.paletteFavorites) });
	toWebview({ type: 'jsApiFavorites', keys: strings(view.jsApiFavorites) });
	toWebview({ type: 'tabOrder', order: strings(view.tabOrder) });
	toWebview({ type: 'tabPosition', position: view.tabPosition === 'top' ? 'top' : 'bottom' });
	toWebview({ type: 'panelFont', font: view.panelFont === 'editor' ? 'editor' : 'ui' });
	toWebview({ type: 'minimap', on: bool(view.minimap, true) });
	// 애니메이션·코드 Git blame 은 설정 메뉴에서 뺐습니다. 예전에 저장한 값이
	// 남아 있어도 끌 수 없게 되지 않도록 늘 기본값(애니메이션 켬, blame 끔)을 보냅니다.
	// blame 은 플러그인이 자료를 보내지 않아 켜도 아무것도 나오지 않았습니다.
	toWebview({ type: 'animation', on: true });
	toWebview({ type: 'codeBlame', on: false });
	toWebview({ type: 'jsApiPanel', on: bool(view.jsApiPanel, false) });
	if (typeof view.jsApiWidth === 'number') {
		toWebview({ type: 'jsApiWidth', width: view.jsApiWidth });
	}
	const own = view[perFile('jsApiPanelFile')];
	toWebview({ type: 'jsApiPanelFile', ...(typeof own === 'boolean' ? { on: own } : {}) });
}

/** 설정 메시지. 저장하고 바뀐 값을 웹뷰에 돌려줍니다. */
function viewSetting(msg: ToExtension): boolean {
	switch (msg.type) {
		case 'setPaletteFavorite': {
			const def = findPaletteDef(defs, msg.component);
			if (!def) { return true; }
			const key = paletteKey(def);
			const current = strings(view.paletteFavorites);
			const keys = msg.favorite
				? [...new Set([...current, key])]
				: current.filter(k => k !== key);
			save('paletteFavorites', keys);
			toWebview({ type: 'paletteFavorites', keys });
			return true;
		}
		case 'reorderPaletteFavorites': {
			// 저장 중에 추가된 항목은 남기고 순서만 바꿉니다.
			const current = strings(view.paletteFavorites);
			const keys = [...new Set([...strings(msg.keys).filter(k => current.includes(k)), ...current])];
			save('paletteFavorites', keys);
			toWebview({ type: 'paletteFavorites', keys });
			return true;
		}
		case 'setJsApiFavorite': {
			const current = strings(view.jsApiFavorites);
			const keys = msg.favorite
				? [...new Set([...current, msg.key])]
				: current.filter(k => k !== msg.key);
			save('jsApiFavorites', keys);
			toWebview({ type: 'jsApiFavorites', keys });
			return true;
		}
		case 'reorderJsApiFavorites': {
			const current = strings(view.jsApiFavorites);
			const keys = [...new Set([...strings(msg.keys).filter(k => current.includes(k)), ...current])];
			save('jsApiFavorites', keys);
			toWebview({ type: 'jsApiFavorites', keys });
			return true;
		}
		case 'setTabOrder':
			save('tabOrder', strings(msg.order));
			toWebview({ type: 'tabOrder', order: strings(msg.order) });
			return true;
		case 'setTabPosition':
			save('tabPosition', msg.position);
			toWebview({ type: 'tabPosition', position: msg.position });
			return true;
		case 'setPanelFont':
			save('panelFont', msg.font);
			toWebview({ type: 'panelFont', font: msg.font });
			return true;
		case 'setMinimap':
			save('minimap', msg.on);
			toWebview({ type: 'minimap', on: msg.on });
			return true;
		case 'setAnimation':
			save('animation', msg.on);
			toWebview({ type: 'animation', on: msg.on });
			return true;
		case 'setCodeBlame':
			save('codeBlame', msg.on);
			toWebview({ type: 'codeBlame', on: msg.on });
			return true;
		case 'setJsApiPanel':
			save('jsApiPanel', msg.on);
			toWebview({ type: 'jsApiPanel', on: msg.on });
			return true;
		case 'setJsApiPanelFile':
			// 기본값과 같으면 이 화면 기억을 지웁니다.
			save(perFile('jsApiPanelFile'), msg.on);
			toWebview({ type: 'jsApiPanelFile', ...(typeof msg.on === 'boolean' ? { on: msg.on } : {}) });
			return true;
		case 'setJsApiWidth':
			save('jsApiWidth', msg.width);
			return true;
		default:
			return false;
	}
}

// ---------- 편집 ----------

/** prepareNodeEdit 가 다루는 메시지. 전부 같은 방식으로 처리합니다. */
const NODE_EDITS = new Set<string>([
	'wrap', 'setAttr', 'setText', 'paste', 'delete', 'move', 'addData',
	'editDataFields', 'addSubmission', 'editSubmission', 'editChoices',
	'editGridCells', 'editHistory', 'bindGrid', 'createGrid', 'addGridPart',
	'mergeCells', 'unmergeCells', 'gridColumns',
]);

/** 팝업을 띄운 편집은 결과를 알려 줘야 웹뷰가 팝업을 닫습니다. */
const POPUP_EDITS = new Set<string>([
	'editDataFields', 'addSubmission', 'editSubmission', 'editChoices',
	'editGridCells', 'createGrid',
]);

const toast = (message: string) => toWebview({ type: 'toast', message });

/** 문서를 바꾸는 일은 플러그인이 합니다(되돌리기·저장이 IDE 와 맞아야 합니다). */
function applyEdits(changes: TextEdit[], base = 0): void {
	if (!changes.length) { return; }
	toJava(JSON.stringify({ type: 'applyEdits', base, changes }));
}

/** 줄·칸을 글자 위치로. source 탭 편집에 씁니다. */
function offsetOf(text: string, line: number, ch: number): number {
	let at = 0;
	for (let i = 0; i < line; i++) {
		const next = text.indexOf('\n', at);
		if (next < 0) { return text.length; }
		at = next + 1;
	}
	return Math.min(at + ch, text.length);
}

function nodeEdit(msg: NodeEdit): void {
	const version = (msg as { version?: number }).version;
	if (typeof version === 'number' && version !== docVersion) {
		if (POPUP_EDITS.has(msg.type)) {
			toWebview({ type: 'popupAck', popup: (msg as { popup?: string }).popup ?? '', ok: false,
				error: '문서가 바뀌었습니다. 다시 시도해 주세요.' });
		} else {
			toast('문서가 바뀌었습니다. 다시 시도해 주세요.');
		}
		return;
	}
	const plan = prepareNodeEdit(docText, msg);
	if (!plan) {
		if (POPUP_EDITS.has(msg.type)) {
			toWebview({ type: 'popupAck', popup: (msg as { popup?: string }).popup ?? '', ok: false,
				error: 'XML 을 읽지 못해 편집하지 못했습니다.' });
		}
		return;
	}
	if ('error' in plan) {
		if (POPUP_EDITS.has(msg.type)) {
			toWebview({ type: 'popupAck', popup: (msg as { popup?: string }).popup ?? '', ok: false, error: plan.error });
		} else {
			toast(plan.error);
		}
		return;
	}
	applyEdits(plan.changes);
	if (POPUP_EDITS.has(msg.type)) {
		toWebview({ type: 'popupAck', popup: (msg as { popup?: string }).popup ?? '', ok: true });
	}
	if (plan.notice) { toast(plan.notice); }
}

/**
 * Script 탭·Source 탭 저장.
 *
 * 편집기는 codeAck 를 받기 전까지 다음 입력을 큐에만 쌓아 둡니다(inFlight).
 * 그래서 어떤 경로로 끝나든 ack 를 반드시 한 번 보내야 합니다. 안 보내면
 * 그 뒤 입력·되돌리기가 소스에 반영되지 않고 편집기가 멈춥니다.
 *
 * ack 의 version 은 적용이 끝난 뒤의 문서 버전이어야 합니다. 적용 전 버전을
 * 보내면 편집기가 들고 있는 기준 버전이 뒤처집니다.
 */
function setCode(msg: Extract<ToExtension, { type: 'setCode' }>): void {
	// 연결 파일(Controller·Service·Mapper)은 다음 단계입니다.
	if (msg.target !== 'script' && msg.target !== 'source') {
		toJava(JSON.stringify(msg));
		return;
	}
	if (msg.version !== docVersion) {
		// 기준이 어긋난 편집은 적용하면 엉뚱한 곳이 바뀝니다. 편집기가 충돌을 알립니다.
		ackCode(msg.target, false);
		return;
	}
	if (msg.target === 'script') {
		const body = editableScript(docText);
		if (!body) {
			ackCode(msg.target, false);
			toast('Script 본문을 찾지 못해 저장하지 못했습니다.');
			return;
		}
		const change = sourceChange(docText.slice(body.start, body.end),
			encodeScript(applyLineChanges(body.text, msg.changes), body.cdata));
		if (!change) {
			ackCode(msg.target, true);
			return;
		}
		applyEdits([change], body.start);
		ackAfterApply(msg.target);
		return;
	}
	const changes = msg.changes.map(c => ({
		start: offsetOf(docText, c.fromLine, c.fromCh),
		end: offsetOf(docText, c.toLine, c.toCh),
		replacement: c.insert,
	})).filter(c => c.replacement !== docText.slice(c.start, c.end));
	if (!changes.length) {
		ackCode(msg.target, true);
		return;
	}
	applyEdits(changes);
	ackAfterApply(msg.target);
}

const ackCode = (target: CodeTarget, ok: boolean) =>
	toWebview({ type: 'codeAck', target, ok, version: docVersion });

/** 바뀐 문서가 돌아오면 그 버전으로 알립니다. 안 돌아오면 편집기를 풀어 줍니다. */
let waitingAck: { target: CodeTarget; timer: number } | undefined;

function ackAfterApply(target: CodeTarget): void {
	if (waitingAck) { clearTimeout(waitingAck.timer); }
	waitingAck = {
		target,
		timer: setTimeout(() => {
			const pending = waitingAck;
			waitingAck = undefined;
			if (pending) { ackCode(pending.target, false); }
		}, 3000) as unknown as number,
	};
}

function flushAck(): void {
	if (!waitingAck) { return; }
	clearTimeout(waitingAck.timer);
	const target = waitingAck.target;
	waitingAck = undefined;
	ackCode(target, true);
}

/** 팔레트에서 끌어 놓은 컴포넌트 넣기. */
async function insertFromPalette(msg: Extract<ToExtension, { type: 'insertComponent' }>): Promise<void> {
	if (msg.version !== docVersion) {
		toast('문서가 바뀌었습니다. 다시 넣어 주세요.');
		return;
	}
	const def = findPaletteDef(defs, msg.component);
	if (!def) {
		toast('팔레트 컴포넌트 정의를 찾지 못했습니다.');
		return;
	}
	const root = parseXml(docText);
	const path = root && msg.index !== undefined ? pathTo(root, msg.index) : undefined;
	if (msg.index !== undefined && !path) { return; }
	const target = root ? insertTarget(root, path) : undefined;
	if (!root || !target) {
		toast('body 가 없는 화면이라 넣을 수 없습니다.');
		return;
	}
	const allowed = insertPositions(target);
	const position: InsertPosition | undefined =
		msg.position && allowed.includes(msg.position) ? msg.position : allowed[0];
	if (!position) {
		toast('여기에는 넣을 수 없습니다.');
		return;
	}
	let sizes: Map<string, Record<string, string>> | undefined;
	if (cfg?.definitionFile) {
		sizes = await loadDefaultStyles(cfg.definitionFile).catch(() => undefined);
	}
	if (msg.version !== docVersion) { return; }
	try {
		const { edit, id } = insertComponent(docText, root, target, position, def, sizes?.get(def.realType));
		// 새 노드를 고르도록 먼저 알려 두면, 바뀐 문서가 올 때 선택이 따라갑니다.
		toWebview({ type: 'select', id });
		applyEdits([edit]);
	} catch (e) {
		toast(`${def.display ?? def.id} 넣기 실패: ${message(e)}`);
	}
}

// ---------- 툴팁 ----------

/**
 * 버튼 설명을 띄웁니다.
 *
 * 두 가지 문제가 있습니다. 첫째, 아이콘만 있는 버튼 가운데 aria-label 만
 * 달린 것이 많고 브라우저는 그것으로 툴팁을 띄우지 않습니다. 둘째, JCEF 는
 * 브라우저 기본 툴팁(title)을 그려 주지 않습니다.
 *
 * 그래서 설명을 직접 그립니다. 화면 코드는 고치지 않고, title 과 aria-label 을
 * 읽어 따라다니는 작은 상자로 보여 줍니다.
 */
function installTooltips(): void {
	const tip = document.createElement('div');
	tip.id = 'ws-tip';
	tip.setAttribute('role', 'tooltip');
	document.body.appendChild(tip);

	let shown: Element | undefined;
	let timer: number | undefined;

	const hide = () => {
		if (timer) { clearTimeout(timer); timer = undefined; }
		shown = undefined;
		tip.classList.remove('on');
	};

	const textOf = (el: Element): string => {
		const title = el.getAttribute('title');
		if (title && title.trim()) { return title.trim(); }
		if (el.getAttribute('aria-hidden') === 'true') { return ''; }
		const label = el.getAttribute('aria-label');
		return label && label.trim() ? label.trim() : '';
	};

	const place = (el: Element) => {
		const box = el.getBoundingClientRect();
		tip.classList.add('on');
		const w = tip.offsetWidth;
		const h = tip.offsetHeight;
		let left = box.left + box.width / 2 - w / 2;
		left = Math.max(4, Math.min(left, window.innerWidth - w - 4));
		let top = box.bottom + 6;
		if (top + h > window.innerHeight - 4) { top = box.top - h - 6; }
		tip.style.left = `${Math.round(left)}px`;
		tip.style.top = `${Math.round(Math.max(4, top))}px`;
	};

	document.addEventListener('pointerover', e => {
		const from = e.target;
		if (!(from instanceof Element)) { return; }
		// title 이나 aria-label 을 가진 가장 가까운 조상
		let el: Element | null = from;
		let text = '';
		while (el && !text) {
			text = textOf(el);
			if (!text) { el = el.parentElement; }
		}
		if (!el || !text) {
			hide();
			return;
		}
		if (shown === el) { return; }
		hide();
		shown = el;
		timer = setTimeout(() => {
			if (shown !== el) { return; }
			tip.textContent = text;
			place(el!);
		}, 350) as unknown as number;
	}, true);

	document.addEventListener('pointerout', hide, true);
	document.addEventListener('pointerdown', hide, true);
	window.addEventListener('blur', hide);
}

// ---------- 이동·열기 ----------

/** 파일을 IDE 에서 열어 달라고 플러그인에 넘깁니다. */
function openInIde(path: string, line = -1, ch = 0, endLine = -1, endCh = 0): void {
	toJava(JSON.stringify({ type: 'openFile', path, line, ch, endLine, endCh }));
}

/** 하위 화면(frame) 열기: src 를 실제 파일 경로로 바꿔 넘깁니다. */
async function openFrame(index: number): Promise<void> {
	if (!cfg?.screenFile) { return; }
	const root = parseXml(docText);
	const node = root ? nodeAt(root, index) : undefined;
	const src = node?.attrs.src;
	if (!src) {
		toast('하위 화면 주소(src)가 없습니다.');
		return;
	}
	const file = await resolveSrc(src, cfg.screenFile, cfg.webRoot).catch(() => undefined);
	if (!file) {
		toast(`하위 화면을 찾지 못했습니다: ${src}`);
		return;
	}
	openInIde(file);
}

/** 공통 JS 열기: 웹 경로를 파일 경로로 바꿉니다. */
function openModule(msg: Extract<ToExtension, { type: 'openModule' }>): void {
	if (!cfg?.webRoot) { return; }
	try {
		openInIde(fromWebPath(cfg.webRoot, msg.path, ENGINE_PAGE),
			msg.line, msg.ch, msg.endLine, msg.endCh);
	} catch {
		toast(`공통 JS 를 찾지 못했습니다: ${msg.path}`);
	}
}

/** CSS 규칙 열기: 규칙이 적힌 파일의 그 줄로 갑니다. */
function openCss(rules: number[]): void {
	const rule = rules.map(i => lastRules[i]).find(Boolean);
	if (!rule) {
		toast('해당 CSS 규칙을 찾지 못했습니다.');
		return;
	}
	openInIde(rule.file, rule.line, rule.ch);
}

/**
 * 코드 지능 요청에 대한 응답.
 *
 * 연결 파일(Controller·Service·Mapper)은 플러그인이 IntelliJ 에디터로 띄우므로
 * 자동완성·정의로 이동·포맷·검사가 플랫폼 기능 그대로 동작합니다. 그래서 이
 * 메시지들을 웹뷰 쪽에 따로 구현하지 않습니다.
 *
 * 다만 답을 주지 않으면 편집기가 기다리는 상태로 남습니다. 빈 답을 보내
 * 바로 풀어 줍니다. 화면 XML 안의 JS 는 Source 탭에서 언어 인젝션으로
 * 자동완성·정의로 이동이 됩니다.
 */
function emptyIntelliSense(msg: ToExtension): boolean {
	switch (msg.type) {
		case 'complete':
			toWebview({ type: 'completions', id: msg.id });
			return true;
		case 'hover':
			toWebview({ type: 'hoverResult', id: msg.id });
			return true;
		case 'signature':
			toWebview({ type: 'signatureResult', id: msg.id });
			return true;
		case 'format':
			// 포맷은 Source 탭(Ctrl+Alt+L)에서 하면 됩니다. 바뀐 글 없이 끝냅니다.
			toWebview({ type: 'formatted', target: msg.target });
			return true;
		case 'definition':
			// 화면 XML 안에서의 정의로 이동은 Source 탭에서 Ctrl+클릭으로 됩니다.
			return true;
		default:
			return false;
	}
}

// ---------- 브라우저 미리보기 ----------

/** 미리보기에 쓰는 마지막 스냅샷. CSS 가 그대로면 갱신 때 다시 보내지 않습니다. */
let lastSnapshot: { css: string[]; imports: string[] } = { css: [], imports: [] };

/**
 * 캔버스 스냅샷을 플러그인에 넘깁니다.
 *
 * 마크업·스타일 조립은 원본의 snapshot.ts 를 그대로 씁니다(캔버스와 같은
 * Shadow DOM 구조). 플러그인은 그것을 로컬 서버에 올려 브라우저로 엽니다.
 */
function sendSnapshot(msg: Extract<ToExtension, { type: 'openInBrowser' | 'updateBrowserPreview' }>,
                      open: boolean): void {
	const css = msg.css ?? lastSnapshot.css;
	const imports = (msg.imports ?? lastSnapshot.imports).filter(h => /^https:\/\//i.test(h));
	lastSnapshot = { css, imports };
	const title = cfg?.screenFile
		? cfg.screenFile.split(/[\\/]/).pop() ?? 'WebSquare'
		: 'WebSquare';
	toJava(JSON.stringify({
		type: 'preview',
		open,
		title,
		markup: shadowMarkup({ html: msg.html, css }),
		imports,
	}));
}

// ---------- 플러그인(자바) 쪽 연결 ----------

/**
 * Ctrl+Z / Ctrl+Y.
 *
 * 플러그인이 이 키를 먼저 받습니다(IdeEventQueue). 웹뷰 안 코드 편집기에
 * 포커스가 있으면 그 편집기가 되돌려야 하므로 여기서 키를 다시 만들어 넣고,
 * 그렇지 않으면 IDE 되돌리기를 하라고 플러그인에 돌려줍니다.
 */
window.__wsUndo = (redo: boolean) => {
	const active = document.activeElement as HTMLElement | null;
	const inCodeEditor = active?.closest?.('.cm-editor');
	if (inCodeEditor && active) {
		active.dispatchEvent(new KeyboardEvent('keydown', {
			key: redo ? 'y' : 'z',
			code: redo ? 'KeyY' : 'KeyZ',
			keyCode: redo ? 89 : 90,
			ctrlKey: true,
			bubbles: true,
			cancelable: true,
		}));
		return;
	}
	toJava(JSON.stringify({ type: 'ideUndo', redo }));
};

/** 플러그인이 화면 원문을 보낼 때 부릅니다. */
window.__wsHostDoc = (json: string) => {
	try {
		const m = JSON.parse(json) as { version: number; text: string };
		docVersion = m.version;
		docText = m.text;
	} catch {
		return;
	}
	const head = docText.slice(0, Math.max(0, docText.indexOf('</head>')));
	if (head !== lastHead) {
		lastHead = head;
		void sendStyles();
		// 화면이 불러오는 JS 가 바뀌었으면 공통 JS 도 다시 읽습니다(Script 만 고친 경우는 그대로).
		if (lastScriptSrcs !== undefined && screenScriptSrcs(docText).join('\n') !== lastScriptSrcs) {
			void sendModules();
		}
	}
	void sendDocument().then(flushAck, flushAck);
};

let lastHead = '\u0000';

/** 웹뷰가 호스트로 보내는 메시지. 파일을 읽으면 되는 건 여기서 처리하고 나머진 플러그인으로 넘깁니다. */
/** 자바 쪽 창구가 아직 안 생겼을 수 있어 모아 두고 생기면 흘려보냅니다. */
const toJavaQueue: string[] = [];

function toJava(raw: string): void {
	if (window.__wsToHost) {
		while (toJavaQueue.length) { window.__wsToHost(toJavaQueue.shift()!); }
		window.__wsToHost(raw);
		return;
	}
	toJavaQueue.push(raw);
	if (toJavaQueue.length === 1) { drainLater(); }
}

function drainLater(): void {
	let tries = 0;
	const timer = setInterval(() => {
		if (window.__wsToHost) {
			clearInterval(timer);
			while (toJavaQueue.length) { window.__wsToHost(toJavaQueue.shift()!); }
		} else if (++tries > 100) {
			clearInterval(timer);
			toJavaQueue.length = 0;
		}
	}, 100);
}

function fromWebviewMessage(raw: string): void {
	let msg: ToExtension;
	try {
		msg = JSON.parse(raw) as ToExtension;
	} catch {
		toJava(raw);
		return;
	}
	switch (msg.type) {
		case 'ready':
			void boot();
			toJava(raw);
			return;
		case 'findImages':
			void sendImages();
			toJava(raw);
			return;
		case 'setCode':
			setCode(msg);
			return;
		case 'openFrame':
			void openFrame(msg.index);
			return;
		case 'openModule':
			openModule(msg);
			return;
		case 'openCss':
			openCss(msg.rules);
			return;
		case 'openAction':
		case 'navigate':
			toJava(raw);
			return;
		case 'openInBrowser':
			sendSnapshot(msg, true);
			return;
		case 'updateBrowserPreview':
			sendSnapshot(msg, false);
			return;
		case 'insertComponent':
			void insertFromPalette(msg);
			return;
		default:
			if (NODE_EDITS.has(msg.type)) {
				nodeEdit(msg as NodeEdit);
				return;
			}
			if (viewSetting(msg)) { return; }
			if (emptyIntelliSense(msg)) { return; }
			toJava(raw);
	}
}

let booting = false;

async function boot(): Promise<void> {
	cfg = window.__wsHost;
	if (!cfg || booting) { return; }
	booting = true;
	configureFs(cfg.fsUrl);
	configurePath(cfg.sep);
	configureCwd(cfg.cwd);
	// contextPathsOf 는 여기 넣는 함수를 되부르므로 이 안에서 쓰면 무한 재귀가 됩니다.
	useContextPaths(() => (cfg?.contextPath?.length ? cfg.contextPath : detected));
	if (cfg.webRoot) {
		detected = await detectContextPaths(cfg.webRoot).catch(() => []);
		if (cfg.installRoot) {
			engineRoot = await findEngineRoot(cfg.installRoot, cfg.webRoot, cfg.skinPath).catch(() => undefined);
		}
	}
	installTooltips();
	await loadViewState();
	await sendDefinitions();
	// 아직 화면 원문이 안 왔으면 보내지 않습니다(빈 문서를 보내면 캔버스가 한 번 비칩니다).
	if (docVersion >= 0) { await sendDocument(); }
	await Promise.all([sendStyles(), sendModules()]);
}

// 웹뷰가 부르는 창구를 호스트가 먼저 차지합니다(webview.js 보다 먼저 실행됩니다).
const queued: string[] = [];
let pump: ((s: string) => void) | undefined;

(window as unknown as { acquireVsCodeApi: () => unknown }).acquireVsCodeApi = () => ({
	postMessage: (m: unknown) => {
		const s = JSON.stringify(m);
		if (pump) { pump(s); } else { queued.push(s); }
	},
	getState: () => undefined,
	setState: () => undefined,
});

pump = fromWebviewMessage;
// 따로 된 팝업 창이 보낸 메시지: 이 웹뷰가 보낸 것처럼 처리한다(플러그인이 넘겨 준다)
(window as unknown as { __wsRelay: (raw: string) => void }).__wsRelay = raw => fromWebviewMessage(raw);
for (const q of queued.splice(0)) { pump(q); }

window.__wsHostReady = () => { void boot(); };
