// 셰임 + CSS 파이프라인 검증용. 플러그인에는 들어가지 않습니다.
import { configureFs } from '../shim/fs';
import { configurePath, configureCwd } from '../shim/path';
import { stylesheetFiles, scopeCss } from '../../project/styles';
import { useContextPaths } from '../../project/paths';
import { loadComponents } from '../../project/components';
import type { CssRuleSource } from '../../core/protocol';
import { readFile } from '../shim/fs';

interface Args { fsUrl: string; resBase: string; sep: string; webRoot: string; screenFile: string; screenText: string; definitionFile?: string }

export async function probe(a: Args) {
	configureFs(a.fsUrl);
	configurePath(a.sep);
	configureCwd(a.webRoot);
	useContextPaths(() => []);
	const toUri = (p: string) => a.resBase + encodeURIComponent(p);
	const files = await stylesheetFiles(a.webRoot, a.screenFile, a.screenText);
	const css: string[] = [], rules: CssRuleSource[] = [], imports: string[] = [], errors: string[] = [];
	for (const { file, root } of files) {
		const text = await readFile(file, 'utf8');
		css.push(scopeCss(text, file, root, toUri, imports, errors, rules));
	}
	let defs = 0;
	if (a.definitionFile) { defs = (await loadComponents(a.definitionFile)).length; }
	return { files: files.map(f => f.file), css, rules, imports, errors, defs };
}
