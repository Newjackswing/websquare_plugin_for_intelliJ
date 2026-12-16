/**
 * node:fs/promises 대체. 파일은 JCEF 안에서 직접 못 읽으니
 * 플러그인이 띄운 로컬 HTTP 서버(/fs)에 물어봅니다.
 */

interface RpcStat {
	file: boolean;
	dir: boolean;
	mtimeMs: number;
	size: number;
}

let endpoint = '';

export function configureFs(fsUrl: string): void {
	endpoint = fsUrl;
}

async function rpc<T>(op: string, body: Record<string, unknown>): Promise<T> {
	if (!endpoint) { throw new Error('파일 서버 주소가 설정되지 않았습니다.'); }
	const res = await fetch(endpoint, {
		method: 'POST',
		headers: { 'Content-Type': 'application/json' },
		body: JSON.stringify({ op, ...body }),
	});
	if (!res.ok) { throw new Error(`fs ${op} ${res.status}`); }
	const json = await res.json() as { ok: boolean; error?: string; result?: T };
	if (!json.ok) {
		const e = new Error(json.error || `fs ${op} 실패`) as Error & { code?: string };
		e.code = 'ENOENT';
		throw e;
	}
	return json.result as T;
}

export class Dirent {
	constructor(readonly name: string, private readonly d: boolean, private readonly f: boolean) {}
	isDirectory(): boolean { return this.d; }
	isFile(): boolean { return this.f; }
	isSymbolicLink(): boolean { return false; }
}

export class Stats {
	constructor(private readonly s: RpcStat) {}
	get mtimeMs(): number { return this.s.mtimeMs; }
	get size(): number { return this.s.size; }
	isFile(): boolean { return this.s.file; }
	isDirectory(): boolean { return this.s.dir; }
}

export async function stat(p: string): Promise<Stats> {
	return new Stats(await rpc<RpcStat>('stat', { path: p }));
}

export async function access(p: string): Promise<void> {
	await rpc<unknown>('access', { path: p });
}

/** utf8 을 주면 글자, 안 주면 바이트(Uint8Array). 인코딩 추정은 호스트가 합니다. */
export function readFile(p: string, encoding: string): Promise<string>;
export function readFile(p: string): Promise<Uint8Array>;
export async function readFile(p: string, encoding?: string): Promise<string | Uint8Array> {
	if (encoding) {
		const r = await rpc<{ text: string }>('readText', { path: p });
		return r.text;
	}
	const r = await rpc<{ base64: string }>('readBytes', { path: p });
	const bin = atob(r.base64);
	const out = new Uint8Array(bin.length);
	for (let i = 0; i < bin.length; i++) { out[i] = bin.charCodeAt(i); }
	return out;
}

export function readdir(p: string, options: { withFileTypes: true }): Promise<Dirent[]>;
export function readdir(p: string, options?: { withFileTypes?: false }): Promise<string[]>;
export async function readdir(
	p: string,
	options?: { withFileTypes?: boolean },
): Promise<string[] | Dirent[]> {
	const r = await rpc<{ entries: { name: string; dir: boolean; file: boolean }[] }>('readdir', { path: p });
	if (options?.withFileTypes) {
		return r.entries.map(e => new Dirent(e.name, e.dir, e.file));
	}
	return r.entries.map(e => e.name);
}

export default { stat, access, readFile, readdir };
