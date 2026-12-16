/** node:buffer 대체. encoding.ts 가 쓰는 isUtf8 과 latin1 변환만 채웁니다. */

/** 바이트열이 올바른 UTF-8 인지. node 의 isUtf8 과 같은 판정입니다. */
export function isUtf8(bytes: Uint8Array): boolean {
	let i = 0;
	const n = bytes.length;
	while (i < n) {
		const b = bytes[i];
		if (b <= 0x7f) { i++; continue; }
		let need: number, min: number, cp: number;
		if (b >= 0xc2 && b <= 0xdf) { need = 1; min = 0x80; cp = b & 0x1f; }
		else if (b >= 0xe0 && b <= 0xef) { need = 2; min = 0x800; cp = b & 0x0f; }
		else if (b >= 0xf0 && b <= 0xf4) { need = 3; min = 0x10000; cp = b & 0x07; }
		else { return false; }
		if (i + need >= n) { return false; }
		for (let k = 1; k <= need; k++) {
			const c = bytes[i + k];
			if (c === undefined || (c & 0xc0) !== 0x80) { return false; }
			cp = (cp << 6) | (c & 0x3f);
		}
		if (cp < min || cp > 0x10ffff || (cp >= 0xd800 && cp <= 0xdfff)) { return false; }
		i += need + 1;
	}
	return true;
}

const latin1 = new TextDecoder('latin1');

class BufferLike {
	constructor(private readonly bytes: Uint8Array) {}
	toString(encoding?: string): string {
		if (encoding === 'latin1' || encoding === 'binary') { return latin1.decode(this.bytes); }
		return new TextDecoder('utf-8').decode(this.bytes);
	}
}

export const Buffer = {
	from(bytes: Uint8Array): BufferLike {
		return new BufferLike(bytes);
	},
};

export default { isUtf8, Buffer };
