// encoding.ts 의 전역 Buffer. 실제 값은 esbuild inject(shim/globals.ts)로 들어갑니다.
declare const Buffer: { from(bytes: Uint8Array): { toString(encoding?: string): string } };
