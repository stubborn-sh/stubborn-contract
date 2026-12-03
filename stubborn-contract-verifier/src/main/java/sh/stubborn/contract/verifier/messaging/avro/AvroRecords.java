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

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.avro.Conversions;
import org.apache.avro.LogicalType;
import org.apache.avro.LogicalTypes;
import org.apache.avro.Schema;
import org.apache.avro.generic.GenericData;
import org.apache.avro.generic.GenericRecord;
import org.jspecify.annotations.Nullable;
import sh.stubborn.contract.verifier.converter.YamlContract;
import sh.stubborn.contract.verifier.messaging.kafka.KafkaMetadata;
import tools.jackson.databind.json.JsonMapper;

/**
 * Builds the Avro record a messaging stub publishes from a contract body, driven by the
 * Avro schema of the contract ({@code metadata.kafka.avro.schema}).
 *
 * <p>
 * The schema decides the type of every value, not the look of the value:
 * <ul>
 * <li>A {@code string} field (or a {@code ["null", "string"]} union) gets the text of the
 * body as it is, even when the text looks like JSON (such as {@code "{}"}). A map or list
 * given for a {@code string} field is written back as its JSON text.</li>
 * <li>A {@code bytes} or {@code fixed} field takes <strong>base64 text</strong> (the YAML
 * body cannot hold raw bytes), or a {@code byte[]} or {@link ByteBuffer} when the body is
 * built in code. With the {@code decimal} logical type it takes a number instead.</li>
 * <li>{@code int} and {@code long} take an ISO date or timestamp for the {@code date} and
 * {@code timestamp-millis} / {@code timestamp-micros} logical types.</li>
 * <li>A field missing from the body takes its schema default, or {@code null} when it is
 * nullable. Body keys the schema does not declare are ignored.</li>
 * </ul>
 *
 * @author Tim Ysewyn
 * @since 0.2.5
 */
public final class AvroRecords {

	private static final JsonMapper MAPPER = new JsonMapper();

	private static final String CLASSPATH_PREFIX = "classpath:";

	private AvroRecords() {
	}

	/**
	 * Returns the Avro schema of the contract's {@code metadata.kafka.avro}, or
	 * {@code null} when the contract declares none.
	 * @param contract the contract, or {@code null}
	 * @return the parsed schema, or {@code null}
	 */
	public static @Nullable Schema schemaOf(@Nullable YamlContract contract) {
		if (contract == null || contract.metadata == null
				|| !(contract.metadata.get(KafkaMetadata.METADATA_KEY) instanceof Map)) {
			return null;
		}
		AvroMetadata avro = KafkaMetadata.fromMetadata(contract.metadata).getAvro();
		if (avro == null || avro.getSchema() == null) {
			return null;
		}
		return parseSchema(avro.getSchema());
	}

	/**
	 * Parses an Avro schema given inline (JSON text), as a {@code classpath:} resource,
	 * or as a file path.
	 * @param schema the schema, its classpath resource or its file
	 * @return the parsed schema
	 */
	public static Schema parseSchema(String schema) {
		String value = schema.trim();
		if (value.startsWith("{") || value.startsWith("[") || value.startsWith("\"")) {
			return new Schema.Parser().parse(value);
		}
		try (InputStream inputStream = open(value)) {
			return new Schema.Parser().parse(inputStream);
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Failed to load Avro schema [" + value + "]", ex);
		}
	}

	private static InputStream open(String location) throws IOException {
		if (location.startsWith(CLASSPATH_PREFIX)) {
			String path = location.substring(CLASSPATH_PREFIX.length());
			String resource = path.startsWith("/") ? path.substring(1) : path;
			ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
			InputStream inputStream = (classLoader != null) ? classLoader.getResourceAsStream(resource)
					: AvroRecords.class.getClassLoader().getResourceAsStream(resource);
			if (inputStream == null) {
				throw new IOException("No classpath resource [" + path + "]");
			}
			return inputStream;
		}
		return Files.newInputStream(Path.of(location));
	}

	/**
	 * Builds the Avro record of a contract body.
	 * @param body the body: a map, or its JSON text
	 * @param schema the record schema
	 * @return the record
	 * @throws IllegalArgumentException when the body does not fit the schema
	 */
	public static GenericRecord toRecord(Object body, Schema schema) {
		Object tree = (body instanceof String text) ? MAPPER.readValue(text, Object.class) : body;
		Object datum = toAvro(tree, schema, "$");
		if (!(datum instanceof GenericRecord record)) {
			throw new IllegalArgumentException("The Avro schema [" + schema.getFullName() + "] is not a record");
		}
		return record;
	}

	private static @Nullable Object toAvro(@Nullable Object value, Schema schema, String path) {
		if (schema.getType() == Schema.Type.UNION) {
			return union(value, schema, path);
		}
		if (value == null) {
			if (schema.getType() == Schema.Type.NULL) {
				return null;
			}
			throw mismatch(path, schema, null);
		}
		return switch (schema.getType()) {
			case RECORD -> record(value, schema, path);
			case ARRAY -> array(value, schema, path);
			case MAP -> map(value, schema, path);
			case ENUM -> enumSymbol(value, schema, path);
			case STRING -> string(value);
			case BYTES -> bytes(value, schema, path);
			case FIXED -> fixed(value, schema, path);
			case INT -> intValue(value, schema, path);
			case LONG -> longValue(value, schema, path);
			case FLOAT -> number(value, schema, path).floatValue();
			case DOUBLE -> number(value, schema, path).doubleValue();
			case BOOLEAN -> bool(value, schema, path);
			case NULL -> throw mismatch(path, schema, value);
			case UNION -> throw new IllegalStateException("unreachable");
		};
	}

	private static @Nullable Object union(@Nullable Object value, Schema union, String path) {
		if (value instanceof GenericRecord record && union.getTypes().contains(record.getSchema())) {
			return record;
		}
		IllegalArgumentException firstFailure = null;
		for (Schema branch : orderedBranches(value, union)) {
			try {
				return toAvro(value, branch, path);
			}
			catch (IllegalArgumentException ex) {
				if (firstFailure == null) {
					firstFailure = ex;
				}
			}
		}
		throw (firstFailure != null) ? firstFailure : mismatch(path, union, value);
	}

	/**
	 * Tries the branch that matches the value's own type first, so that a string such as
	 * {@code "{}"} lands in the {@code string} branch and is never read as a record.
	 * @param value the body value
	 * @param union the union schema
	 * @return the branches of the union, the ones that match the value's type first
	 */
	private static List<Schema> orderedBranches(@Nullable Object value, Schema union) {
		List<Schema> preferred = new ArrayList<>();
		List<Schema> others = new ArrayList<>();
		for (Schema branch : union.getTypes()) {
			(matchesNatively(value, branch) ? preferred : others).add(branch);
		}
		preferred.addAll(others);
		return preferred;
	}

	private static boolean matchesNatively(@Nullable Object value, Schema branch) {
		return switch (branch.getType()) {
			case NULL -> value == null;
			case STRING -> value instanceof CharSequence;
			case BOOLEAN -> value instanceof Boolean;
			case INT, LONG, FLOAT, DOUBLE -> value instanceof Number;
			case RECORD, MAP -> value instanceof Map;
			case ARRAY -> value instanceof Collection;
			case BYTES, FIXED -> value instanceof byte[] || value instanceof ByteBuffer;
			default -> false;
		};
	}

	@SuppressWarnings("unchecked")
	private static GenericRecord record(Object value, Schema schema, String path) {
		if (value instanceof GenericRecord record) {
			return record;
		}
		if (!(value instanceof Map)) {
			throw mismatch(path, schema, value);
		}
		Map<Object, Object> body = (Map<Object, Object>) value;
		GenericData.Record record = new GenericData.Record(schema);
		for (Schema.Field field : schema.getFields()) {
			String fieldPath = path + "." + field.name();
			Object fieldValue = body.containsKey(field.name())
					? toAvro(body.get(field.name()), field.schema(), fieldPath) : absent(field, fieldPath);
			record.put(field.pos(), fieldValue);
		}
		return record;
	}

	private static @Nullable Object absent(Schema.Field field, String path) {
		if (field.hasDefaultValue()) {
			return GenericData.get().deepCopy(field.schema(), GenericData.get().getDefaultValue(field));
		}
		if (field.schema().isNullable()) {
			return null;
		}
		throw new IllegalArgumentException(
				path + " is missing from the contract body and the Avro schema gives it no default");
	}

	private static List<Object> array(Object value, Schema schema, String path) {
		if (!(value instanceof Collection<?> items)) {
			throw mismatch(path, schema, value);
		}
		List<Object> converted = new ArrayList<>(items.size());
		int index = 0;
		for (Object item : items) {
			converted.add(toAvro(item, schema.getElementType(), path + "[" + index++ + "]"));
		}
		return new GenericData.Array<>(schema, converted);
	}

	private static Map<String, Object> map(Object value, Schema schema, String path) {
		if (!(value instanceof Map<?, ?> entries)) {
			throw mismatch(path, schema, value);
		}
		Map<String, Object> converted = new LinkedHashMap<>();
		entries.forEach((key, entry) -> converted.put(key.toString(),
				toAvro(entry, schema.getValueType(), path + "['" + key + "']")));
		return converted;
	}

	private static GenericData.EnumSymbol enumSymbol(Object value, Schema schema, String path) {
		String symbol = value.toString();
		if (!schema.hasEnumSymbol(symbol)) {
			throw new IllegalArgumentException(
					path + ": '" + symbol + "' is not a symbol of the Avro enum " + schema.getFullName());
		}
		return new GenericData.EnumSymbol(schema, symbol);
	}

	private static String string(Object value) {
		if (value instanceof Map || value instanceof Collection) {
			return MAPPER.writeValueAsString(value);
		}
		return value.toString();
	}

	private static ByteBuffer bytes(Object value, Schema schema, String path) {
		if (schema.getLogicalType() instanceof LogicalTypes.Decimal decimal && !(value instanceof byte[])
				&& !(value instanceof ByteBuffer)) {
			return new Conversions.DecimalConversion().toBytes(decimal(value, decimal, schema, path), schema, decimal);
		}
		return ByteBuffer.wrap(rawBytes(value, schema, path));
	}

	private static GenericData.Fixed fixed(Object value, Schema schema, String path) {
		if (schema.getLogicalType() instanceof LogicalTypes.Decimal decimal && !(value instanceof byte[])
				&& !(value instanceof ByteBuffer)) {
			return (GenericData.Fixed) new Conversions.DecimalConversion()
				.toFixed(decimal(value, decimal, schema, path), schema, decimal);
		}
		byte[] bytes = rawBytes(value, schema, path);
		if (bytes.length != schema.getFixedSize()) {
			throw new IllegalArgumentException(path + ": the Avro fixed " + schema.getFullName() + " holds "
					+ schema.getFixedSize() + " bytes, the contract body gives " + bytes.length);
		}
		return new GenericData.Fixed(schema, bytes);
	}

	private static byte[] rawBytes(Object value, Schema schema, String path) {
		if (value instanceof byte[] bytes) {
			return bytes;
		}
		if (value instanceof ByteBuffer buffer) {
			ByteBuffer copy = buffer.duplicate();
			byte[] bytes = new byte[copy.remaining()];
			copy.get(bytes);
			return bytes;
		}
		if (value instanceof CharSequence text) {
			try {
				return Base64.getDecoder().decode(text.toString());
			}
			catch (IllegalArgumentException ex) {
				throw new IllegalArgumentException(path + ": an Avro " + schema.getType().getName()
						+ " value in a contract body is base64 text, got [" + text + "]", ex);
			}
		}
		throw mismatch(path, schema, value);
	}

	private static BigDecimal decimal(Object value, LogicalTypes.Decimal decimal, Schema schema, String path) {
		return number(value, schema, path).setScale(decimal.getScale(), RoundingMode.UNNECESSARY);
	}

	private static int intValue(Object value, Schema schema, String path) {
		if (value instanceof CharSequence text && isLogicalType(schema, "date")) {
			return (int) LocalDate.parse(text).toEpochDay();
		}
		return number(value, schema, path).intValueExact();
	}

	private static long longValue(Object value, Schema schema, String path) {
		if (value instanceof CharSequence text) {
			if (isLogicalType(schema, "timestamp-millis")) {
				return Instant.parse(text).toEpochMilli();
			}
			if (isLogicalType(schema, "timestamp-micros")) {
				return ChronoUnit.MICROS.between(Instant.EPOCH, Instant.parse(text));
			}
		}
		return number(value, schema, path).longValueExact();
	}

	private static boolean isLogicalType(Schema schema, String name) {
		LogicalType logicalType = schema.getLogicalType();
		return logicalType != null && name.equals(logicalType.getName());
	}

	private static BigDecimal number(Object value, Schema schema, String path) {
		if (value instanceof BigDecimal decimal) {
			return decimal;
		}
		if (value instanceof Number || value instanceof CharSequence) {
			try {
				return new BigDecimal(value.toString());
			}
			catch (NumberFormatException ex) {
				throw mismatch(path, schema, value);
			}
		}
		throw mismatch(path, schema, value);
	}

	private static boolean bool(Object value, Schema schema, String path) {
		if (value instanceof Boolean bool) {
			return bool;
		}
		if ("true".equals(value) || "false".equals(value)) {
			return Boolean.parseBoolean((String) value);
		}
		throw mismatch(path, schema, value);
	}

	private static IllegalArgumentException mismatch(String path, Schema schema, @Nullable Object value) {
		String type = (value != null) ? value.getClass().getSimpleName() : "null";
		return new IllegalArgumentException(path + ": the contract body value [" + value + "] (" + type
				+ ") does not fit the Avro schema " + schema);
	}

}
