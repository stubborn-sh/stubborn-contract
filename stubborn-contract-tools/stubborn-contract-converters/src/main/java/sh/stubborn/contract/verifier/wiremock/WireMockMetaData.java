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

package sh.stubborn.contract.verifier.wiremock;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import com.github.tomakehurst.wiremock.stubbing.StubMapping;
import org.jspecify.annotations.Nullable;
import sh.stubborn.contract.verifier.util.MetadataUtil;
import sh.stubborn.contract.verifier.util.SpringCloudContractMetadata;

/**
 * Contract metadata carrying WireMock-specific stub configuration.
 *
 * @author Marcin Grzejszczak
 * @since 1.0.0
 */
public class WireMockMetaData implements SpringCloudContractMetadata {

	/**
	 * Key under which this metadata entry can be found in contract's metadata.
	 */
	public static final String METADATA_KEY = "wiremock";

	/**
	 * Applicable classes for Stub Mapping.
	 */
	static final List<Class> APPLICABLE_CLASSES = Arrays.asList(String.class, StubMapping.class, Map.class);

	/**
	 * WireMock stub mapping merged into the one generated from the contract: a JSON
	 * {@code String}, a {@link StubMapping} or a {@code Map}.
	 */
	private @Nullable Object stubMapping;

	public @Nullable Object getStubMapping() {
		return this.stubMapping;
	}

	public void setStubMapping(@Nullable Object stubMapping) {
		this.stubMapping = stubMapping;
	}

	public static WireMockMetaData fromMetadata(Map<String, Object> metadata) {
		return MetadataUtil.fromMetadata(metadata, WireMockMetaData.METADATA_KEY, new WireMockMetaData());
	}

	@Override
	public String key() {
		return METADATA_KEY;
	}

	@Override
	public String description() {
		// A string literal: the docs generator (docs/.vitepress/metadata-reference.mjs)
		// reads it from the source.
		return "Metadata for extending WireMock stubs. `stubMapping` is merged into the generated stub mapping "
				+ "and can be a `String` (JSON), a `StubMapping` or a `Map`. See "
				+ "http://wiremock.org/docs/stubbing/ for the properties of a stub mapping.";
	}

	@Override
	public List<Class> additionalClassesToLookAt() {
		return Collections.singletonList(StubMapping.class);
	}

}
