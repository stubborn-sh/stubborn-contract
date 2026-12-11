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

package sh.stubborn.contract.verifier.builder;

import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.stream.Collectors;

import sh.stubborn.contract.verifier.file.SingleContractMetadata;

/**
 * Builds a single method body. Must be executed per contract.
 *
 * @author Olga Maciaszek-Sharma
 * @author Marcin Grzejszczak
 * @since 1.0.0
 */
final class SingleMethodBuilder {

	private List<MethodPostProcessor> methodPostProcessors = new LinkedList<>();

	private List<Given> givens = new LinkedList<>();

	private List<When> whens = new LinkedList<>();

	private List<Then> thens = new LinkedList<>();

	final GeneratedClassMetaData generatedClassMetaData;

	final BlockBuilder blockBuilder;

	private SingleMethodBuilder(BlockBuilder blockBuilder, GeneratedClassMetaData generatedClassMetaData) {
		this.blockBuilder = blockBuilder;
		this.generatedClassMetaData = generatedClassMetaData;
	}

	static SingleMethodBuilder builder(BlockBuilder blockBuilder, GeneratedClassMetaData generatedClassMetaData) {
		return new SingleMethodBuilder(blockBuilder, generatedClassMetaData);
	}

	SingleMethodBuilder restAssured() {
		return given(new JavaRestAssuredGiven(this.blockBuilder, this.generatedClassMetaData))
			.given(new SpockRestAssuredGiven(this.blockBuilder, this.generatedClassMetaData))
			.when(new JavaRestAssuredWhen(this.blockBuilder, this.generatedClassMetaData))
			.when(new SpockRestAssuredWhen(this.blockBuilder, this.generatedClassMetaData))
			.then(new JavaRestAssuredThen(this.blockBuilder, this.generatedClassMetaData))
			.then(new SpockRestAssuredThen(this.blockBuilder, this.generatedClassMetaData))
			.methodPostProcessor(new TemplateUpdatingMethodPostProcessor(this.blockBuilder));
	}

	SingleMethodBuilder customMode() {
		return given(new CustomModeGiven(this.blockBuilder, this.generatedClassMetaData, CustomModeBodyParser.INSTANCE))
			.when(new CustomModeWhen(this.blockBuilder, this.generatedClassMetaData))
			.then(new CustomModeThen(this.blockBuilder, this.generatedClassMetaData, CustomModeBodyParser.INSTANCE,
					ComparisonBuilder.JAVA_HTTP_INSTANCE))
			.methodPostProcessor(new TemplateUpdatingMethodPostProcessor(this.blockBuilder));
	}

	SingleMethodBuilder jaxRs() {
		return given(new JaxRsGiven(this.generatedClassMetaData))
			.when(new JavaJaxRsWhen(this.blockBuilder, this.generatedClassMetaData))
			.when(new SpockJaxRsWhen(this.blockBuilder, this.generatedClassMetaData))
			.then(new JavaJaxRsThen(this.blockBuilder, this.generatedClassMetaData))
			.then(new SpockJaxRsThen(this.blockBuilder, this.generatedClassMetaData))
			.methodPostProcessor(new TemplateUpdatingMethodPostProcessor(this.blockBuilder));
	}

	SingleMethodBuilder messaging() {
		// @formatter:off
		return when(new MessagingWhen(this.blockBuilder))
				.then(new JavaMessagingWithBodyThen(this.blockBuilder,
						this.generatedClassMetaData))
				.then(new SpockMessagingWithBodyThen(this.blockBuilder,
						this.generatedClassMetaData))
				.then(new SpockMessagingEmptyThen(this.blockBuilder,
						this.generatedClassMetaData))
				.methodPostProcessor(new TemplateUpdatingMethodPostProcessor(this.blockBuilder));
		// @formatter:on
	}

	SingleMethodBuilder given(Given... given) {
		this.givens.addAll(Arrays.asList(given));
		return this;
	}

	SingleMethodBuilder when(When... when) {
		this.whens.addAll(Arrays.asList(when));
		return this;
	}

	SingleMethodBuilder then(Then... then) {
		this.thens.addAll(Arrays.asList(then));
		return this;
	}

	SingleMethodBuilder methodPostProcessor(MethodPostProcessor methodPostProcessor) {
		this.methodPostProcessors.add(methodPostProcessor);
		return this;
	}

	/**
	 * Escape hatch for the model-based generator: writes only one method's body (no
	 * signature, annotations or braces), applying the method post-processors. Used by
	 * {@link LegacyMethodBodyExtractor} to capture the legacy body for a single contract.
	 * @param metaData the contract to render
	 */
	void buildSingleMethodBody(SingleContractMetadata metaData) {
		if (visit(this.givens, metaData)) {
			this.blockBuilder.addEmptyLine();
		}
		visit(this.whens, metaData);
		this.blockBuilder.addEmptyLine();
		buildThenOnly(metaData);
	}

	/**
	 * Escape hatch for the model-based generator: writes only the {@code then} block of a
	 * single method's body (no signature, annotations, braces, givens or whens), applying
	 * the method post-processors. Used by {@link LegacyMethodBodyExtractor} to capture
	 * the verbatim {@code // then:} block when the request portion is emitted from the
	 * structured {@link RequestModel}.
	 * @param metaData the contract to render
	 */
	void buildThenOnly(SingleContractMetadata metaData) {
		visit(this.thens, metaData);
		this.methodPostProcessors.stream().filter((m) -> m.accept(metaData)).forEach((m) -> m.apply(metaData));
	}

	private boolean visit(List<? extends MethodVisitor> list, SingleContractMetadata metaData) {
		List<? extends MethodVisitor> visitors = list.stream()
			.filter((o) -> o.accept(metaData))
			.collect(Collectors.toList());
		Iterator<? extends MethodVisitor> iterator = visitors.iterator();
		while (iterator.hasNext()) {
			MethodVisitor visitor = iterator.next();
			visitor.apply(metaData);
			this.blockBuilder.addEndingIfNotPresent();
			if (iterator.hasNext()) {
				this.blockBuilder.addEmptyLine();
			}
		}
		return !visitors.isEmpty();
	}

}
