// Generates the contract `metadata` reference from the Java source, as part of reference-gen.mjs.
//
// DISCOVERY IS AUTOMATIC: every production class (`src/main/java`) that implements
// `SpringCloudContractMetadata` is a documented metadata entry. Nothing is registered here, so a
// new metadata class shows up in the docs as soon as it exists.
//
// For each entry:
//   - the metadata key is what `key()` returns (a string literal or a `static final String`),
//   - the description is what `description()` returns (it must be a string literal, or literals
//     joined with `+`, so the docs and the runtime text are the same),
//   - the rows are the instance fields, walked recursively through nested classes, other source
//     classes of the project and enums. A field's description is its Javadoc; a field without
//     Javadoc FAILS the generation. An enum lists its YAML values: the constant names, or the
//     string a constant is declared with (`HTTP_1_1("http/1.1")`), which is what its
//     `fromString` binds. A type from a library is shown by its fully qualified name.
import { readFileSync, readdirSync } from 'node:fs';
import { join, relative } from 'node:path';

const SKIP_DIRS = new Set(['node_modules', 'target', '.git', 'docs', 'build', '.idea']);

// --- source tree -----------------------------------------------------------------------------

function javaSources(root) {
	const out = [];
	const walk = (dir) => {
		for (const e of readdirSync(dir, { withFileTypes: true })) {
			if (e.isDirectory()) {
				if (!SKIP_DIRS.has(e.name)) walk(join(dir, e.name));
			}
			else if (e.name.endsWith('.java') && join(dir, e.name).includes(join('src', 'main', 'java'))) {
				out.push(join(dir, e.name));
			}
		}
	};
	walk(root);
	return out.sort();
}

// The source with comments and string/char literal contents blanked out (same line structure),
// so braces, semicolons and keywords are only matched in code.
function codeOnly(text) {
	let out = '';
	let i = 0;
	while (i < text.length) {
		const c = text[i], n = text[i + 1];
		if (c === '/' && n === '*') {
			const end = text.indexOf('*/', i + 2);
			const stop = end < 0 ? text.length : end + 2;
			out += text.slice(i, stop).replace(/[^\n]/g, ' ');
			i = stop;
		}
		else if (c === '/' && n === '/') {
			const end = text.indexOf('\n', i);
			const stop = end < 0 ? text.length : end;
			out += ' '.repeat(stop - i);
			i = stop;
		}
		else if (c === '"' && text.startsWith('"""', i)) {
			const end = text.indexOf('"""', i + 3);
			const stop = end < 0 ? text.length : end + 3;
			out += '"' + text.slice(i + 1, stop - 1).replace(/[^\n]/g, ' ') + '"';
			i = stop;
		}
		else if (c === '"' || c === "'") {
			let j = i + 1;
			while (j < text.length && text[j] !== c && text[j] !== '\n') j += (text[j] === '\\') ? 2 : 1;
			out += c + ' '.repeat(Math.max(j - i - 1, 0)) + (text[j] === c ? c : '');
			i = text[j] === c ? j + 1 : j;
		}
		else {
			out += c;
			i++;
		}
	}
	return out;
}

class SourceFile {

	constructor(path, root) {
		this.path = path;
		this.rel = relative(root, path);
		this.text = readFileSync(path, 'utf8');
		this.lines = this.text.split('\n');
		this.code = codeOnly(this.text).split('\n');
		this.pkg = (this.text.match(/^\s*package\s+([\w.]+)\s*;/m) || [])[1] || '';
		this.imports = new Map();
		for (const m of this.text.matchAll(/^\s*import\s+([\w.]+)\.(\w+)\s*;/gm)) this.imports.set(m[2], `${m[1]}.${m[2]}`);
		this.topLevel = (this.code.join('\n').match(/^(?:@[\w.]+(?:\([^)]*\))?\s+)*(?:public\s+)?(?:final\s+|abstract\s+)*(?:class|enum|interface|record)\s+(\w+)/m) || [])[1];
	}

	// Line range [start, end] of the type declared by the given chain of names (outermost
	// first): the first name at the top level of the file, each next one directly inside the
	// previous. The range starts at the declaration line and ends at its closing brace.
	body(chain) {
		let range = null;
		for (const name of chain) {
			const found = range ? this.declaration(name, range[0], range[1], 1) : this.declaration(name, 0, this.code.length - 1, 0);
			if (!found) return null;
			range = found.range;
		}
		return range;
	}

	// Finds `class|enum Name` declared at brace depth `level`, counted from line `s`, within
	// [s, e]; returns its kind and line range.
	declaration(name, s, e, level) {
		const re = new RegExp(`\\b(class|enum|record|interface)\\s+${name}\\b`);
		let d = 0;
		for (let i = s; i <= e; i++) {
			const line = this.code[i];
			if (d === level && re.test(line)) {
				const kind = line.match(re)[1];
				let dd = d, opened = false;
				for (let k = i; k <= e; k++) {
					for (const ch of this.code[k]) {
						if (ch === '{') { dd++; opened = true; }
						else if (ch === '}') {
							dd--;
							if (opened && dd === level) return { kind, range: [i, k] };
						}
					}
				}
				return null;
			}
			for (const ch of line) {
				if (ch === '{') d++;
				else if (ch === '}') d--;
			}
		}
		return null;
	}

	kindOf(chain) {
		if (chain.length === 1) {
			const found = this.declaration(chain[0], 0, this.code.length - 1, 0);
			return found ? found.kind : null;
		}
		const outer = this.body(chain.slice(0, -1));
		if (!outer) return null;
		const found = this.declaration(chain[chain.length - 1], outer[0], outer[1], 1);
		return found ? found.kind : null;
	}

	// Lines (indices) directly inside the body of the declaration spanning `range`.
	*memberLines(range) {
		const [s, e] = range;
		let d = 0;
		for (let i = s; i <= e; i++) {
			const atStart = d;
			for (const ch of this.code[i]) {
				if (ch === '{') d++;
				else if (ch === '}') d--;
			}
			if (atStart === 1) yield i;
		}
	}

	// The Javadoc right above line `i` (annotations in between are skipped), as markdown.
	docBefore(i) {
		let j = i - 1;
		while (j >= 0 && (this.lines[j].trim() === '' || this.lines[j].trim().startsWith('@'))) j--;
		if (j < 0 || !this.lines[j].trim().endsWith('*/')) return null;
		// the comment ending on line j has to be a Javadoc, not a plain block comment
		let k = j;
		while (!this.lines[k].includes('/*')) k--;
		if (!this.lines[k].includes('/**')) return null;
		let text = this.lines.slice(k, j + 1).join('\n').replace(/\/\*\*/, '').replace(/\*\//, '');
		text = text.split('\n').map((l) => l.replace(/^\s*\*\s?/, '').trim()).join(' ');
		text = text.replace(/<\/?p>/g, ' ').replace(/@since\s+\S+/g, '').replace(/@author\s+.*$/g, '');
		text = text.replace(/\{@code\s+([^}]+)\}/g, '`$1`').replace(/\{@link(?:plain)?\s+([^}\s]+)(?:\s+([^}]+))?\}/g,
			(_, target, label) => `\`${label || target.replace(/^#/, '').replace('#', '.')}\``);
		return text.replace(/\|/g, '\\|').replace(/\s+/g, ' ').trim();
	}

	// The expression the no-argument method `method()` returns, as raw source text, or null
	// if the method is missing or its body has no `return`. Searched in the comment- and
	// string-blanked source (same offsets as the raw text), within the method body only.
	returnOf(method) {
		const code = this.code.join('\n');
		const header = code.match(new RegExp(`\\b${method}\\s*\\(\\s*\\)\\s*\\{`));
		if (!header) return null;
		const open = header.index + header[0].length;
		let depth = 1, close = open;
		while (close < code.length && depth > 0) {
			if (code[close] === '{') depth++;
			else if (code[close] === '}') depth--;
			close++;
		}
		const ret = code.slice(open, close).match(/\breturn\b([^;]*);/);
		return ret ? this.text.slice(open + ret.index + 6, open + ret.index + 6 + ret[1].length).trim() : null;
	}

	stringConstant(name) {
		const m = this.text.match(new RegExp(`static\\s+final\\s+String\\s+${name}\\s*=\\s*"((?:[^"\\\\]|\\\\.)*)"\\s*;`));
		return m ? unescape(m[1]) : null;
	}

}

const unescape = (s) => s.replace(/\\n/g, '\n').replace(/\\t/g, '\t').replace(/\\"/g, '"').replace(/\\\\/g, '\\');

// `"a" + "b"` -> `ab`; null if the expression is anything but string literals joined with `+`.
function literalConcat(expr) {
	const parts = expr.split(/\s*\+\s*(?=")/);
	let out = '';
	for (const part of parts) {
		const m = part.trim().match(/^"((?:[^"\\]|\\.)*)"$/);
		if (!m) return null;
		out += unescape(m[1]);
	}
	return out;
}

// --- types -----------------------------------------------------------------------------------

const SCALARS = new Map([
	['String', 'string'], ['CharSequence', 'string'], ['char', 'string'], ['Character', 'string'],
	['boolean', 'boolean'], ['Boolean', 'boolean'],
	['int', 'number'], ['Integer', 'number'], ['long', 'number'], ['Long', 'number'],
	['short', 'number'], ['Short', 'number'], ['double', 'number'], ['Double', 'number'],
	['float', 'number'], ['Float', 'number'], ['BigDecimal', 'number'], ['BigInteger', 'number'],
	['Object', 'any'], ['Map', 'map'], ['HashMap', 'map'], ['LinkedHashMap', 'map'],
]);
const COLLECTIONS = new Set(['List', 'Set', 'Collection', 'ArrayList', 'LinkedList', 'HashSet', 'LinkedHashSet']);

class Index {

	constructor(root) {
		this.root = root;
		this.files = javaSources(root).map((p) => new SourceFile(p, root));
		this.byFqn = new Map();
		for (const f of this.files) if (f.topLevel) this.byFqn.set(`${f.pkg}.${f.topLevel}`, f);
	}

	// Resolves a (possibly dotted) type name seen in `file` inside the type `chain` to
	// `{ file, chain }` of a project source type, or `{ external: fqn }`.
	resolve(name, file, chain) {
		const [first, ...rest] = name.split('.');
		// nested in an enclosing type (innermost first), e.g. `ConnectToBroker`
		for (let n = chain.length; n >= 0; n--) {
			const candidate = [...chain.slice(0, n), first, ...rest];
			if (file.kindOf(candidate)) return { file, chain: candidate };
		}
		const fqn = file.imports.get(first) || (/^[a-z]/.test(first) ? name : `${file.pkg}.${first}`);
		const target = this.byFqn.get(fqn);
		if (target) {
			const candidate = [target.topLevel, ...rest];
			if (target.kindOf(candidate)) return { file: target, chain: candidate };
		}
		return { external: file.imports.has(first) ? [file.imports.get(first), ...rest].join('.') : name };
	}

}

// Instance fields declared directly in the type: [{ name, type, line }].
function instanceFields(file, chain) {
	const out = [];
	for (const i of file.memberLines(file.body(chain))) {
		let decl = file.code[i];
		if (/\bstatic\b/.test(decl) || /^\s*@/.test(decl)) continue;
		decl = decl.replace(/@\w+(?:\.\w+)*(?:\([^)]*\))?\s*/g, '');
		const m = decl.match(/^\s*(?:(?:private|public|protected|final|transient|volatile)\s+)*([\w.]+(?:<[^=;()]*>)?(?:\[\])?)\s+(\w+)\s*(?:=[^=]|;)/);
		if (!m) continue;
		out.push({ type: m[1], name: m[2], line: i });
	}
	return out;
}

// YAML values of an enum: the declared string for `NAME("value")`, otherwise the name.
function enumValues(file, chain) {
	const out = [];
	for (const i of file.memberLines(file.body(chain))) {
		const code = file.code[i];
		const m = code.match(/^\s*([A-Za-z_]\w*)\s*(\(|,|;|$)/);
		if (m) {
			const raw = file.lines[i].match(/^\s*\w+\s*\(\s*"((?:[^"\\]|\\.)*)"\s*\)/);
			out.push(raw ? unescape(raw[1]) : m[1]);
		}
		if (code.includes(';')) break;
	}
	return out;
}

// --- rendering -------------------------------------------------------------------------------

export function metadataOutputs(root, fail, warning) {
	const index = new Index(root);
	const entries = [];
	for (const file of index.files) {
		const decl = file.text.match(/\bclass\s+(\w+)[^{]*\bimplements\b[^{]*\bSpringCloudContractMetadata\b/);
		if (!decl || decl[1] !== file.topLevel) continue;
		const where = file.rel;
		const keyExpr = file.returnOf('key');
		const key = keyExpr && (literalConcat(keyExpr) ?? (/^\w+$/.test(keyExpr) ? file.stringConstant(keyExpr) : null));
		if (!key) { fail(`${where}: key() must return a string literal or a static final String constant.`); continue; }
		const descExpr = file.returnOf('description');
		const description = descExpr && literalConcat(descExpr);
		if (!description) {
			fail(`${where}: description() must return a string literal (or literals joined with +) — it is the docs text of the '${key}' metadata.`);
			continue;
		}
		if (!file.body([file.topLevel])) {
			fail(`${where}: cannot find the end of class ${file.topLevel} (unbalanced braces).`);
			continue;
		}
		const rows = [];
		const visit = (f, chain, prefix, seen) => {
			const id = `${f.rel}#${chain.join('.')}`;
			if (seen.has(id)) return;
			const fields = instanceFields(f, chain);
			for (const field of fields) {
				const path = prefix ? `${prefix}.${field.name}` : field.name;
				const doc = f.docBefore(field.line);
				if (!doc) fail(`${f.rel}: field '${chain.join('.')}.${field.name}' (metadata '${key}.${path}') has no Javadoc — add one (it is the single source of its docs).`);
				const { label, expand } = describeType(field.type, f, chain);
				rows.push([path, label, doc ?? '—']);
				if (expand) visit(expand.file, expand.chain, path, new Set([...seen, id]));
			}
		};
		const describeType = (type, f, chain) => {
			const generic = type.match(/^([\w.]+)<(.+)>$/);
			const base = generic ? generic[1] : type.replace(/\[\]$/, '');
			if (COLLECTIONS.has(base) || type.endsWith('[]')) {
				const item = generic ? generic[2].trim() : base;
				const inner = describeType(item, f, chain);
				return { label: `list of ${inner.label}`, expand: inner.expand };
			}
			if (SCALARS.has(base)) return { label: SCALARS.get(base) };
			const resolved = index.resolve(base, f, chain);
			if (resolved.external) return { label: `\`${resolved.external}\`` };
			const kind = resolved.file.kindOf(resolved.chain);
			if (kind === 'enum') {
				return { label: `one of ${enumValues(resolved.file, resolved.chain).map((v) => `\`${v}\``).join(', ')}` };
			}
			return { label: 'object', expand: resolved };
		};
		visit(file, [file.topLevel], '', new Set());
		entries.push({ key, description, rows, source: file.rel });
	}
	entries.sort((a, b) => a.key.localeCompare(b.key));
	const dupes = entries.filter((e, i) => entries.findIndex((o) => o.key === e.key) !== i);
	for (const d of dupes) fail(`metadata key '${d.key}' is declared by more than one class (${d.source}).`);

	const table = (rows) => `| Entry | Type | Description |\n|---|---|---|\n${rows.map(([p, t, d]) => `| \`${p}\` | ${t} | ${d} |`).join('\n')}\n`;
	const outputs = {};
	let all = warning;
	for (const e of entries) {
		const body = e.rows.length ? table(e.rows) : '_No entries._\n';
		outputs[`metadata-${e.key}.md`] = `${warning}${body}`;
		all += `\n### \`${e.key}\`\n\n${e.description.replace(/\n\s*\n/g, ' ').replace(/\s+/g, ' ').trim()}\n\n${body}`;
	}
	outputs['metadata.md'] = all;
	return outputs;
}
