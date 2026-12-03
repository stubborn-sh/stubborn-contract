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

package sh.stubborn.contract.verifier.util;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

import org.apache.commons.text.StringEscapeUtils;
import org.jspecify.annotations.Nullable;
import sh.stubborn.contract.spec.internal.CanBeDynamic;
import sh.stubborn.contract.spec.internal.DslProperty;
import sh.stubborn.contract.spec.internal.DynamicString;
import sh.stubborn.contract.spec.internal.FromFileProperty;
import sh.stubborn.contract.spec.internal.RegexProperty;
import tools.jackson.databind.json.JsonMapper;

/**
 * Class that constructs a String from a body. The body can be a GString or a map.
 *
 * @author Marcin Grzejszczak
 * @since 1.0.0
 */
public final class BodyExtractor {

	private BodyExtractor() {
	}

	/**
	 * Extracts the server side representation of the body.
	 * @param body the body to extract the value from
	 * @return the string representation of the body for the server side. That means that
	 * all the interpolations etc. will be resolved for the server side.
	 */
	public static String extractTestValueFrom(@Nullable Object body) {
		Object bodyValue = extractServerValueFromBody(body);
		String json = new JsonMapper().writeValueAsString(bodyValue);
		json = StringEscapeUtils.unescapeEcmaScript(json);
		return trimRepeatedQuotes(json);
	}

	/**
	 * Extracts the client side representation of the body.
	 * @param body the body to extract the value from
	 * @return the string representation of the body for the client side. That means that
	 * all the interpolations etc. will be resolved for the client side.
	 */
	public static String extractStubValueFrom(@Nullable Object body) {
		Object bodyValue = extractClientValueFromBody(body);
		String json = new JsonMapper().writeValueAsString(bodyValue);
		json = StringEscapeUtils.unescapeEcmaScript(json);
		return trimRepeatedQuotes(json);
	}

	private static String trimRepeatedQuotes(String toTrim) {
		return (toTrim.startsWith("\"")) ? toTrim.replaceAll("\"", "") : toTrim;
	}

	public static @Nullable Object extractServerValueFromBody(@Nullable Object bodyValue) {
		if (bodyValue instanceof DynamicString) {
			Function<Object, @Nullable Object> serverSide = (v) -> ((DslProperty<?>) v).getServerValue();
			return ContentUtils.extractValue((DynamicString) bodyValue, serverSide);
		}
		if (bodyValue == null) {
			return null;
		}
		Function<Object, @Nullable Object> serverSide = (it) -> (it instanceof DslProperty)
				? ((DslProperty<?>) it).getServerValue() : it;
		return MapConverter.transformValues(bodyValue, serverSide);
	}

	public static @Nullable Object extractClientValueFromBody(@Nullable Object bodyValue) {
		return extractClientValueFromBody(bodyValue, MapConverter.JSON_PARSING_FUNCTION);
	}

	/**
	 * Extracts the client side value of a structured body, such as the body of an Avro
	 * message, whose string values are data and never JSON to parse. Only a body that is
	 * itself JSON text is parsed. A string value inside it stays a string, even when it
	 * looks like JSON (for example {@code "{}"}).
	 * @param bodyValue the body to extract the value from
	 * @return the client side value of the body
	 */
	public static @Nullable Object extractClientValueFromStructuredBody(@Nullable Object bodyValue) {
		Object value = extractClientValueFromBody(bodyValue, MapConverter.IDENTITY);
		if (value instanceof String text) {
			try {
				Object parsed = MapConverter.JSON_PARSING_FUNCTION.apply(text);
				if (parsed instanceof Map || parsed instanceof List) {
					return parsed;
				}
			}
			catch (IllegalArgumentException ex) {
				return value;
			}
		}
		return value;
	}

	private static @Nullable Object extractClientValueFromBody(@Nullable Object bodyValue,
			Function<String, Object> parsingFunction) {
		if (bodyValue == null) {
			return null;
		}
		if (bodyValue instanceof DynamicString) {
			Function<Object, @Nullable Object> clientSide = (v) -> ((DslProperty<?>) v).getClientValue();
			return ContentUtils.extractValue((DynamicString) bodyValue, clientSide);
		}
		else if (bodyValue instanceof DslProperty) {
			return extractClientValueFromBody(((DslProperty<?>) bodyValue).getClientValue(), parsingFunction);
		}
		else if (bodyValue instanceof FromFileProperty && ((FromFileProperty) bodyValue).isString()) {
			return MapConverter.transformValues(((FromFileProperty) bodyValue).asString(), Function.identity(),
					parsingFunction);
		}
		else {
			Function<Object, @Nullable Object> clientSide = (it) -> {
				Object prop = (it instanceof DslProperty) ? ((DslProperty<?>) it).getClientValue() : it;
				if (prop instanceof CanBeDynamic || prop instanceof Pattern) {
					return new RegexProperty(prop).generateConcreteValue();
				}
				return prop;
			};
			return MapConverter.transformValues(bodyValue, clientSide, parsingFunction);
		}
	}

}
