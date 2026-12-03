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

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import io.confluent.kafka.serializers.KafkaAvroDeserializer;
import org.apache.avro.generic.GenericRecord;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.clients.producer.Partitioner;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.Cluster;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import sh.stubborn.contract.verifier.converter.YamlContract;
import sh.stubborn.contract.verifier.messaging.MessagePayloads;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The Kafka sender publishes the body of a contract that declares an Avro schema as the
 * Avro record of that schema, keyed by the contract.
 *
 * @author Tim Ysewyn
 */
@SuppressWarnings({ "NullAway", "deprecation" })
class StubbornKafkaAvroMessageVerifierSenderTests {

	private static final String TOPIC = "payload.received";

	private static final String SCHEMA = """
			{
			  "type": "record",
			  "name": "PayloadReceived",
			  "fields": [
			    {"name": "identifier", "type": "string"},
			    {"name": "clientPayload", "type": "string"},
			    {"name": "emptyPayload", "type": ["null", "string"], "default": null}
			  ]
			}
			""";

	private final String registryUrl = "mock://" + UUID.randomUUID().toString().toUpperCase();

	private static final Partitioner ZERO_PARTITIONER = new Partitioner() {
		@Override
		public int partition(String topic, Object key, byte[] keyBytes, Object value, byte[] valueBytes,
				Cluster cluster) {
			return 0;
		}

		@Override
		public void close() {
		}

		@Override
		public void configure(Map<String, ?> configs) {
		}
	};

	private final MockProducer<String, byte[]> producer = new MockProducer<>(true, ZERO_PARTITIONER,
			new StringSerializer(), new ByteArraySerializer());

	private final StubbornKafkaMessageVerifierSender sender = new StubbornKafkaMessageVerifierSender(this.producer,
			Map.of("bootstrap.servers", "localhost:9092", "schema.registry.url", this.registryUrl),
			Duration.ofSeconds(5), null);

	@AfterEach
	void close() {
		this.sender.close();
	}

	@Test
	void should_send_the_body_of_an_avro_contract_as_an_avro_record_keyed_by_the_message_key_header() {
		Map<String, Object> headers = new LinkedHashMap<>();
		headers.put(StubbornKafkaMessageVerifierSender.MESSAGE_KEY_HEADER, "PAYLOAD-1");
		headers.put("X-Correlation-Id", "abc-123");

		this.sender.send(body(), headers, TOPIC, avroContract(Map.of()));

		ProducerRecord<String, byte[]> record = this.producer.history().get(0);
		assertThat(record.key()).isEqualTo("PAYLOAD-1");
		assertThat(header(record, "X-Correlation-Id")).isEqualTo("abc-123");
		assertThat(header(record, MessagePayloads.CONTENT_TYPE_HEADER)).isEqualTo(MessagePayloads.BINARY_CONTENT_TYPE);
		assertThat(record.headers().lastHeader(StubbornKafkaMessageVerifierSender.MESSAGE_KEY_HEADER)).isNull();
		GenericRecord value = deserialize(record);
		assertThat(value.get("identifier")).hasToString("PAYLOAD-1");
		assertThat(value.get("clientPayload")).hasToString("{\"a\":1}");
		assertThat(value.get("emptyPayload")).hasToString("{}");
	}

	@Test
	void should_prefer_the_key_of_the_contract_metadata_over_the_message_key_header() {
		this.sender.send(body(), Map.of(StubbornKafkaMessageVerifierSender.MESSAGE_KEY_HEADER, "FROM-HEADER"), TOPIC,
				avroContract(Map.of("key", "FROM-METADATA")));

		assertThat(this.producer.history().get(0).key()).isEqualTo("FROM-METADATA");
	}

	@Test
	void should_key_a_json_message_by_the_message_key_header() {
		this.sender.send("{\"a\":1}", Map.of(StubbornKafkaMessageVerifierSender.MESSAGE_KEY_HEADER, "JSON-1"), TOPIC,
				new YamlContract());

		ProducerRecord<String, byte[]> record = this.producer.history().get(0);
		assertThat(record.key()).isEqualTo("JSON-1");
		assertThat(new String(record.value(), StandardCharsets.UTF_8)).isEqualTo("{\"a\":1}");
	}

	@Test
	void should_send_a_tombstone_of_an_avro_contract_without_a_value() {
		this.sender.send(body(), Map.of(), TOPIC, avroContract(Map.of("key", "GONE", "tombstone", true)));

		assertThat(this.producer.history().get(0).value()).isNull();
	}

	@Test
	void should_use_the_given_avro_value_serializer() {
		try (StubbornKafkaMessageVerifierSender custom = new StubbornKafkaMessageVerifierSender(this.producer,
				Map.of("bootstrap.servers", "localhost:9092"), Duration.ofSeconds(5),
				(topic, data) -> ((GenericRecord) data).get("identifier")
					.toString()
					.getBytes(StandardCharsets.UTF_8))) {
			custom.send(body(), Map.of(), TOPIC, avroContract(Map.of()));
		}

		assertThat(new String(this.producer.history().get(0).value(), StandardCharsets.UTF_8)).isEqualTo("PAYLOAD-1");
	}

	@Test
	void should_say_what_is_missing_when_an_avro_contract_has_no_schema_registry() {
		try (StubbornKafkaMessageVerifierSender noRegistry = new StubbornKafkaMessageVerifierSender(this.producer,
				Map.of("bootstrap.servers", "localhost:9092"), Duration.ofSeconds(5), null)) {
			assertThatThrownBy(() -> noRegistry.send(body(), Map.of(), TOPIC, avroContract(Map.of())))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("schema.registry.url");
		}
	}

	private static Map<String, Object> body() {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("identifier", "PAYLOAD-1");
		body.put("clientPayload", "{\"a\":1}");
		body.put("emptyPayload", "{}");
		return body;
	}

	private static YamlContract avroContract(Map<String, Object> outputMessage) {
		Map<String, Object> kafka = new LinkedHashMap<>();
		kafka.put("avro", Map.of("schema", SCHEMA));
		kafka.put("outputMessage", outputMessage);
		YamlContract contract = new YamlContract();
		contract.metadata = new LinkedHashMap<>(Map.of("kafka", kafka));
		return contract;
	}

	private GenericRecord deserialize(ProducerRecord<String, byte[]> record) {
		try (KafkaAvroDeserializer deserializer = new KafkaAvroDeserializer()) {
			deserializer.configure(Map.of("schema.registry.url", this.registryUrl), false);
			return (GenericRecord) deserializer.deserialize(record.topic(), record.headers(), record.value());
		}
	}

	private static String header(ProducerRecord<String, byte[]> record, String name) {
		Header header = record.headers().lastHeader(name);
		return (header != null) ? new String(header.value(), StandardCharsets.UTF_8) : null;
	}

}
