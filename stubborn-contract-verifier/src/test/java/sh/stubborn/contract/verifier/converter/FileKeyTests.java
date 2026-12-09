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

package sh.stubborn.contract.verifier.converter;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import sh.stubborn.contract.spec.FileKey;
import sh.stubborn.contract.verifier.util.SpringCloudContractMetadata;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Guards {@link FileKey}: tools such as the broker's contract publisher find the files a
 * contract references by the annotated fields of the YAML contract specification, so a
 * field that holds a file reference and is not annotated is a file that never reaches
 * them.
 */
class FileKeyTests {

	@Test
	void should_mark_every_file_reference_of_the_yaml_specification_as_a_file_key() {
		// when
		List<Field> unannotated = specificationFields().stream()
			.filter((field) -> field.getType() == String.class && field.getName().contains("FromFile"))
			.filter((field) -> !field.isAnnotationPresent(FileKey.class))
			.toList();

		// then
		assertThat(unannotated)
			.as("Fields that hold a file reference relative to the contract must be annotated with @FileKey, so the files reach the broker with the contract")
			.isEmpty();
	}

	@Test
	void should_only_mark_string_fields_as_file_keys() {
		// when
		List<Field> nonStringFileKeys = specificationFields().stream()
			.filter((field) -> field.isAnnotationPresent(FileKey.class))
			.filter((field) -> field.getType() != String.class)
			.toList();

		// then
		assertThat(nonStringFileKeys).isEmpty();
	}

	@Test
	void should_mark_body_multipart_and_avro_schema_file_references_as_file_keys() {
		// when
		Set<String> fileKeys = new LinkedHashSet<>();
		specificationFields().stream()
			.filter((field) -> field.isAnnotationPresent(FileKey.class))
			.forEach((field) -> fileKeys.add(field.getName()));

		// then
		assertThat(fileKeys).contains("bodyFromFile", "bodyFromFileAsBytes", "fileContentFromFileAsBytes",
				"schemaFromFile");
	}

	/**
	 * Every instance field of {@link YamlContract} and of the contract metadata classes,
	 * walked through the specification's own nested types.
	 */
	private static List<Field> specificationFields() {
		List<Field> fields = new ArrayList<>();
		Set<Class<?>> visited = new LinkedHashSet<>();
		collect(YamlContract.class, fields, visited);
		metadataClasses().forEach((type) -> collect(type, fields, visited));
		return fields;
	}

	private static void collect(Class<?> type, List<Field> fields, Set<Class<?>> visited) {
		if (!type.getName().startsWith("sh.stubborn.contract") || type.isEnum() || !visited.add(type)) {
			return;
		}
		for (Field field : type.getDeclaredFields()) {
			if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
				continue;
			}
			fields.add(field);
			collect(field.getType(), fields, visited);
			if (field.getGenericType() instanceof ParameterizedType parameterized) {
				for (Type argument : parameterized.getActualTypeArguments()) {
					if (argument instanceof Class<?> argumentType) {
						collect(argumentType, fields, visited);
					}
				}
			}
		}
	}

	/** The {@link SpringCloudContractMetadata} implementations of this module. */
	private static List<Class<?>> metadataClasses() {
		try {
			Path classes = Path
				.of(SpringCloudContractMetadata.class.getProtectionDomain().getCodeSource().getLocation().toURI());
			try (Stream<Path> files = Files.walk(classes)) {
				return files.filter((file) -> file.toString().endsWith(".class"))
					.map((file) -> classes.relativize(file).toString().replace('/', '.').replace('\\', '.'))
					.map((name) -> name.substring(0, name.length() - ".class".length()))
					.map(FileKeyTests::load)
					.filter((type) -> type != null && SpringCloudContractMetadata.class.isAssignableFrom(type)
							&& !type.isInterface() && !Modifier.isAbstract(type.getModifiers()))
					.<Class<?>>map((type) -> type)
					.toList();
			}
		}
		catch (IOException | URISyntaxException ex) {
			throw new IllegalStateException("Failed to list the contract metadata classes", ex);
		}
	}

	private static @Nullable Class<?> load(String name) {
		try {
			return Class.forName(name, false, FileKeyTests.class.getClassLoader());
		}
		catch (ClassNotFoundException | LinkageError ex) {
			return null;
		}
	}

}
