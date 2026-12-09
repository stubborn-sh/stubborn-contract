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

package sh.stubborn.contract.verifier.messaging.avro;

import org.jspecify.annotations.Nullable;
import sh.stubborn.contract.spec.FileKey;

/**
 * Avro serialization metadata for a Kafka contract message.
 *
 * <p>
 * Example contract YAML: <pre>
 * metadata:
 *   kafka:
 *     avro:
 *       schema: classpath:avro/Book.avsc
 * </pre>
 *
 * <p>
 * Alternatively, {@code schemaFromFile} points to a schema file relative to the contract,
 * the same way {@code bodyFromFile} does. Its contents are read when the contract is
 * parsed and inlined as {@code schema}: <pre>
 * metadata:
 *   kafka:
 *     avro:
 *       schemaFromFile: Book.avsc
 * </pre>
 *
 * <p>
 * The Schema Registry URL is configured globally via
 * {@code spring.kafka.properties.schema.registry.url}.
 *
 * @author Emanuel Trandafir
 * @since 1.0.0
 */
public final class AvroMetadata {

	/**
	 * Classpath or filesystem path to the Avro schema file ({@code .avsc}), e.g.
	 * {@code classpath:avro/Book.avsc}. May also be an inline JSON schema string.
	 */
	private @Nullable String schema;

	/**
	 * Path to an Avro schema file ({@code .avsc}), relative to the contract file. Its
	 * contents are inlined as {@link #getSchema() schema} when the contract is parsed.
	 * Mutually exclusive with {@code schema}.
	 */
	@FileKey
	private @Nullable String schemaFromFile;

	/**
	 * Returns the Avro schema path or inline schema JSON.
	 * @return the schema
	 */
	public @Nullable String getSchema() {
		return this.schema;
	}

	/**
	 * Sets the Avro schema path or inline schema JSON.
	 * @param value the schema
	 */
	public void setSchema(final String value) {
		this.schema = value;
	}

	/**
	 * Returns the path to the Avro schema file, relative to the contract file.
	 * @return the schema file path
	 */
	public @Nullable String getSchemaFromFile() {
		return this.schemaFromFile;
	}

	/**
	 * Sets the path to the Avro schema file, relative to the contract file.
	 * @param value the schema file path
	 */
	public void setSchemaFromFile(final String value) {
		this.schemaFromFile = value;
	}

}
