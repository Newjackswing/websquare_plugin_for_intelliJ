import * as esbuild from 'esbuild';
const shim = (p) => new URL(p, import.meta.url).pathname;
await esbuild.build({
	entryPoints: ['src/hostjs/__test/styles.probe.ts'],
	outfile: 'dist-host/probe.mjs',
	bundle: true, format: 'esm', platform: 'browser', target: 'es2022',
	inject: [shim('src/hostjs/shim/globals.ts')],
	alias: {
		'node:path': shim('src/hostjs/shim/path.ts'),
		'node:fs/promises': shim('src/hostjs/shim/fs.ts'),
		'node:fs': shim('src/hostjs/shim/fs.ts'),
		'node:buffer': shim('src/hostjs/shim/buffer.ts'),
	},
	define: { 'process.env.NODE_ENV': '"production"' },
	logLevel: 'warning',
});
console.log('probe built');
