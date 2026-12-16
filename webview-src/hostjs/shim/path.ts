/**
 * node:path 대체. 번들이 브라우저(JCEF)에서 돌아가므로 직접 구현합니다.
 * 호스트가 알려 준 구분자에 따라 win32 / posix 규칙을 씁니다.
 */
let win = typeof navigator !== 'undefined' && /Win/i.test(navigator.platform || '');

export function configurePath(separator: string): void {
	win = separator === '\\';
}

export const sep: string = win ? '\\' : '/';

const SPLIT = /[\\/]+/;

const isDrive = (s: string) => /^[a-zA-Z]:$/.test(s);

export function isAbsolute(p: string): boolean {
	if (!p) { return false; }
	if (win) { return /^[a-zA-Z]:[\\/]/.test(p) || /^[\\/]{2}/.test(p) || /^[\\/]/.test(p); }
	return p.startsWith('/');
}

/** 앞쪽 루트 표기와 나머지 조각으로 가릅니다. */
function split(p: string): { root: string; parts: string[] } {
	if (win) {
		const unc = /^[\\/]{2}([^\\/]+)[\\/]+([^\\/]+)/.exec(p);
		if (unc) {
			return { root: `\\\\${unc[1]}\\${unc[2]}\\`, parts: p.slice(unc[0].length).split(SPLIT).filter(Boolean) };
		}
		const drive = /^([a-zA-Z]:)([\\/]?)/.exec(p);
		if (drive) {
			return { root: drive[1] + (drive[2] ? '\\' : ''), parts: p.slice(drive[0].length).split(SPLIT).filter(Boolean) };
		}
		if (/^[\\/]/.test(p)) {
			return { root: '\\', parts: p.split(SPLIT).filter(Boolean) };
		}
		return { root: '', parts: p.split(SPLIT).filter(Boolean) };
	}
	if (p.startsWith('/')) {
		return { root: '/', parts: p.split(SPLIT).filter(Boolean) };
	}
	return { root: '', parts: p.split(SPLIT).filter(Boolean) };
}

function clean(parts: string[], absolute: boolean): string[] {
	const out: string[] = [];
	for (const part of parts) {
		if (part === '.') { continue; }
		if (part === '..') {
			if (out.length && out[out.length - 1] !== '..') { out.pop(); } else if (!absolute) { out.push('..'); }
			continue;
		}
		out.push(part);
	}
	return out;
}

function build(root: string, parts: string[]): string {
	const s = win ? '\\' : '/';
	if (root) {
		const head = root.endsWith(s) || root.endsWith('/') ? root : root + s;
		return parts.length ? head + parts.join(s) : head;
	}
	return parts.length ? parts.join(s) : '.';
}

export function normalize(p: string): string {
	if (!p) { return '.'; }
	const { root, parts } = split(p);
	return build(root, clean(parts, Boolean(root)));
}

export function join(...segments: string[]): string {
	const kept = segments.filter(s => s !== undefined && s !== null && s !== '');
	if (!kept.length) { return '.'; }
	return normalize(kept.join(win ? '\\' : '/'));
}

/** 호스트가 알려 준 작업 폴더. 상대 경로 resolve 에 씁니다. */
let cwd = win ? 'C:\\' : '/';

export function configureCwd(dir: string): void {
	cwd = dir;
}

export function resolve(...segments: string[]): string {
	let out = '';
	for (let i = segments.length - 1; i >= 0; i--) {
		const s = segments[i];
		if (!s) { continue; }
		out = out ? s + (win ? '\\' : '/') + out : s;
		if (isAbsolute(s)) { break; }
	}
	if (!isAbsolute(out)) {
		out = cwd + (win ? '\\' : '/') + out;
	}
	return normalize(out);
}

export function dirname(p: string): string {
	const { root, parts } = split(p);
	if (!parts.length) { return root || '.'; }
	const head = parts.slice(0, -1);
	if (!head.length) { return root || '.'; }
	return build(root, head);
}

export function basename(p: string, ext?: string): string {
	const { parts } = split(p);
	let name = parts.length ? parts[parts.length - 1] : '';
	if (isDrive(name)) { name = ''; }
	if (ext && name.endsWith(ext) && name !== ext) { name = name.slice(0, -ext.length); }
	return name;
}

export function extname(p: string): string {
	const name = basename(p);
	const i = name.lastIndexOf('.');
	return i <= 0 ? '' : name.slice(i);
}

export function relative(from: string, to: string): string {
	const a = split(resolve(from));
	const b = split(resolve(to));
	const same = win ? a.root.toLowerCase() === b.root.toLowerCase() : a.root === b.root;
	if (!same) { return build(b.root, clean(b.parts, true)); }
	const ap = clean(a.parts, true);
	const bp = clean(b.parts, true);
	const eq = (x: string, y: string) => (win ? x.toLowerCase() === y.toLowerCase() : x === y);
	let i = 0;
	while (i < ap.length && i < bp.length && eq(ap[i], bp[i])) { i++; }
	const up = new Array(ap.length - i).fill('..');
	const parts = [...up, ...bp.slice(i)];
	return parts.length ? parts.join(win ? '\\' : '/') : '';
}

export const posix = { sep: '/', join: (...s: string[]) => s.filter(Boolean).join('/') };

export default { sep, isAbsolute, normalize, join, resolve, dirname, basename, extname, relative, posix };
