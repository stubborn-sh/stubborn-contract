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

package sh.stubborn.contract.maven.verifier;

/**
 * Optional features outside the core of contract testing, kept apart from the core plugin
 * configuration the same way contracts keep them under {@code metadata}.
 *
 * @author Jakub Havlik
 * @since 0.2.5
 */
public class Extras {

	/**
	 * Incubating feature. For a messaging contract that declares
	 * {@code metadata.kafka.avro.schema}, generates typed assertions on the received Avro
	 * record instead of comparing its JSON form. If not turned on explicitly will be
	 * disabled.
	 */
	private boolean assertAvroTypes;

	public boolean isAssertAvroTypes() {
		return this.assertAvroTypes;
	}

	public void setAssertAvroTypes(boolean assertAvroTypes) {
		this.assertAvroTypes = assertAvroTypes;
	}

}
