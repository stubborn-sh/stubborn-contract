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

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import org.apache.avro.Schema;
import org.apache.avro.generic.GenericRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.jspecify.annotations.Nullable;
import sh.stubborn.contract.verifier.converter.YamlContract;
import sh.stubborn.contract.verifier.messaging.MessageVerifierSender;
import sh.stubborn.contract.verifier.messaging.kafka.KafkaMetadata;

import org.springframework.kafka.core.KafkaTemplate;

/**
 * A {@link MessageVerifierSender} that Avro-serializes the contract payload before
 * sending it to a Kafka topic. The schema is read from {@link AvroMetadata} stored under
 * the {@code "avro"} key in the contract metadata, and the record is built from the body
 * by {@link AvroRecords}, so a {@code string} field stays a string even when its value
 * looks like JSON. The record key is the {@code kafka.outputMessage.key} of the metadata,
 * or else the {@code kafka_messageKey} header. Missing or invalid configuration throws an
 * exception rather than silently skipping the send.
 *
 * <p>
 * The {@link KafkaTemplate} provided at construction time must be configured with
 * {@code KafkaAvroSerializer} as its value serializer, pointing to the Schema Registry
 * URL declared via {@code spring.kafka.properties.schema.registry.url}. When using Spring
 * Boot auto-configuration this is handled automatically.
 *
 * @author Emanuel Trandafir
 * @since 1.0.0
 */
public final class KafkaAvroMessageVerifierSender implements MessageVerifierSender<Object> {

	/**
	 * The message header whose value is the record key when the contract's
	 * {@code kafka.outputMessage} metadata sets no {@code key}; Spring Kafka's
	 * {@code KafkaHeaders.KEY}.
	 */
	static final String MESSAGE_KEY_HEADER = "kafka_messageKey";

	/**
	 * The Kafka template used to send Avro-serialized records.
	 */
	private final KafkaTemplate<String, Object> kafkaTemplate;

	/**
	 * Creates a new sender backed by the given Kafka template.
	 * @param template the Kafka template configured with Avro serialization
	 */
	public KafkaAvroMessageVerifierSender(final KafkaTemplate<String, Object> template) {
		this.kafkaTemplate = template;
	}

	@Override
	public void send(final Object message, final String destination, @Nullable final YamlContract contract) {
		send(message, Map.of(), destination, contract);
	}

	@Override
	public <T> void send(final T payload, @Nullable final Map<String, Object> headers, final String destination,
			@Nullable final YamlContract contract) {
		if (contract == null || contract.metadata == null) {
			throw new IllegalArgumentException("Contract or its metadata is null — cannot perform"
					+ " Avro serialization for destination [" + destination + "]");
		}
		Schema schema = AvroRecords.schemaOf(contract);
		if (schema == null || payload == null) {
			throw new IllegalArgumentException("No Avro schema configured in contract metadata —"
					+ " cannot perform Avro serialization" + " for destination [" + destination + "]");
		}
		GenericRecord record = AvroRecords.toRecord(payload, schema);
		Map<String, Object> outHeaders = new LinkedHashMap<>();
		if (headers != null) {
			outHeaders.putAll(headers);
		}
		String key = KafkaMetadata.fromMetadata(contract.metadata).getOutputMessage().getKey();
		Object keyHeader = outHeaders.remove(MESSAGE_KEY_HEADER);
		if (key == null && keyHeader != null) {
			key = keyHeader.toString();
		}
		ProducerRecord<String, Object> producerRecord = new ProducerRecord<>(destination, key, record);
		outHeaders.forEach((name, value) -> {
			if (value != null) {
				producerRecord.headers().add(name, value.toString().getBytes(StandardCharsets.UTF_8));
			}
		});
		this.kafkaTemplate.send(producerRecord);
	}

}
