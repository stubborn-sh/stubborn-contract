// Tests for reference-gen.mjs, run by `npm run docs:test` with a 100% coverage gate.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, writeFileSync, rmSync, readdirSync, readFileSync, existsSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { generate, writeOutputs, main, YAML_CONTRACT, TEST_FRAMEWORK, WARNING } from '../reference-gen.mjs';

const REPO = join(dirname(fileURLToPath(import.meta.url)), '..', '..', '..');

const doc = (text) => `\t/** ${text} */\n`;

const yamlContract = ({ topLevelDoc = true, lastPredefinedDoc = true, plainComment = false } = {}) => `package x;

/**
 * Contract.
 */
public class YamlContract {

${topLevelDoc ? doc('The name.') : ''}	public String name;

${plainComment ? '\t/* a plain comment is not a description */\n\tpublic String plain;\n' : ''}
	public static final String CONSTANT = "c";

	private String internal;

${doc('Request.')}	public Request request;

	public static class Request {

${doc('Method.')}		@FileKey
		public String method;

	}

	public static class Response {

${doc('Status.')}		public int status;

	}

	public static class Input {

${doc('Triggered by.')}		public String triggeredBy;

	}

	public static class OutputMessage {

${doc('Sent to.')}		public String sentTo;

	}

	public static class BodyStubMatcher {

${doc('Path, see {@code $.a} and {@link Other}.')}		public String path;

	}

	public enum StubMatcherType {

${doc('By regex.')}		by_regex

	}

	public enum TestMatcherType {

${doc('By type.')}		by_type,
${doc('By command.')}		by_command

	}

	public enum PredefinedRegex {

${doc('Number.')}		number,
${lastPredefinedDoc ? doc('Any non-blank string.') : ''}		non_blank;

		public Pattern toPattern() {
			return null;
		}

	}

}
`;

const testFramework = `package x;

public enum TestFramework {

${doc('JUnit 5.')}	JUNIT5(new JUnit5Definition()),
${doc('Custom.')}	CUSTOM(new CustomDefinition());

}
`;

function fixture({ yaml = yamlContract(), reference = {}, examples = {} } = {}) {
	const root = mkdtempSync(join(tmpdir(), 'reference-gen-'));
	const files = {
		[YAML_CONTRACT]: yaml,
		[TEST_FRAMEWORK]: testFramework,
		'docs/reference/page.md': '# Page\n',
		'docs/reference/_generated/.keep': '',
		'docs/examples/contract.yml': 'label: x\n',
		'docs/examples/readme.txt': 'messageFrom is not checked in a .txt file',
		'meta/src/main/java/m/M.java': `package m;
public class M implements SpringCloudContractMetadata {
	public String key() { return "m"; }
	public String description() { return "M."; }
}
`,
		...Object.fromEntries(Object.entries(reference).map(([k, v]) => [`docs/reference/${k}`, v])),
		...Object.fromEntries(Object.entries(examples).map(([k, v]) => [`docs/examples/${k}`, v])),
	};
	for (const [path, content] of Object.entries(files)) {
		mkdirSync(dirname(join(root, path)), { recursive: true });
		writeFileSync(join(root, path), content);
	}
	return root;
}

function withFixture(options, fn) {
	const root = fixture(options);
	try {
		return fn(root);
	}
	finally {
		rmSync(root, { recursive: true, force: true });
	}
}

// the table rows, without the header
const rows = (md) => md.split('\n').slice(md.split('\n').findIndex((l) => l.startsWith('|---')) + 1).filter((l) => l.startsWith('| `'));

test('generates the YAML, test framework and metadata tables', () => withFixture({}, (root) => {
	const { outputs, errors } = generate(root);
	assert.deepEqual(errors, []);
	assert.deepEqual(rows(outputs['yaml-top-level.md']), ['| `name` | The name. |', '| `request` | Request. |']);
	// an annotation between the Javadoc and the field (Request.method is a @FileKey) keeps the description
	assert.deepEqual(rows(outputs['yaml-request.md']), ['| `method` | Method. |']);
	assert.deepEqual(rows(outputs['yaml-response.md']), ['| `status` | Status. |']);
	assert.deepEqual(rows(outputs['yaml-input.md']), ['| `triggeredBy` | Triggered by. |']);
	assert.deepEqual(rows(outputs['yaml-output-message.md']), ['| `sentTo` | Sent to. |']);
	assert.deepEqual(rows(outputs['yaml-matcher-entry.md']), ['| `path` | Path, see `$.a` and `Other`. |']);
	assert.deepEqual(rows(outputs['yaml-stub-matcher-types.md']), ['| `by_regex` | By regex. |']);
	assert.deepEqual(rows(outputs['yaml-test-matcher-types.md']), ['| `by_type` | By type. |', '| `by_command` | By command. |']);
	// the last constant ends with `;` and is still listed
	assert.deepEqual(rows(outputs['yaml-predefined-regex.md']), ['| `number` | Number. |', '| `non_blank` | Any non-blank string. |']);
	assert.deepEqual(rows(outputs['test-frameworks.md']), ['| `JUNIT5` | JUnit 5. |', '| `CUSTOM` | Custom. |']);
	assert.ok(outputs['yaml-top-level.md'].startsWith(`${WARNING}| Field | Description |`));
	assert.ok(outputs['test-frameworks.md'].startsWith(`${WARNING}| Value | Description |`));
	assert.ok(outputs['metadata.md'].includes('### `m`'));
}));

test('fails on fields and enum constants without Javadoc', () => withFixture({
	yaml: yamlContract({ topLevelDoc: false, lastPredefinedDoc: false, plainComment: true }),
}, (root) => {
	const { outputs, errors } = generate(root);
	assert.equal(errors.length, 3);
	assert.deepEqual(rows(outputs['yaml-top-level.md']).slice(0, 2), ['| `name` | — |', '| `plain` | — |']);
	assert.match(errors[0], /field 'name' has no Javadoc/);
	assert.match(errors[1], /field 'plain' has no Javadoc/);
	assert.match(errors[2], /enum PredefinedRegex\.non_blank has no Javadoc/);
}));

test('fails on schema names that do not exist in reference docs and examples', () => withFixture({
	reference: { 'bad.md': 'Use `messageFrom` here.\n' },
	examples: { 'bad.yaml': 'predefinedRegex: uuid\n' },
}, (root) => {
	const { errors } = generate(root);
	assert.deepEqual(errors.filter((e) => /not a real schema name/.test(e)).sort(), [
		"docs/examples/bad.yaml uses 'predefinedRegex', which is not a real schema name.",
		"docs/reference/bad.md uses 'messageFrom', which is not a real schema name.",
	]);
}));

test('fails loudly on a missing or unbalanced class', () => {
	withFixture({ yaml: yamlContract().replace('public static class Request {', 'public static class Req {') }, (root) => {
		assert.throws(() => generate(root), /not found: class Request \{/);
	});
	withFixture({ yaml: 'public class YamlContract {\n\tpublic String name;\n' }, (root) => {
		assert.throws(() => generate(root), /unbalanced: class YamlContract \{/);
	});
});

test('writes the partials and deletes metadata partials nothing generates any more', () => {
	const out = mkdtempSync(join(tmpdir(), 'reference-gen-out-'));
	try {
		writeFileSync(join(out, 'metadata-removed.md'), 'stale');
		writeFileSync(join(out, 'metadata-kept.md'), 'old');
		writeFileSync(join(out, 'hand-written.md'), 'not generated');
		writeOutputs(out, { 'metadata-kept.md': 'new', 'metadata.md': 'all' });
		assert.deepEqual(readdirSync(out).sort(), ['hand-written.md', 'metadata-kept.md', 'metadata.md']);
		assert.equal(readFileSync(join(out, 'metadata-kept.md'), 'utf8'), 'new');
		// creates the directory when it does not exist yet
		writeOutputs(join(out, 'nested', 'dir'), { 'a.md': 'a' });
		assert.ok(existsSync(join(out, 'nested', 'dir', 'a.md')));
	}
	finally {
		rmSync(out, { recursive: true, force: true });
	}
});

function recorder() {
	const lines = { log: [], error: [] };
	return { lines, log: (m) => lines.log.push(m), error: (m) => lines.error.push(m) };
}

test('main writes the partials and exits with 0', () => withFixture({}, (root) => {
	const log = recorder();
	assert.equal(main(root, log), 0);
	assert.deepEqual(log.lines.error, []);
	assert.match(log.lines.log[0], /^\[reference-gen\] wrote \d+ reference partials from the Java source\.$/);
	assert.ok(existsSync(join(root, 'docs/reference/_generated/metadata-m.md')));
}));

test('main reports every error, writes nothing and exits with 2', () => withFixture({
	reference: { 'bad.md': 'urlPattern\n' },
}, (root) => {
	const log = recorder();
	assert.equal(main(root, log), 2);
	assert.deepEqual(log.lines.error, [
		"[reference-gen] docs/reference/bad.md uses 'urlPattern', which is not a real schema name.",
		'[reference-gen] FAILED.',
	]);
	assert.ok(!existsSync(join(root, 'docs/reference/_generated/metadata.md')));
}));

test('the committed partials are what the generator produces for this repository', () => {
	const { outputs, errors } = generate(REPO);
	assert.deepEqual(errors, []);
	for (const [file, content] of Object.entries(outputs)) {
		assert.equal(readFileSync(join(REPO, 'docs/reference/_generated', file), 'utf8'), content, file);
	}
});
