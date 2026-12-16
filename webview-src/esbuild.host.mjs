// IntelliJ 플러그인용 호스트 번들: src/project + src/core 를 그대로 쓰고
// node 내장 모듈만 브라우저 셰임으로 바꿉니다.
import * as esbuild from 'esbuild';

const shim = (p) => new URL(p, import.meta.url).pathname;

const result = await esbuild.build({
	entryPoints: ['src/hostjs/host.ts'],
	outfile: 'dist-host/host.js',
	bundle: true,
	format: 'iife',
	platform: 'browser',
	target: 'es2022',
	minify: true,
	sourcemap: false,
	legalComments: 'none',
	metafile: true,
	inject: [shim('src/hostjs/shim/globals.ts')],
	alias: {
		'node:path': shim('src/hostjs/shim/path.ts'),
		'node:fs/promises': shim('src/hostjs/shim/fs.ts'),
		'node:fs': shim('src/hostjs/shim/fs.ts'),
		'node:buffer': shim('src/hostjs/shim/buffer.ts'),
	},
	define: { 'process.env.NODE_ENV': '"production"' },
	logLevel: 'info',
});

const out = Object.entries(result.metafile.outputs)[0];
console.log(`\n${out[0]}  ${(out[1].bytes / 1024).toFixed(1)} KB`);
const inputs = Object.entries(result.metafile.outputs['dist-host/host.js'].inputs)
	.sort((a, b) => b[1].bytesInOutput - a[1].bytesInOutput).slice(0, 12);
for (const [f, i] of inputs) console.log(`  ${(i.bytesInOutput / 1024).toFixed(1).padStart(7)} KB  ${f}`);
