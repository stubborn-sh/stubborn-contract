/*
 * Copyright 2013-present the original author or authors.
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

package sh.stubborn.contract.docs;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import sh.stubborn.contract.spec.Contract;
import sh.stubborn.contract.verifier.converter.YamlContractConverter;
import sh.stubborn.contract.verifier.messaging.kafka.KafkaMetadata;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Guards the contract examples the reference docs import ({@code <<< @/examples/...}):
 * every example under {@code docs/examples} must parse as a contract, and every
 * {@code kafka} metadata entry in it must bind to {@link KafkaMetadata}. Metadata is
 * bound leniently at runtime (an unknown entry is ignored), so without this a typo in an
 * example would be documented as if it worked.
 *
 * @author Marcin Grzejszczak
 */
class DocumentationExamplesTests {

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	private final Path examples = repoRoot().resolve("docs/examples");

	@Test
	void every_example_is_a_valid_contract() {
		List<Path> files = exampleFiles();
		assertThat(files).isNotEmpty();
		YamlContractConverter converter = new YamlContractConverter();
		for (Path file : files) {
			assertThat(converter.isAccepted(file.toFile())).as(file + " is a YAML contract").isTrue();
			assertThat(converter.convertFrom(file.toFile())).as(file + " parses").isNotEmpty();
		}
	}

	@Test
	void every_kafka_metadata_entry_in_an_example_binds() {
		List<String> violations = new ArrayList<>();
		for (Path file : exampleFiles()) {
			for (Contract contract : contracts(file.toFile())) {
				Map<String, Object> metadata = contract.getMetadata();
				if (!metadata.containsKey(KafkaMetadata.METADATA_KEY)) {
					continue;
				}
				KafkaMetadata bound = KafkaMetadata.fromMetadata(metadata);
				Object written = metadata.get(KafkaMetadata.METADATA_KEY);
				Object read = MAPPER.convertValue(bound, Map.class);
				unbound(KafkaMetadata.METADATA_KEY, written, read, file.getFileName().toString(), violations);
				KafkaMetadata.MessageKafkaMetadata output = bound.getOutputMessage();
				Pattern keyPattern = output.keyPattern();
				if (keyPattern != null && output.getKey() != null && !keyPattern.matcher(output.getKey()).matches()) {
					violations.add(file.getFileName() + ": key '" + output.getKey() + "' does not match keyMatcher '"
							+ keyPattern.pattern() + "'");
				}
			}
		}
		assertThat(violations).as("kafka metadata in docs examples that does not bind").isEmpty();
	}

	// Every leaf the example writes has to come back, with the same value, from the bound
	// object.
	private static void unbound(String path, @Nullable Object written, @Nullable Object read, String file,
			List<String> violations) {
		if (written instanceof Map<?, ?> writtenMap) {
			if (!(read instanceof Map<?, ?> readMap)) {
				violations.add(file + ": '" + path + "' is not an object");
				return;
			}
			writtenMap.forEach((key, value) -> unbound(path + "." + key, value, readMap.get(key), file, violations));
		}
		else if (read == null || !String.valueOf(written).equals(String.valueOf(read))) {
			violations.add(file + ": '" + path + "' is not a known entry (or its value [" + written + "] is lost)");
		}
	}

	private static Collection<Contract> contracts(File file) {
		return new YamlContractConverter().convertFrom(file);
	}

	private List<Path> exampleFiles() {
		try (Stream<Path> stream = Files.list(this.examples)) {
			return stream.filter((p) -> p.toString().endsWith(".yml") || p.toString().endsWith(".yaml"))
				.sorted()
				.toList();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private static Path repoRoot() {
		Path dir = Path.of("").toAbsolutePath();
		while (dir != null) {
			if (Files.exists(dir.resolve("docs/reference/modules.md"))) {
				return dir;
			}
			dir = dir.getParent();
		}
		throw new IllegalStateException("Could not locate repository root from " + Path.of("").toAbsolutePath());
	}

}
