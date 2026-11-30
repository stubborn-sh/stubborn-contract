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

package sh.stubborn.contract.verifier.messaging.kafka;

import java.util.Map;
import java.util.regex.Pattern;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;
import sh.stubborn.contract.verifier.converter.YamlContract;
import sh.stubborn.contract.verifier.messaging.avro.AvroMetadata;
import sh.stubborn.contract.verifier.util.MetadataUtil;
import sh.stubborn.contract.verifier.util.SpringCloudContractMetadata;

/**
 * Represents metadata for Kafka based communication.
 *
 * @author Marcin Grzejszczak
 * @since 1.0.0
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public final class KafkaMetadata implements SpringCloudContractMetadata {

	/**
	 * Key under which this metadata entry can be found in contract's metadata.
	 */
	public static final String METADATA_KEY = "kafka";

	/**
	 * Metadata for the input message.
	 */
	private MessageKafkaMetadata input = new MessageKafkaMetadata();

	/**
	 * Metadata for the output message.
	 */
	private MessageKafkaMetadata outputMessage = new MessageKafkaMetadata();

	/**
	 * Avro serialization metadata. Configures the schema used to serialize/deserialize
	 * messages on this Kafka topic.
	 */
	private @Nullable AvroMetadata avro;

	/**
	 * Returns the input message metadata.
	 * @return the input metadata
	 */
	public MessageKafkaMetadata getInput() {
		return this.input;
	}

	/**
	 * Sets the input message metadata.
	 * @param value the input metadata
	 */
	public void setInput(final MessageKafkaMetadata value) {
		this.input = value;
	}

	/**
	 * Returns the output message metadata.
	 * @return the output message metadata
	 */
	public MessageKafkaMetadata getOutputMessage() {
		return this.outputMessage;
	}

	/**
	 * Sets the output message metadata.
	 * @param value the output message metadata
	 */
	public void setOutputMessage(final MessageKafkaMetadata value) {
		this.outputMessage = value;
	}

	/**
	 * Returns the Avro serialization metadata.
	 * @return the Avro metadata
	 */
	public @Nullable AvroMetadata getAvro() {
		return this.avro;
	}

	/**
	 * Sets the Avro serialization metadata.
	 * @param value the Avro metadata
	 */
	public void setAvro(final AvroMetadata value) {
		this.avro = value;
	}

	/**
	 * Creates a {@link KafkaMetadata} instance from the given metadata map.
	 * @param metadata the contract metadata map
	 * @return the parsed KafkaMetadata
	 */
	public static KafkaMetadata fromMetadata(final Map<String, Object> metadata) {
		return MetadataUtil.fromMetadata(metadata, KafkaMetadata.METADATA_KEY, new KafkaMetadata());
	}

	@Override
	public String key() {
		return METADATA_KEY;
	}

	@Override
	public String description() {
		return "Metadata for Kafka based communication";
	}

	/**
	 * Kafka message metadata.
	 *
	 * @since 1.0.0
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public static final class MessageKafkaMetadata {

		/**
		 * Properties related to connecting to a real broker.
		 */
		private ConnectToBroker connectToBroker = new ConnectToBroker();

		/**
		 * Record key (plain UTF-8 text). The stub is published under this key, and the
		 * generated test only checks a record with this key (records with other keys are
		 * skipped), so several contracts with the same {@code triggeredBy} can each check
		 * one of the records it publishes. Unless the contract is a tombstone, a
		 * {@code null}-value record is skipped too. Only used under
		 * {@code outputMessage}.
		 */
		private @Nullable String key;

		/**
		 * Matcher for the record key, for keys the producer generates. The generated test
		 * checks a record whose whole key matches it, instead of comparing {@code key};
		 * the stub is still published under {@code key}, which has to match it too
		 * (otherwise both sides fail with a "Broken Kafka metadata" error). Only used
		 * under {@code outputMessage}.
		 */
		private YamlContract.@Nullable ValueMatcher keyMatcher;

		/**
		 * If {@code true}, the message is a tombstone: a record with a key and a
		 * {@code null} value, which deletes the key on a compacted topic. Leave out the
		 * {@code body}. The stub is published with a {@code null} value, and the
		 * generated test only checks a record with a {@code null} value. Only used under
		 * {@code outputMessage}.
		 */
		@JsonInclude(JsonInclude.Include.NON_DEFAULT)
		private boolean tombstone;

		/**
		 * Returns the broker connection properties.
		 * @return the connect-to-broker config
		 */
		public ConnectToBroker getConnectToBroker() {
			return this.connectToBroker;
		}

		/**
		 * Sets the broker connection properties.
		 * @param value the connect-to-broker config
		 */
		public void setConnectToBroker(final ConnectToBroker value) {
			this.connectToBroker = value;
		}

		/**
		 * Returns the record key.
		 * @return the record key, or {@code null} if the contract does not set one
		 * @since 0.2.5
		 */
		public @Nullable String getKey() {
			return this.key;
		}

		/**
		 * Sets the record key.
		 * @param value the record key
		 * @since 0.2.5
		 */
		public void setKey(final @Nullable String value) {
			this.key = value;
		}

		/**
		 * Returns the matcher for the record key.
		 * @return the key matcher, or {@code null} if the contract does not set one
		 * @since 0.2.5
		 */
		public YamlContract.@Nullable ValueMatcher getKeyMatcher() {
			return this.keyMatcher;
		}

		/**
		 * Sets the matcher for the record key.
		 * @param value the key matcher
		 * @since 0.2.5
		 */
		public void setKeyMatcher(final YamlContract.@Nullable ValueMatcher value) {
			this.keyMatcher = value;
		}

		/**
		 * Resolves the {@link #getKeyMatcher() key matcher} to a pattern; a {@code regex}
		 * takes precedence over a {@code predefined} pattern.
		 * @return the key pattern, or {@code null} if no key matcher is set
		 * @throws IllegalStateException if the key matcher sets neither a {@code regex}
		 * nor a {@code predefined} pattern
		 * @since 0.2.5
		 */
		public @Nullable Pattern keyPattern() {
			YamlContract.ValueMatcher matcher = this.keyMatcher;
			if (matcher == null) {
				return null;
			}
			if (matcher.regex != null) {
				return Pattern.compile(matcher.regex);
			}
			if (matcher.predefined != null) {
				return matcher.predefined.toPattern();
			}
			throw new IllegalStateException(
					"Kafka keyMatcher must set either regex or predefined; cannot determine the key pattern");
		}

		/**
		 * Returns whether the message is a tombstone (a {@code null} record value).
		 * @return {@code true} for a tombstone
		 * @since 0.2.5
		 */
		public boolean isTombstone() {
			return this.tombstone;
		}

		/**
		 * Sets whether the message is a tombstone (a {@code null} record value).
		 * @param value {@code true} for a tombstone
		 * @since 0.2.5
		 */
		public void setTombstone(final boolean value) {
			this.tombstone = value;
		}

	}

	/**
	 * Options related to connecting to the real broker.
	 *
	 * @since 1.0.0
	 */
	public static final class ConnectToBroker {

		/**
		 * If set, will append any options to the existing ones that define connection to
		 * the broker.
		 */
		private @Nullable String additionalOptions;

		/**
		 * Returns the additional broker connection options.
		 * @return the additional options
		 */
		public @Nullable String getAdditionalOptions() {
			return this.additionalOptions;
		}

		/**
		 * Sets the additional broker connection options.
		 * @param value the additional options
		 */
		public void setAdditionalOptions(final String value) {
			this.additionalOptions = value;
		}

	}

}
