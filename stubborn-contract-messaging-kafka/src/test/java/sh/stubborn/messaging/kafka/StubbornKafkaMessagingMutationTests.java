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

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.MockConsumer;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.clients.producer.Partitioner;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.Cluster;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import sh.stubborn.contract.verifier.converter.YamlContract;
import sh.stubborn.contract.verifier.messaging.MessagePayloads;
import sh.stubborn.contract.verifier.messaging.kafka.KafkaMetadata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Mutation-focused tests for the Spring-free Kafka sender and receiver that do not
 * require a running broker. The send path is driven through a {@link MockProducer}
 * swapped into the sender; the receive-to-message mapping is exercised through the
 * package-private {@code toMessage} conversion; and the empty-poll timeout path runs
 * against an unreachable broker. The full real-broker round-trip lives in the
 * Testcontainers conformance suite.
 *
 * @author Marcin Grzejszczak
 */
@SuppressWarnings("NullAway")
class StubbornKafkaMessagingMutationTests {

	private static ConsumerRecord<String, byte[]> record(byte[] value, Map<String, String> headers) {
		ConsumerRecord<String, byte[]> record = new ConsumerRecord<>("topic", 0, 0L, "key", value);
		headers.forEach((k, v) -> record.headers().add(k, v.getBytes(StandardCharsets.UTF_8)));
		return record;
	}

	@SuppressWarnings("unchecked")
	private static KafkaMessage toMessage(ConsumerRecord<String, byte[]> record) throws Exception {
		Method m = StubbornKafkaMessageVerifierReceiver.class.getDeclaredMethod("toMessage", ConsumerRecord.class);
		m.setAccessible(true);
		return (KafkaMessage) m.invoke(null, record);
	}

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

	private static MockProducer<String, byte[]> swapInMockProducer(StubbornKafkaMessageVerifierSender sender)
			throws Exception {
		Field field = StubbornKafkaMessageVerifierSender.class.getDeclaredField("producer");
		field.setAccessible(true);
		Producer<String, byte[]> real = (Producer<String, byte[]>) field.get(sender);
		real.close(Duration.ZERO);
		MockProducer<String, byte[]> mock = new MockProducer<>(true, ZERO_PARTITIONER, new StringSerializer(),
				new ByteArraySerializer());
		field.set(sender, mock);
		return mock;
	}

	@Test
	void toMessageDecodesTextPayloadAndDefaultsJsonContentType() throws Exception {
		Map<String, String> headers = new LinkedHashMap<>();
		headers.put("trace", "abc");
		KafkaMessage message = toMessage(record("{\"a\":1}".getBytes(StandardCharsets.UTF_8), headers));
		assertThat(message.getPayload()).isInstanceOf(String.class).isEqualTo("{\"a\":1}");
		assertThat(message.getHeaders()).containsEntry("trace", "abc")
			.containsEntry(MessagePayloads.CONTENT_TYPE_HEADER, MessagePayloads.JSON_CONTENT_TYPE);
	}

	@Test
	void toMessageKeepsBinaryPayloadWhenContentTypeBinary() throws Exception {
		Map<String, String> headers = new LinkedHashMap<>();
		headers.put(MessagePayloads.CONTENT_TYPE_HEADER, MessagePayloads.BINARY_CONTENT_TYPE);
		byte[] value = { 9, 8, 7, (byte) 0xFE };
		KafkaMessage message = toMessage(record(value, headers));
		assertThat(message.getPayload()).isInstanceOf(byte[].class);
		assertThat((byte[]) message.getPayload()).containsExactly(9, 8, 7, 0xFE);
		assertThat(message.getHeaders()).containsEntry(MessagePayloads.CONTENT_TYPE_HEADER,
				MessagePayloads.BINARY_CONTENT_TYPE);
	}

	@Test
	void toMessageWithNullValueYieldsNullPayloadAndJsonContentType() throws Exception {
		KafkaMessage message = toMessage(record(null, new LinkedHashMap<>()));
		assertThat(message.getPayload()).isNull();
		assertThat(message.getHeaders()).containsEntry(MessagePayloads.CONTENT_TYPE_HEADER,
				MessagePayloads.JSON_CONTENT_TYPE);
	}

	@Test
	void sendMessageSerializesTextAndStampsJsonContentType() throws Exception {
		try (StubbornKafkaMessageVerifierSender sender = new StubbornKafkaMessageVerifierSender("localhost:9092")) {
			MockProducer<String, byte[]> mock = swapInMockProducer(sender);
			Map<String, Object> headers = new LinkedHashMap<>();
			headers.put("custom", "value");
			sender.send(new KafkaMessage("hello", headers), "dest", null);
			List<ProducerRecord<String, byte[]>> history = mock.history();
			assertThat(history).hasSize(1);
			ProducerRecord<String, byte[]> sent = history.get(0);
			assertThat(sent.topic()).isEqualTo("dest");
			assertThat(sent.value()).isEqualTo("hello".getBytes(StandardCharsets.UTF_8));
			assertThat(headerValue(sent, "custom")).isEqualTo("value");
			assertThat(headerValue(sent, MessagePayloads.CONTENT_TYPE_HEADER))
				.isEqualTo(MessagePayloads.JSON_CONTENT_TYPE);
		}
	}

	@Test
	void sendPayloadOverloadSerializesBinaryAndStampsBinaryContentType() throws Exception {
		try (StubbornKafkaMessageVerifierSender sender = new StubbornKafkaMessageVerifierSender("localhost:9092")) {
			MockProducer<String, byte[]> mock = swapInMockProducer(sender);
			byte[] payload = { 1, 2, 3 };
			sender.send(payload, new LinkedHashMap<>(), "dest", null);
			ProducerRecord<String, byte[]> sent = mock.history().get(0);
			assertThat(sent.value()).containsExactly(1, 2, 3);
			assertThat(headerValue(sent, MessagePayloads.CONTENT_TYPE_HEADER))
				.isEqualTo(MessagePayloads.BINARY_CONTENT_TYPE);
		}
	}

	@Test
	void sendNullPayloadProducesNullValueRecord() throws Exception {
		try (StubbornKafkaMessageVerifierSender sender = new StubbornKafkaMessageVerifierSender("localhost:9092")) {
			MockProducer<String, byte[]> mock = swapInMockProducer(sender);
			sender.send(new KafkaMessage(null, new LinkedHashMap<>()), "dest", null);
			assertThat(mock.history().get(0).value()).isNull();
		}
	}

	@Test
	void sendSkipsNullHeaderValues() throws Exception {
		try (StubbornKafkaMessageVerifierSender sender = new StubbornKafkaMessageVerifierSender("localhost:9092")) {
			MockProducer<String, byte[]> mock = swapInMockProducer(sender);
			Map<String, Object> headers = new LinkedHashMap<>();
			headers.put("present", "yes");
			headers.put("absent", null);
			sender.send(new KafkaMessage("x", headers), "dest", null);
			ProducerRecord<String, byte[]> sent = mock.history().get(0);
			assertThat(headerValue(sent, "present")).isEqualTo("yes");
			assertThat(sent.headers().lastHeader("absent")).isNull();
		}
	}

	@Test
	void receiveReturnsNullWhenBrokerUnreachableBeforeTimeout() {
		try (StubbornKafkaMessageVerifierReceiver receiver = new StubbornKafkaMessageVerifierReceiver("localhost:1",
				Duration.ofMillis(300))) {
			KafkaMessage message = receiver.receive("dest", 300, TimeUnit.MILLISECONDS, null);
			assertThat(message).isNull();
		}
	}

	@Test
	void defaultTimeoutReceiveOverloadReturnsNullWhenBrokerUnreachable() {
		try (StubbornKafkaMessageVerifierReceiver receiver = new StubbornKafkaMessageVerifierReceiver("localhost:1",
				Duration.ofMillis(300))) {
			KafkaMessage message = receiver.receive("dest", null);
			assertThat(message).isNull();
		}
	}

	@Test
	void consumerPropertiesCarryDeterministicReceiveSettings() throws Exception {
		StubbornKafkaMessageVerifierReceiver receiver = new StubbornKafkaMessageVerifierReceiver("broker:9092");
		Method m = StubbornKafkaMessageVerifierReceiver.class.getDeclaredMethod("consumerProperties");
		m.setAccessible(true);
		Properties props = (Properties) m.invoke(receiver);
		assertThat(props).isNotNull();
		assertThat(props.getProperty("bootstrap.servers")).isEqualTo("broker:9092");
		assertThat(props.getProperty("auto.offset.reset")).isEqualTo("earliest");
		assertThat(props.getProperty("enable.auto.commit")).isEqualTo("false");
		assertThat(props.getProperty("isolation.level")).isEqualTo("read_committed");
		assertThat(props.getProperty("group.id")).startsWith("stubborn-contract-verifier-");
		receiver.close();
	}

	@Test
	void producerPropertiesRequireAllAcks() throws Exception {
		Method m = StubbornKafkaMessageVerifierSender.class.getDeclaredMethod("producerProperties", Map.class);
		m.setAccessible(true);
		Properties props = (Properties) m.invoke(null, Map.of("bootstrap.servers", "broker:9092", "acks", "1",
				"value.serializer", "com.example.AvroSerializer", "schema.registry.url", "mock://registry"));
		assertThat(props).isNotNull();
		assertThat(props.getProperty("bootstrap.servers")).isEqualTo("broker:9092");
		assertThat(props.getProperty("acks")).isEqualTo("all");
		assertThat(props.getProperty("schema.registry.url")).isEqualTo("mock://registry");
		assertThat(props).doesNotContainKey("value.serializer");
	}

	private static YamlContract contractWithKafkaOutput(Map<String, Object> outputMessage) {
		YamlContract contract = new YamlContract();
		contract.metadata = new LinkedHashMap<>(
				Map.of(KafkaMetadata.METADATA_KEY, Map.of("outputMessage", outputMessage)));
		return contract;
	}

	private static KafkaMetadata.MessageKafkaMetadata selector(String key, boolean tombstone) {
		KafkaMetadata.MessageKafkaMetadata metadata = new KafkaMetadata.MessageKafkaMetadata();
		metadata.setKey(key);
		metadata.setTombstone(tombstone);
		return metadata;
	}

	private static ConsumerRecord<String, byte[]> keyed(String key, byte[] value) {
		return new ConsumerRecord<>("topic", 0, 0L, key, value);
	}

	@Test
	void sendUsesKeyFromContractMetadata() throws Exception {
		try (StubbornKafkaMessageVerifierSender sender = new StubbornKafkaMessageVerifierSender("localhost:9092")) {
			MockProducer<String, byte[]> mock = swapInMockProducer(sender);
			sender.send("{\"sku\":\"SKU-1\"}", new LinkedHashMap<>(), "dest",
					contractWithKafkaOutput(Map.of("key", "SKU-1")));
			ProducerRecord<String, byte[]> sent = mock.history().get(0);
			assertThat(sent.key()).isEqualTo("SKU-1");
			assertThat(sent.value()).isEqualTo("{\"sku\":\"SKU-1\"}".getBytes(StandardCharsets.UTF_8));
		}
	}

	@Test
	void sendTombstonePublishesNullValueUnderKey() throws Exception {
		try (StubbornKafkaMessageVerifierSender sender = new StubbornKafkaMessageVerifierSender("localhost:9092")) {
			MockProducer<String, byte[]> mock = swapInMockProducer(sender);
			// the stub runner passes the JSON text "null" for a contract without a body
			sender.send("null", new LinkedHashMap<>(), "dest",
					contractWithKafkaOutput(Map.of("key", "SKU-1", "tombstone", true)));
			ProducerRecord<String, byte[]> sent = mock.history().get(0);
			assertThat(sent.key()).isEqualTo("SKU-1");
			assertThat(sent.value()).isNull();
		}
	}

	@Test
	void sendWithoutKafkaMetadataHasNoKey() throws Exception {
		try (StubbornKafkaMessageVerifierSender sender = new StubbornKafkaMessageVerifierSender("localhost:9092")) {
			MockProducer<String, byte[]> mock = swapInMockProducer(sender);
			sender.send("x", new LinkedHashMap<>(), "dest", new YamlContract());
			assertThat(mock.history().get(0).key()).isNull();
		}
	}

	@Test
	void toMessageExposesRecordKeyAsHeader() throws Exception {
		KafkaMessage message = toMessage(keyed("SKU-1", "x".getBytes(StandardCharsets.UTF_8)));
		assertThat(message.getHeaders()).containsEntry(KafkaMessage.RECEIVED_KEY_HEADER, "SKU-1");
	}

	@Test
	void toMessageWithoutKeyHasNoKeyHeader() throws Exception {
		KafkaMessage message = toMessage(keyed(null, "x".getBytes(StandardCharsets.UTF_8)));
		assertThat(message.getHeaders()).doesNotContainKey(KafkaMessage.RECEIVED_KEY_HEADER);
	}

	@Test
	void recordWithoutSelectorAlwaysMatches() {
		KafkaMetadata.MessageKafkaMetadata none = new KafkaMetadata.MessageKafkaMetadata();
		assertThat(StubbornKafkaMessageVerifierReceiver.matches(keyed("a", new byte[] { 1 }), none)).isTrue();
		assertThat(StubbornKafkaMessageVerifierReceiver.matches(keyed(null, null), none)).isTrue();
	}

	@Test
	void keySelectorMatchesOnlyNonNullRecordWithThatKey() {
		KafkaMetadata.MessageKafkaMetadata selector = selector("SKU-1", false);
		assertThat(StubbornKafkaMessageVerifierReceiver.matches(keyed("SKU-1", new byte[] { 1 }), selector)).isTrue();
		assertThat(StubbornKafkaMessageVerifierReceiver.matches(keyed("SKU-2", new byte[] { 1 }), selector)).isFalse();
		assertThat(StubbornKafkaMessageVerifierReceiver.matches(keyed(null, new byte[] { 1 }), selector)).isFalse();
		assertThat(StubbornKafkaMessageVerifierReceiver.matches(keyed("SKU-1", null), selector)).isFalse();
	}

	@Test
	void tombstoneSelectorMatchesOnlyNullRecordWithThatKey() {
		KafkaMetadata.MessageKafkaMetadata selector = selector("SKU-1", true);
		assertThat(StubbornKafkaMessageVerifierReceiver.matches(keyed("SKU-1", null), selector)).isTrue();
		assertThat(StubbornKafkaMessageVerifierReceiver.matches(keyed("SKU-1", new byte[] { 1 }), selector)).isFalse();
		assertThat(StubbornKafkaMessageVerifierReceiver.matches(keyed("SKU-2", null), selector)).isFalse();
	}

	@Test
	void tombstoneSelectorWithoutKeyMatchesAnyNullRecord() {
		KafkaMetadata.MessageKafkaMetadata selector = selector(null, true);
		assertThat(StubbornKafkaMessageVerifierReceiver.matches(keyed("SKU-1", null), selector)).isTrue();
		assertThat(StubbornKafkaMessageVerifierReceiver.matches(keyed("SKU-1", new byte[] { 1 }), selector)).isFalse();
	}

	private static KafkaMetadata.MessageKafkaMetadata keyMatcher(String regex, YamlContract.PredefinedRegex predefined,
			boolean tombstone) {
		KafkaMetadata.MessageKafkaMetadata metadata = new KafkaMetadata.MessageKafkaMetadata();
		YamlContract.ValueMatcher matcher = new YamlContract.ValueMatcher();
		matcher.regex = regex;
		matcher.predefined = predefined;
		metadata.setKeyMatcher(matcher);
		metadata.setTombstone(tombstone);
		return metadata;
	}

	@Test
	void regexKeyMatcherSelectsRecordsWithMatchingKeys() {
		KafkaMetadata.MessageKafkaMetadata selector = keyMatcher("SKU-[0-9]+", null, false);
		assertThat(StubbornKafkaMessageVerifierReceiver.matches(keyed("SKU-1", new byte[] { 1 }), selector)).isTrue();
		assertThat(StubbornKafkaMessageVerifierReceiver.matches(keyed("SKU-99", new byte[] { 1 }), selector)).isTrue();
		// the whole key has to match, not a part of it
		assertThat(StubbornKafkaMessageVerifierReceiver.matches(keyed("XSKU-1", new byte[] { 1 }), selector)).isFalse();
		assertThat(StubbornKafkaMessageVerifierReceiver.matches(keyed(null, new byte[] { 1 }), selector)).isFalse();
		assertThat(StubbornKafkaMessageVerifierReceiver.matches(keyed("SKU-1", null), selector)).isFalse();
	}

	@Test
	void keyMatcherTakesPrecedenceOverExactKeyOnTheReceiver() {
		KafkaMetadata.MessageKafkaMetadata selector = keyMatcher("SKU-[0-9]+", null, false);
		selector.setKey("SKU-1");
		assertThat(StubbornKafkaMessageVerifierReceiver.matches(keyed("SKU-2", new byte[] { 1 }), selector)).isTrue();
	}

	@Test
	void predefinedKeyMatcherSelectsTombstoneWithUuidKey() {
		KafkaMetadata.MessageKafkaMetadata selector = keyMatcher(null, YamlContract.PredefinedRegex.uuid, true);
		assertThat(StubbornKafkaMessageVerifierReceiver.matches(keyed("3f2b6c1e-8d4a-4f7b-9c2e-1a5d6e7f8a9b", null),
				selector))
			.isTrue();
		assertThat(StubbornKafkaMessageVerifierReceiver.matches(keyed("SKU-1", null), selector)).isFalse();
		assertThat(StubbornKafkaMessageVerifierReceiver
			.matches(keyed("3f2b6c1e-8d4a-4f7b-9c2e-1a5d6e7f8a9b", new byte[] { 1 }), selector)).isFalse();
	}

	@Test
	void sendUsesConcreteKeyWhenItMatchesKeyMatcher() throws Exception {
		try (StubbornKafkaMessageVerifierSender sender = new StubbornKafkaMessageVerifierSender("localhost:9092")) {
			MockProducer<String, byte[]> mock = swapInMockProducer(sender);
			sender.send("x", new LinkedHashMap<>(), "dest",
					contractWithKafkaOutput(Map.of("key", "SKU-1", "keyMatcher", Map.of("regex", "SKU-[0-9]+"))));
			assertThat(mock.history().get(0).key()).isEqualTo("SKU-1");
		}
	}

	@Test
	void sendFailsWhenKeyDoesNotMatchKeyMatcher() throws Exception {
		try (StubbornKafkaMessageVerifierSender sender = new StubbornKafkaMessageVerifierSender("localhost:9092")) {
			MockProducer<String, byte[]> mock = swapInMockProducer(sender);
			YamlContract contract = contractWithKafkaOutput(
					Map.of("key", "ORDER-1", "keyMatcher", Map.of("regex", "SKU-[0-9]+")));
			assertThatThrownBy(() -> sender.send("x", new LinkedHashMap<>(), "dest", contract))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("ORDER-1")
				.hasMessageContaining("SKU-[0-9]+");
			assertThat(mock.history()).isEmpty();
		}
	}

	@Test
	void sendWithKeyMatcherButNoKeyHasNoKey() throws Exception {
		try (StubbornKafkaMessageVerifierSender sender = new StubbornKafkaMessageVerifierSender("localhost:9092")) {
			MockProducer<String, byte[]> mock = swapInMockProducer(sender);
			sender.send("x", new LinkedHashMap<>(), "dest",
					contractWithKafkaOutput(Map.of("keyMatcher", Map.of("predefined", "uuid"))));
			assertThat(mock.history().get(0).key()).isNull();
		}
	}

	@Test
	void receiveFailsWhenKeyDoesNotMatchKeyMatcher() {
		try (StubbornKafkaMessageVerifierReceiver receiver = new StubbornKafkaMessageVerifierReceiver("localhost:1",
				Duration.ofMillis(300))) {
			YamlContract contract = contractWithKafkaOutput(
					Map.of("key", "ORDER-1", "keyMatcher", Map.of("regex", "SKU-[0-9]+")));
			assertThatThrownBy(() -> receiver.receive("dest", 300, TimeUnit.MILLISECONDS, contract))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("Broken Kafka metadata");
		}
	}

	private static MockConsumer<String, byte[]> consumerWith(List<ConsumerRecord<String, byte[]>> records) {
		MockConsumer<String, byte[]> consumer = new MockConsumer<>("earliest");
		TopicPartition partition = new TopicPartition("topic", 0);
		consumer.assign(List.of(partition));
		consumer.updateBeginningOffsets(Map.of(partition, 0L));
		long offset = 0;
		for (ConsumerRecord<String, byte[]> record : records) {
			consumer.addRecord(new ConsumerRecord<>("topic", 0, offset++, record.key(), record.value()));
		}
		return consumer;
	}

	@Test
	void pollSkipsRecordsTheContractDoesNotSelect() {
		// one trigger published a tombstone for the old key and a record for the new one
		MockConsumer<String, byte[]> consumer = consumerWith(List.of(keyed("SKU-OLD", null), keyed("SKU-NEW", null),
				keyed("SKU-NEW", "{\"sku\":\"SKU-NEW\"}".getBytes(StandardCharsets.UTF_8))));

		KafkaMessage message = StubbornKafkaMessageVerifierReceiver.pollForSelectedRecord(consumer, "topic", 1000,
				selector("SKU-NEW", false));

		assertThat(message).isNotNull();
		assertThat(message.getPayload()).isEqualTo("{\"sku\":\"SKU-NEW\"}");
		assertThat(message.getHeaders()).containsEntry(KafkaMessage.RECEIVED_KEY_HEADER, "SKU-NEW");
	}

	@Test
	void pollSelectsTheTombstone() {
		MockConsumer<String, byte[]> consumer = consumerWith(
				List.of(keyed("SKU-NEW", new byte[] { 1 }), keyed("SKU-OLD", null)));

		KafkaMessage message = StubbornKafkaMessageVerifierReceiver.pollForSelectedRecord(consumer, "topic", 1000,
				selector("SKU-OLD", true));

		assertThat(message).isNotNull();
		assertThat(message.getPayload()).isNull();
		assertThat(message.getHeaders()).containsEntry(KafkaMessage.RECEIVED_KEY_HEADER, "SKU-OLD");
	}

	@Test
	void pollReturnsNullWhenNoRecordIsSelectedBeforeTimeout() {
		MockConsumer<String, byte[]> consumer = consumerWith(List.of(keyed("SKU-OTHER", new byte[] { 1 })));

		KafkaMessage message = StubbornKafkaMessageVerifierReceiver.pollForSelectedRecord(consumer, "topic", 200,
				selector("SKU-1", false));

		assertThat(message).isNull();
	}

	@Test
	void pollWithoutSelectorReturnsTheFirstRecord() {
		MockConsumer<String, byte[]> consumer = consumerWith(
				List.of(keyed("a", "first".getBytes(StandardCharsets.UTF_8)), keyed("b", new byte[] { 2 })));

		KafkaMessage message = StubbornKafkaMessageVerifierReceiver.pollForSelectedRecord(consumer, "topic", 1000,
				new KafkaMetadata.MessageKafkaMetadata());

		assertThat(message).isNotNull();
		assertThat(message.getPayload()).isEqualTo("first");
	}

	@Test
	void receiveReturnsTheRecordTheContractSelects() {
		MockConsumer<String, byte[]> consumer = new MockConsumer<>("earliest");
		TopicPartition partition = new TopicPartition("product.events", 0);
		// the broker assigns the subscribed topic on the first poll
		consumer.schedulePollTask(() -> {
			consumer.rebalance(List.of(partition));
			consumer.updateBeginningOffsets(Map.of(partition, 0L));
			consumer.addRecord(new ConsumerRecord<>("product.events", 0, 0L, "SKU-OLD", null));
			consumer.addRecord(
					new ConsumerRecord<>("product.events", 0, 1L, "SKU-NEW", "{}".getBytes(StandardCharsets.UTF_8)));
		});
		try (StubbornKafkaMessageVerifierReceiver receiver = new StubbornKafkaMessageVerifierReceiver("broker:9092",
				Duration.ofSeconds(1), (properties) -> consumer)) {
			KafkaMessage message = receiver.receive("product.events",
					contractWithKafkaOutput(Map.of("key", "SKU-OLD", "tombstone", true)));

			assertThat(message).isNotNull();
			assertThat(message.getPayload()).isNull();
			assertThat(message.getHeaders()).containsEntry(KafkaMessage.RECEIVED_KEY_HEADER, "SKU-OLD");
			assertThat(consumer.subscription()).containsExactly("product.events");
			assertThat(consumer.closed()).isTrue();
		}
	}

	@Test
	void sendWithNullContractMetadataHasNoKey() throws Exception {
		try (StubbornKafkaMessageVerifierSender sender = new StubbornKafkaMessageVerifierSender("localhost:9092")) {
			MockProducer<String, byte[]> mock = swapInMockProducer(sender);
			YamlContract contract = new YamlContract();
			contract.metadata = null;
			sender.send("x", new LinkedHashMap<>(), "dest", contract);
			assertThat(mock.history().get(0).key()).isNull();
		}
	}

	private static String headerValue(ProducerRecord<String, byte[]> record, String key) {
		Header header = record.headers().lastHeader(key);
		return (header != null) ? new String(header.value(), StandardCharsets.UTF_8) : null;
	}

}
