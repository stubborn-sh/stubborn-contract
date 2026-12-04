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
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.Serializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sh.stubborn.contract.verifier.converter.YamlContract;
import sh.stubborn.contract.verifier.messaging.MessagePayloads;
import sh.stubborn.contract.verifier.messaging.MessageVerifierSender;
import sh.stubborn.contract.verifier.messaging.kafka.KafkaMetadata;

/**
 * A Spring-free {@link MessageVerifierSender} for Apache Kafka, built directly on the
 * {@code kafka-clients} {@link KafkaProducer} (no {@code KafkaTemplate}), so it can back
 * contract verification from any JVM runtime — plain JUnit, Quarkus, Micronaut, Helidon —
 * as well as the Spring integration that builds on top of it.
 *
 * <p>
 * A Kafka record value is <strong>always {@code byte[]}</strong> at the protocol level,
 * so the value serializer is a {@link ByteArraySerializer} and never switched per
 * payload. A {@link org.apache.kafka.common.serialization.StringSerializer} is not a
 * different wire form — it is exactly {@code value.getBytes(UTF_8)} — so for a text
 * payload the bytes we publish are byte-for-byte identical to what a
 * {@code StringSerializer} would emit, and a downstream consumer using a
 * {@code StringDeserializer} decodes them unchanged. This one serde therefore carries
 * both <strong>text</strong> and <strong>binary</strong> contract payloads faithfully — a
 * JSON body as its UTF-8 bytes, an Avro/Protobuf {@code byte[]} verbatim — with no
 * double-encoding. The payload's form (text vs binary) is decided once by
 * {@link MessagePayloads} and the {@code contentType} header, not the serde, is what
 * carries it across the broker so {@link StubbornKafkaMessageVerifierReceiver}
 * reconstructs the same type. Keys are serialized as strings; headers are carried as
 * UTF-8 encoded record headers. Sends are acknowledged by all in-sync replicas
 * ({@code acks=all}) and awaited synchronously, so a real-broker round-trip is
 * deterministic rather than flaky.
 *
 * <p>
 * The record key and tombstones come from the contract's {@code kafka.outputMessage}
 * metadata, not from the message itself: {@code key} sets the record key (it must match
 * {@code keyMatcher}, if one is set), and {@code tombstone: true} publishes a
 * {@code null} value. Without a {@code key} in the metadata, the
 * {@value #MESSAGE_KEY_HEADER} header of the message (the Spring Kafka convention) is the
 * record key.
 *
 * <p>
 * A contract that declares an Avro schema ({@code metadata.kafka.avro.schema}) is sent as
 * the Avro record of that schema, built from the body by
 * {@link sh.stubborn.contract.verifier.messaging.avro.AvroRecords} and serialized by an
 * Avro value serializer: the one given to the constructor, or else Confluent's
 * {@code KafkaAvroSerializer} configured from the producer properties (which must then
 * hold {@code schema.registry.url}). A consumer reading with a schema-registry Avro
 * deserializer then reads it the way it reads the provider's records.
 *
 * @author Marcin Grzejszczak
 * @since 1.0.0
 */
public final class StubbornKafkaMessageVerifierSender implements MessageVerifierSender<KafkaMessage>, Closeable {

	private static final Logger log = LoggerFactory.getLogger(StubbornKafkaMessageVerifierSender.class);

	/**
	 * The message header whose value is the record key when the contract's metadata sets
	 * no {@code key}; the name of Spring Kafka's {@code KafkaHeaders.KEY}.
	 */
	public static final String MESSAGE_KEY_HEADER = "kafka_messageKey";

	private final Duration sendTimeout;

	private final Producer<String, byte[]> producer;

	private final Map<String, Object> producerProperties;

	private final @Nullable Serializer<Object> avroValueSerializer;

	private @Nullable AvroValueSerializer avroValues;

	/**
	 * Creates a sender against the given Kafka broker with a default send timeout of five
	 * seconds.
	 * @param bootstrapServers the Kafka {@code bootstrap.servers} value (for example the
	 * address of a Testcontainers Kafka broker)
	 */
	public StubbornKafkaMessageVerifierSender(String bootstrapServers) {
		this(bootstrapServers, Duration.ofSeconds(5));
	}

	/**
	 * Creates a sender against the given Kafka broker.
	 * @param bootstrapServers the Kafka {@code bootstrap.servers} value
	 * @param sendTimeout the timeout awaited for the send acknowledgement
	 */
	public StubbornKafkaMessageVerifierSender(String bootstrapServers, Duration sendTimeout) {
		this(Map.of("bootstrap.servers", bootstrapServers), sendTimeout, null);
	}

	/**
	 * Creates a sender with the given producer properties, which hold at least
	 * {@code bootstrap.servers}. They also configure the Avro value serializer of the
	 * contracts that declare an Avro schema, such as {@code schema.registry.url}.
	 * Serializer classes in them are ignored: keys are strings and values bytes.
	 * @param producerProperties the Kafka producer properties
	 * @param sendTimeout the timeout awaited for the send acknowledgement
	 * @param avroValueSerializer the serializer of the Avro record of a contract that
	 * declares an Avro schema, or {@code null} for Confluent's
	 * {@code KafkaAvroSerializer} configured from the producer properties
	 */
	public StubbornKafkaMessageVerifierSender(Map<String, Object> producerProperties, Duration sendTimeout,
			@Nullable Serializer<Object> avroValueSerializer) {
		this(new KafkaProducer<>(producerProperties(producerProperties), new StringSerializer(),
				new ByteArraySerializer()), producerProperties, sendTimeout, avroValueSerializer);
	}

	StubbornKafkaMessageVerifierSender(Producer<String, byte[]> producer, Map<String, Object> producerProperties,
			Duration sendTimeout, @Nullable Serializer<Object> avroValueSerializer) {
		this.producer = producer;
		this.producerProperties = Map.copyOf(producerProperties);
		this.sendTimeout = sendTimeout;
		this.avroValueSerializer = avroValueSerializer;
	}

	@Override
	public void send(KafkaMessage message, String destination, @Nullable YamlContract contract) {
		sendRecord(message.getPayload(), message.getHeaders(), destination, contract);
	}

	@Override
	public <T> void send(T payload, @Nullable Map<String, Object> headers, String destination,
			@Nullable YamlContract contract) {
		sendRecord(payload, headers, destination, contract);
	}

	private void sendRecord(@Nullable Object payload, @Nullable Map<String, Object> headers, String destination,
			@Nullable YamlContract contract) {
		KafkaMetadata.MessageKafkaMetadata metadata = outputMessageMetadata(contract);
		Map<String, Object> outHeaders = new LinkedHashMap<>();
		if (headers != null) {
			outHeaders.putAll(headers);
		}
		String recordKey = metadata.getKey();
		Object keyHeader = outHeaders.remove(MESSAGE_KEY_HEADER);
		if (recordKey == null && keyHeader != null) {
			recordKey = keyHeader.toString();
		}
		if (recordKey == null && metadata.getKeyMatcher() != null) {
			log.warn("The contract sets a Kafka keyMatcher but no key, so the record to '{}' is sent without a key. "
					+ "Set kafka.outputMessage.key to the key the stub should publish.", destination);
		}
		// An Avro contract's body is a map (or its JSON text) to turn into the record; a
		// byte[] body (bodyFromFileAsBytes) is already encoded and goes out verbatim.
		YamlContract avroContract = (contract != null && declaresAvroSchema(contract) && !(payload instanceof byte[]))
				? contract : null;
		boolean avro = avroContract != null;
		// Stamp the payload's form (text vs binary) so the receiver reconstructs it as
		// the same type; a contract-provided contentType is never overridden.
		outHeaders.putIfAbsent(MessagePayloads.CONTENT_TYPE_HEADER,
				avro ? MessagePayloads.BINARY_CONTENT_TYPE : MessagePayloads.defaultContentType(payload));
		RecordHeaders recordHeaders = new RecordHeaders();
		outHeaders.forEach((key, headerValue) -> {
			if (headerValue != null) {
				recordHeaders.add(key, headerValue.toString().getBytes(StandardCharsets.UTF_8));
			}
		});
		// A tombstone carries no value, whatever the stub runner passed for the absent
		// body (it passes the JSON text "null").
		byte[] value = null;
		if (payload != null && !metadata.isTombstone()) {
			value = (avroContract != null) ? avroValues().serialize(destination, recordHeaders, payload, avroContract)
					: MessagePayloads.toByteArray(payload);
		}
		ProducerRecord<String, byte[]> record = new ProducerRecord<>(destination, null, recordKey, value,
				recordHeaders);
		log.info("Sending message to Kafka topic '{}' with key '{}' ({})", destination, recordKey,
				(value != null) ? value.length + " byte value" : "null value");
		try {
			this.producer.send(record).get(this.sendTimeout.toMillis(), TimeUnit.MILLISECONDS);
			this.producer.flush();
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while sending to Kafka topic '" + destination + "'", ex);
		}
		catch (Exception ex) {
			throw new IllegalStateException("Failed to send to Kafka topic '" + destination + "'", ex);
		}
	}

	/**
	 * Reads the contract's {@code kafka.outputMessage} metadata and checks that its
	 * {@code key} matches its {@code keyMatcher}, so a broken contract fails on both the
	 * producer and the consumer side.
	 * @param contract the contract, or {@code null}
	 * @return the output message metadata, empty if the contract has none
	 */
	static KafkaMetadata.MessageKafkaMetadata outputMessageMetadata(@Nullable YamlContract contract) {
		if (contract == null || contract.metadata == null
				|| !contract.metadata.containsKey(KafkaMetadata.METADATA_KEY)) {
			return new KafkaMetadata.MessageKafkaMetadata();
		}
		KafkaMetadata.MessageKafkaMetadata metadata = KafkaMetadata.fromMetadata(contract.metadata).getOutputMessage();
		Pattern keyPattern = metadata.keyPattern();
		String key = metadata.getKey();
		if (keyPattern != null && key != null && !keyPattern.matcher(key).matches()) {
			throw new IllegalStateException("Broken Kafka metadata! The key [" + key
					+ "] is not matched by the keyMatcher pattern [" + keyPattern.pattern() + "]");
		}
		return metadata;
	}

	private AvroValueSerializer avroValues() {
		AvroValueSerializer current = this.avroValues;
		if (current == null) {
			current = new AvroValueSerializer(this.producerProperties, this.avroValueSerializer);
			this.avroValues = current;
		}
		return current;
	}

	/**
	 * Whether the contract declares an Avro schema in {@code metadata.kafka.avro}. Read
	 * from the raw metadata, so a contract without one never loads Avro classes.
	 * @param contract the contract
	 * @return {@code true} if the contract's body is sent as an Avro record
	 */
	static boolean declaresAvroSchema(YamlContract contract) {
		if (contract.metadata == null
				|| !(contract.metadata.get(KafkaMetadata.METADATA_KEY) instanceof Map<?, ?> kafka)) {
			return false;
		}
		return kafka.get("avro") instanceof Map<?, ?> avro && avro.get("schema") != null;
	}

	private static Properties producerProperties(Map<String, Object> properties) {
		Properties props = new Properties();
		properties.forEach((name, value) -> {
			if (value != null) {
				props.put(name, value);
			}
		});
		props.remove("key.serializer");
		props.remove("value.serializer");
		props.put("acks", "all");
		return props;
	}

	@Override
	public void close() {
		this.producer.close();
		AvroValueSerializer current = this.avroValues;
		if (current != null) {
			current.close();
		}
	}

}
