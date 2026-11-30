// Tests for metadata-reference.mjs, run by `npm run docs:test` with a 100% coverage gate.
// Each test builds a small Java source tree in a temporary directory and checks the tables
// generated from it.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, writeFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, dirname } from 'node:path';
import { metadataOutputs } from '../metadata-reference.mjs';

const W = '<!-- warning -->\n';

function tree(files) {
	const root = mkdtempSync(join(tmpdir(), 'metadata-reference-'));
	for (const [path, content] of Object.entries(files)) {
		mkdirSync(dirname(join(root, path)), { recursive: true });
		writeFileSync(join(root, path), content);
	}
	return root;
}

function generate(files) {
	const root = tree(files);
	const errors = [];
	try {
		return { outputs: metadataOutputs(root, (e) => errors.push(e), W), errors };
	}
	finally {
		rmSync(root, { recursive: true, force: true });
	}
}

const MAIN = 'mod/src/main/java/com/example';

// A metadata class with the given key expression, description expression and body.
const metadataClass = (name, { key = 'return METADATA_KEY;', description = 'return "Things.";', body = '', pkg = 'com.example', imports = '' } = {}) => `package ${pkg};

${imports}

/**
 * ${name}.
 */
public class ${name} implements Other, SpringCloudContractMetadata {

	public static final String METADATA_KEY = "${name.toLowerCase()}";
${body}
	@Override
	public String key() {
		${key}
	}

	@Override
	public String description() {
		${description}
	}

}
`;

test('documents every entry of a discovered metadata class', () => {
	const { outputs, errors } = generate({
		[`${MAIN}/ThingMetadata.java`]: metadataClass('ThingMetadata', {
			imports: 'import com.example.shared.Shared;\nimport org.library.External;\nimport java.util.List;',
			description: 'return "First line.\\n\\n"\n\t\t\t+ "Second | line.";',
			body: `
	/**
	 * A {@code name}, see {@link Shared#other} and {@link Shared the shared type}.
	 * <p>
	 * More text.
	 * @since 1.0
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private @Nullable String name = "a { brace ; in a string";

	/** Whether it is on. */
	private boolean enabled;

	/** A count. */
	private int count = 'c';

	/** Settings. */
	private Settings settings = new Settings();

	/** Shared type from another file of the project. */
	private Shared shared;

	/** Nested type of another class. */
	private Shared.Inner inner;

	/** Library type. */
	private External external;

	/** Fully qualified library type. */
	private java.time.Duration timeout;

	/** Missing nested type of a project class. */
	private Shared.Missing missing;

	/** Items. */
	private List<Settings> items;

	/** Names. */
	private String[] names;

	/** Settings array. */
	private Settings[] settingsArray;

	/** Free-form. */
	private Map<String, Object> extra;

	/** Anything. */
	private Object value;

	/** Mode. */
	private Mode mode;

	/** Protocol. */
	private Protocol protocol;

	/** Tree. */
	private Node node;

	public String getName() {
		String local = "x";
		return this.name;
	}

	/**
	 * Settings.
	 */
	public static class Settings {

		/** Level. */
		private Integer level;

	}

	/**
	 * Mode.
	 */
	public enum Mode {

		/** Fast. */
		FAST,
		/** Slow. */
		SLOW;

		public static Mode fromString(String value) {
			return FAST;
		}

	}

	/**
	 * Protocol.
	 */
	public enum Protocol {

		/** One. */
		ONE("one/1"),
		/** Two. */
		TWO("two\\"2");

		private final String value;

		Protocol(String value) {
			this.value = value;
		}

	}

	/**
	 * Node.
	 */
	public static class Node {

		/** Next node. */
		private Node next;

	}
`,
		}),
		[`${MAIN}/shared/Shared.java`]: `package com.example.shared;

/** Shared. */
public final class Shared {

	/** Text. */
	public String text;

	/** Inner. */
	public static class Inner {

		/** Flag. */
		public Boolean flag;

	}

}
`,
	});
	assert.deepEqual(errors, []);
	const kafka = outputs['metadata-thingmetadata.md'];
	assert.ok(kafka.startsWith(W));
	const rows = kafka.split('\n').filter((l) => l.startsWith('| `'));
	assert.deepEqual(rows, [
		'| `name` | string | A `name`, see `Shared.other` and `the shared type`. More text. |',
		'| `enabled` | boolean | Whether it is on. |',
		'| `count` | number | A count. |',
		'| `settings` | object | Settings. |',
		'| `settings.level` | number | Level. |',
		'| `shared` | object | Shared type from another file of the project. |',
		'| `shared.text` | string | Text. |',
		'| `inner` | object | Nested type of another class. |',
		'| `inner.flag` | boolean | Flag. |',
		'| `external` | `org.library.External` | Library type. |',
		'| `timeout` | `java.time.Duration` | Fully qualified library type. |',
		'| `missing` | `com.example.shared.Shared.Missing` | Missing nested type of a project class. |',
		'| `items` | list of object | Items. |',
		'| `items.level` | number | Level. |',
		'| `names` | list of string | Names. |',
		'| `settingsArray` | list of object | Settings array. |',
		'| `settingsArray.level` | number | Level. |',
		'| `extra` | map | Free-form. |',
		'| `value` | any | Anything. |',
		'| `mode` | one of `FAST`, `SLOW` | Mode. |',
		'| `protocol` | one of `one/1`, `two"2` | Protocol. |',
		'| `node` | object | Tree. |',
		'| `node.next` | object | Next node. |',
	]);
	assert.ok(outputs['metadata.md'].includes('### `thingmetadata`\n\nFirst line. Second | line.\n\n| Entry | Type | Description |'));
});

test('reads a literal key and renders an entry without fields', () => {
	const { outputs, errors } = generate({
		[`${MAIN}/Empty.java`]: metadataClass('Empty', { key: 'return "lit" + "eral";' }),
	});
	assert.deepEqual(errors, []);
	assert.equal(outputs['metadata-literal.md'], `${W}_No entries._\n`);
});

test('reads the return of a method with nested blocks', () => {
	const { outputs, errors } = generate({
		[`${MAIN}/Blocks.java`]: metadataClass('Blocks', { key: 'if (true) { log(); }\n\t\treturn "blocks";' }),
	});
	assert.deepEqual(errors, []);
	assert.ok('metadata-blocks.md' in outputs);
});

test('sorts entries by key and fails on a key declared twice', () => {
	const { outputs, errors } = generate({
		[`${MAIN}/B.java`]: metadataClass('B', { key: 'return "same";' }),
		[`${MAIN}/A.java`]: metadataClass('A', { key: 'return "same";' }),
		[`${MAIN}/C.java`]: metadataClass('C', { key: 'return "alpha";' }),
	});
	assert.equal(errors.length, 1);
	assert.match(errors[0], /metadata key 'same' is declared by more than one class/);
	const all = outputs['metadata.md'];
	assert.ok(all.indexOf('### `alpha`') < all.indexOf('### `same`'));
});

test('fails on a field without Javadoc', () => {
	const { errors } = generate({
		[`${MAIN}/NoDoc.java`]: metadataClass('NoDoc', {
			body: `
	/* not a Javadoc */
	private String plain;

	// not a Javadoc either
	private String other;
`,
		}),
	});
	assert.equal(errors.length, 2);
	assert.match(errors[0], /field 'NoDoc\.plain' \(metadata 'nodoc\.plain'\) has no Javadoc/);
	assert.match(errors[1], /field 'NoDoc\.other'/);
});

test('fails on a field without any comment above it at the top of a file', () => {
	const { errors } = generate({
		[`${MAIN}/Top.java`]: `@Deprecated public class Top implements SpringCloudContractMetadata {
	private String bare;
	public String key() { return "top"; }
	public String description() { return "Top."; }
}
`,
	});
	assert.equal(errors.length, 1);
	assert.match(errors[0], /field 'Top\.bare'/);
});

test('fails on a key or description that is not a literal', () => {
	const { errors } = generate({
		[`${MAIN}/ComputedKey.java`]: metadataClass('ComputedKey', { key: 'return computeKey();' }),
		[`${MAIN}/NoKey.java`]: `package com.example;
public class NoKey implements SpringCloudContractMetadata {
	public String description() { return "x"; }
}
`,
		[`${MAIN}/ComputedDescription.java`]: metadataClass('ComputedDescription', { description: 'return "a" + KEY;' }),
		[`${MAIN}/UnknownConstant.java`]: metadataClass('UnknownConstant', { key: 'return UNKNOWN;' }),
		[`${MAIN}/ThrowingDescription.java`]: `package com.example;
public class ThrowingDescription implements SpringCloudContractMetadata {
	public String key() { return "throwing"; }
	public String description() { throw new UnsupportedOperationException(); }
}
`,
	});
	assert.equal(errors.length, 5);
	assert.match(errors.join('\n'), /UnknownConstant\.java: key\(\) must return/);
	assert.match(errors.join('\n'), /ComputedDescription\.java: description\(\) must return a string literal/);
	assert.match(errors.join('\n'), /ComputedKey\.java: key\(\) must return a string literal or a static final String constant/);
	assert.match(errors.join('\n'), /NoKey\.java: key\(\) must return/);
	assert.match(errors.join('\n'), /ThrowingDescription\.java: description\(\) must return/);
});

test('only documents production top-level classes', () => {
	const { outputs, errors } = generate({
		[`${MAIN}/Holder.java`]: `package com.example;
public class Holder {
	static class Nested implements SpringCloudContractMetadata {
		public String key() { return "nested"; }
		public String description() { return "Nested."; }
	}
}
`,
		'mod/src/test/java/com/example/TestOnly.java': metadataClass('TestOnly'),
		'mod/target/classes/Built.java': metadataClass('Built'),
		[`${MAIN}/notes.txt`]: 'not java',
		[`${MAIN}/package-info.java`]: '/** Package. */\npackage com.example;\n',
		'mod/src/main/java/NoPackage.java': metadataClass('NoPackage', { pkg: 'x' }).replace('package x;', ''),
	});
	assert.deepEqual(errors, []);
	assert.deepEqual(Object.keys(outputs).sort(), ['metadata-nopackage.md', 'metadata.md']);
});

test('copes with comments and literals that would confuse a naive parser', () => {
	const { outputs, errors } = generate({
		[`${MAIN}/Tricky.java`]: `${metadataClass('Tricky', {
			body: `
	/** Block. */
	private String block = """
		{ not a brace ; "
		""";

	/** Escaped. */
	private String escaped = "a \\" } b";

	/** Char. */
	private char brace = '{';
`,
		})}
// trailing line comment without newline at the end of the file`,
		[`${MAIN}/Unterminated.java`]: `package com.example;
/** Unterminated. */
public class Unterminated {
	String s = "no end
	String t = """ never closed`,
		[`${MAIN}/Comment.java`]: '/* never closed',
		[`${MAIN}/Unbalanced.java`]: `package com.example;
public class Unbalanced implements SpringCloudContractMetadata {
	public String key() { return "unbalanced"; }
	public String description() { return "Unbalanced."; }
	/** Ref. */
	private Unclosed ref;
	class Unclosed {
`,
	});
	assert.equal(errors.length, 1);
	assert.match(errors[0], /Unbalanced\.java: cannot find the end of class Unbalanced/);
	const rows = outputs['metadata-tricky.md'].split('\n').filter((l) => l.startsWith('| `'));
	assert.deepEqual(rows, ['| `block` | string | Block. |', '| `escaped` | string | Escaped. |',
		'| `brace` | string | Char. |']);
	assert.equal(outputs['metadata-unbalanced.md'], undefined);
});
