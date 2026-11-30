/*
 * Copyright 2020-present the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package sh.stubborn.contract.verifier.messaging.kafka;

import org.assertj.core.api.BDDAssertions;
import org.junit.jupiter.api.Test;
import sh.stubborn.contract.verifier.converter.YamlContract;
import tools.jackson.dataformat.yaml.YAMLMapper;

class KafkaMetadataTests {

	YAMLMapper mapper = new YAMLMapper();

	@Test
	void should_parse_the_metadata_entry() {
		// @formatter:off
		String yamlEntry = "kafka:\n"
				+ "  input:\n"
				+ "      connectToBroker:\n"
				+ "        additionalOptions: foo\n"
				+ "  outputMessage:\n"
				+ "      connectToBroker:\n"
				+ "        additionalOptions: bar";
		// @formatter:on

		KafkaMetadata metadata = KafkaMetadata
			.fromMetadata(this.mapper.readerForMapOf(Object.class).readValue(yamlEntry));

		String serialized = this.mapper.writer().forType(KafkaMetadata.class).writeValueAsString(metadata);
		BDDAssertions.then(serialized).isEqualToNormalizingPunctuationAndWhitespace(yamlEntry.replace("kafka:\n", ""));
	}

	@Test
	void should_parse_record_key_and_tombstone() {
		// @formatter:off
		String yamlEntry = "kafka:\n"
				+ "  outputMessage:\n"
				+ "    key: SKU-12345\n"
				+ "    tombstone: true";
		// @formatter:on

		KafkaMetadata metadata = KafkaMetadata
			.fromMetadata(this.mapper.readerForMapOf(Object.class).readValue(yamlEntry));

		BDDAssertions.then(metadata.getOutputMessage().getKey()).isEqualTo("SKU-12345");
		BDDAssertions.then(metadata.getOutputMessage().isTombstone()).isTrue();
		BDDAssertions.then(metadata.getInput().getKey()).isNull();
		BDDAssertions.then(metadata.getInput().isTombstone()).isFalse();
	}

	@Test
	void should_not_serialize_unset_key_and_tombstone() {
		String serialized = this.mapper.writer().forType(KafkaMetadata.class).writeValueAsString(new KafkaMetadata());

		BDDAssertions.then(serialized).doesNotContain("key").doesNotContain("tombstone");
	}

	@Test
	void should_parse_a_regex_key_matcher() {
		// @formatter:off
		String yamlEntry = "kafka:\n"
				+ "  outputMessage:\n"
				+ "    key: SKU-12345\n"
				+ "    keyMatcher:\n"
				+ "      regex: 'SKU-[0-9]+'";
		// @formatter:on

		KafkaMetadata.MessageKafkaMetadata output = KafkaMetadata
			.fromMetadata(this.mapper.readerForMapOf(Object.class).readValue(yamlEntry))
			.getOutputMessage();

		BDDAssertions.then(output.keyPattern().pattern()).isEqualTo("SKU-[0-9]+");
		BDDAssertions.then(output.keyPattern().matcher("SKU-12345").matches()).isTrue();
	}

	@Test
	void should_parse_a_predefined_key_matcher() {
		// @formatter:off
		String yamlEntry = "kafka:\n"
				+ "  outputMessage:\n"
				+ "    keyMatcher:\n"
				+ "      predefined: uuid";
		// @formatter:on

		KafkaMetadata.MessageKafkaMetadata output = KafkaMetadata
			.fromMetadata(this.mapper.readerForMapOf(Object.class).readValue(yamlEntry))
			.getOutputMessage();

		BDDAssertions.then(output.keyPattern().matcher("3f2b6c1e-8d4a-4f7b-9c2e-1a5d6e7f8a9b").matches()).isTrue();
		BDDAssertions.then(output.keyPattern().matcher("SKU-12345").matches()).isFalse();
	}

	@Test
	void should_prefer_regex_over_predefined_key_matcher() {
		KafkaMetadata.MessageKafkaMetadata output = new KafkaMetadata.MessageKafkaMetadata();
		YamlContract.ValueMatcher matcher = new YamlContract.ValueMatcher("SKU-[0-9]+");
		matcher.predefined = YamlContract.PredefinedRegex.uuid;
		output.setKeyMatcher(matcher);

		BDDAssertions.then(output.keyPattern().pattern()).isEqualTo("SKU-[0-9]+");
	}

	@Test
	void should_have_no_key_pattern_without_key_matcher() {
		BDDAssertions.then(new KafkaMetadata.MessageKafkaMetadata().keyPattern()).isNull();
	}

	@Test
	void should_fail_on_an_empty_key_matcher() {
		KafkaMetadata.MessageKafkaMetadata output = new KafkaMetadata.MessageKafkaMetadata();
		output.setKeyMatcher(new YamlContract.ValueMatcher());

		BDDAssertions.thenThrownBy(output::keyPattern)
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("regex or predefined");
	}

}
