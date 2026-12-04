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

package sh.stubborn.messaging.kafka;

import java.io.Closeable;
import java.lang.reflect.InvocationTargetException;
import java.util.HashMap;
import java.util.Map;

import org.apache.avro.Schema;
import org.apache.avro.generic.GenericRecord;
import org.apache.kafka.common.header.Headers;
import org.apache.kafka.common.serialization.Serializer;
import org.jspecify.annotations.Nullable;
import sh.stubborn.contract.verifier.converter.YamlContract;
import sh.stubborn.contract.verifier.messaging.avro.AvroRecords;

/**
 * Serializes the body of an Avro contract as the Avro record of the contract's schema.
 * Only loaded when a contract declares {@code metadata.kafka.avro}, so the Kafka sender
 * keeps working without Avro on the classpath.
 *
 * <p>
 * Without a serializer of its own, it uses Confluent's {@code KafkaAvroSerializer},
 * configured from the producer properties (so {@code schema.registry.url}, including a
 * {@code mock://} one, and the subject name strategy are the application's). It registers
 * the contract's schema and writes with it, as the provider does, whatever
 * {@code auto.register.schemas} and {@code use.latest.version} say.
 *
 * @author Tim Ysewyn
 * @since 0.2.5
 */
final class AvroValueSerializer implements Closeable {

	static final String CONFLUENT_AVRO_SERIALIZER = "io.confluent.kafka.serializers.KafkaAvroSerializer";

	private static final String SCHEMA_REGISTRY_URL = "schema.registry.url";

	private final Map<String, Object> properties;

	private @Nullable Serializer<Object> serializer;

	private final boolean ownsSerializer;

	AvroValueSerializer(Map<String, Object> properties, @Nullable Serializer<Object> serializer) {
		this.properties = Map.copyOf(properties);
		this.serializer = serializer;
		this.ownsSerializer = serializer == null;
	}

	byte[] serialize(String topic, Headers headers, Object payload, YamlContract contract) {
		Schema schema = AvroRecords.schemaOf(contract);
		if (schema == null) {
			throw new IllegalStateException("The contract has no Avro schema in metadata.kafka.avro");
		}
		GenericRecord record = AvroRecords.toRecord(payload, schema);
		return serializer().serialize(topic, headers, record);
	}

	private Serializer<Object> serializer() {
		Serializer<Object> current = this.serializer;
		if (current == null) {
			current = confluentSerializer();
			this.serializer = current;
		}
		return current;
	}

	@SuppressWarnings("unchecked")
	private Serializer<Object> confluentSerializer() {
		Object registryUrl = this.properties.get(SCHEMA_REGISTRY_URL);
		if (registryUrl == null || registryUrl.toString().isBlank()) {
			throw new IllegalStateException("The contract declares an Avro schema, so the stub is sent as an Avro "
					+ "record, but no " + SCHEMA_REGISTRY_URL + " is configured. Set "
					+ "spring.kafka.properties.schema.registry.url (a mock:// URL works in tests), or give "
					+ "StubbornKafkaMessageVerifierSender an Avro value serializer.");
		}
		Serializer<Object> confluent;
		try {
			confluent = (Serializer<Object>) Class
				.forName(CONFLUENT_AVRO_SERIALIZER, true, AvroValueSerializer.class.getClassLoader())
				.getDeclaredConstructor()
				.newInstance();
		}
		catch (ClassNotFoundException ex) {
			throw new IllegalStateException("The contract declares an Avro schema, so the stub is sent as an Avro "
					+ "record, which needs io.confluent:kafka-avro-serializer on the test classpath.", ex);
		}
		catch (ReflectiveOperationException ex) {
			Throwable cause = (ex instanceof InvocationTargetException target) ? target.getCause() : ex;
			throw new IllegalStateException("Could not create " + CONFLUENT_AVRO_SERIALIZER, cause);
		}
		Map<String, Object> config = new HashMap<>(this.properties);
		config.put("auto.register.schemas", true);
		config.put("use.latest.version", false);
		confluent.configure(config, false);
		return confluent;
	}

	@Override
	public void close() {
		Serializer<Object> current = this.serializer;
		if (this.ownsSerializer && current != null) {
			current.close();
		}
	}

}
