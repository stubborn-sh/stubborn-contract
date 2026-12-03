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

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.avro.Conversions;
import org.apache.avro.LogicalTypes;
import org.apache.avro.Schema;
import org.apache.avro.generic.GenericData;
import org.apache.avro.generic.GenericRecord;
import org.junit.jupiter.api.Test;
import sh.stubborn.contract.verifier.converter.YamlContract;

import static org.assertj.core.api.BDDAssertions.then;
import static org.assertj.core.api.BDDAssertions.thenThrownBy;

class AvroRecordsTests {

	private static final Schema SCHEMA = AvroRecords.parseSchema(
			"""
					{
					  "type": "record",
					  "name": "PayloadReceived",
					  "fields": [
					    {"name": "clientPayload", "type": "string"},
					    {"name": "optionalPayload", "type": ["null", "string"], "default": null},
					    {"name": "listPayload", "type": "string", "default": ""},
					    {"name": "attributes", "type": {"type": "map", "values": "string"}, "default": {}},
					    {"name": "content", "type": ["null", "bytes"], "default": null},
					    {"name": "amount", "type": ["null", {"type": "bytes", "logicalType": "decimal", "precision": 10, "scale": 2}], "default": null},
					    {"name": "status", "type": {"type": "enum", "name": "Status", "symbols": ["NEW", "DONE"]}, "default": "NEW"},
					    {"name": "createdAt", "type": ["null", {"type": "long", "logicalType": "timestamp-millis"}], "default": null},
					    {"name": "tags", "type": {"type": "array", "items": "string"}, "default": []},
					    {"name": "nested", "type": ["null", {"type": "record", "name": "Nested", "fields": [{"name": "value", "type": "string"}]}], "default": null}
					  ]
					}
					""");

	@Test
	void should_keep_json_looking_strings_as_strings() {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("clientPayload", "{}");
		body.put("optionalPayload", "{\"a\":1}");
		body.put("listPayload", "[\"x\"]");
		body.put("attributes", Map.of("nested", "{\"b\":2}"));

		GenericRecord record = AvroRecords.toRecord(body, SCHEMA);

		then(record.get("clientPayload")).isEqualTo("{}");
		then(record.get("optionalPayload")).isEqualTo("{\"a\":1}");
		then(record.get("listPayload")).isEqualTo("[\"x\"]");
		then(record.get("attributes")).isEqualTo(Map.of("nested", "{\"b\":2}"));
	}

	@Test
	void should_write_a_map_or_list_given_for_a_string_field_back_as_json_text() {
		Map<String, Object> clientPayload = new LinkedHashMap<>();
		clientPayload.put("a", 1);
		clientPayload.put("b", List.of("x"));

		GenericRecord record = AvroRecords.toRecord(Map.of("clientPayload", clientPayload, "optionalPayload", Map.of()),
				SCHEMA);

		then(record.get("clientPayload")).isEqualTo("{\"a\":1,\"b\":[\"x\"]}");
		then(record.get("optionalPayload")).isEqualTo("{}");
	}

	@Test
	void should_read_bytes_as_base64_text() {
		String content = Base64.getEncoder().encodeToString("hello".getBytes(StandardCharsets.UTF_8));

		GenericRecord record = AvroRecords.toRecord(Map.of("clientPayload", "", "content", content), SCHEMA);

		then(record.get("content")).isEqualTo(ByteBuffer.wrap("hello".getBytes(StandardCharsets.UTF_8)));
	}

	@Test
	void should_take_raw_bytes_as_they_are() {
		byte[] content = { 0, 1, 2 };

		GenericRecord record = AvroRecords.toRecord(Map.of("clientPayload", "", "content", content), SCHEMA);

		then(record.get("content")).isEqualTo(ByteBuffer.wrap(content));
	}

	@Test
	void should_reject_bytes_that_are_not_base64_with_a_message_that_says_so() {
		thenThrownBy(() -> AvroRecords.toRecord(Map.of("clientPayload", "", "content", "\u0000raw"), SCHEMA))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("$.content");
	}

	@Test
	void should_convert_logical_types_enums_arrays_and_nested_records() {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("clientPayload", "x");
		body.put("amount", 12.5);
		body.put("status", "DONE");
		body.put("createdAt", "2026-01-02T03:04:05Z");
		body.put("tags", List.of("a", "b"));
		body.put("nested", Map.of("value", "{}"));

		GenericRecord record = AvroRecords.toRecord(body, SCHEMA);

		Schema amountSchema = SCHEMA.getField("amount").schema().getTypes().get(1);
		then(new Conversions.DecimalConversion().fromBytes((ByteBuffer) record.get("amount"), amountSchema,
				LogicalTypes.decimal(10, 2)))
			.isEqualTo(new BigDecimal("12.50"));
		then(record.get("status")).hasToString("DONE");
		then(record.get("createdAt")).isEqualTo(1767323045000L);
		then(record.get("tags")).isEqualTo(List.of("a", "b"));
		then(((GenericRecord) record.get("nested")).get("value")).isEqualTo("{}");
	}

	@Test
	void should_fill_absent_fields_with_their_defaults() {
		GenericRecord record = AvroRecords.toRecord(Map.of("clientPayload", "x", "unknown", "ignored"), SCHEMA);

		then(record.get("optionalPayload")).isNull();
		then(record.get("status")).isEqualTo(new GenericData.EnumSymbol(SCHEMA.getField("status").schema(), "NEW"));
		then(GenericData.get().validate(SCHEMA, record)).isTrue();
	}

	@Test
	void should_reject_a_required_field_missing_from_the_body() {
		thenThrownBy(() -> AvroRecords.toRecord(Map.of(), SCHEMA)).isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("$.clientPayload");
	}

	@Test
	void should_parse_a_body_given_as_json_text() {
		GenericRecord record = AvroRecords.toRecord("{\"clientPayload\":\"{}\"}", SCHEMA);

		then(record.get("clientPayload")).isEqualTo("{}");
	}

	@Test
	void should_read_the_schema_of_the_contract() {
		YamlContract contract = new YamlContract();
		contract.metadata = Map.of("kafka", Map.of("avro", Map.of("schema", SCHEMA.toString())));

		then(AvroRecords.schemaOf(contract)).isEqualTo(SCHEMA);
	}

	@Test
	void should_have_no_schema_for_a_contract_without_avro_metadata() {
		YamlContract contract = new YamlContract();
		contract.metadata = Map.of("kafka", Map.of("outputMessage", Map.of("key", "KEY-1")));

		then(AvroRecords.schemaOf(contract)).isNull();
		then(AvroRecords.schemaOf(null)).isNull();
	}

}
