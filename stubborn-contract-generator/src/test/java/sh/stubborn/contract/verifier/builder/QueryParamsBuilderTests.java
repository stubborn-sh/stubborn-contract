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

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import sh.stubborn.contract.spec.Contract;
import sh.stubborn.contract.spec.internal.DslProperty;
import sh.stubborn.contract.spec.internal.ExecutionProperty;
import sh.stubborn.contract.spec.internal.MatchingStrategy;
import sh.stubborn.contract.spec.internal.QueryParameter;
import sh.stubborn.contract.spec.internal.Request;
import sh.stubborn.contract.verifier.config.ContractVerifierConfigProperties;
import sh.stubborn.contract.verifier.config.TestFramework;
import sh.stubborn.contract.verifier.config.TestMode;
import sh.stubborn.contract.verifier.file.ContractMetadata;
import sh.stubborn.contract.verifier.file.SingleContractMetadata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Direct unit tests for {@link MockMvcQueryParamsWhen},
 * {@link CustomModeQueryParamsGiven}, and {@link JaxRsUrlPathWhen}.
 */
class QueryParamsBuilderTests {

	private static SingleContractMetadata metadata(Contract contract, TestMode testMode) {
		ContractMetadata cm = new ContractMetadata(null, false, 0, null, contract);
		return new SingleContractMetadata(contract, cm) {
			@Override
			public boolean isHttp() {
				return true;
			}
		};
	}

	private static GeneratedClassMetaData classMeta(TestMode testMode) {
		ContractVerifierConfigProperties props = new ContractVerifierConfigProperties();
		props.setTestFramework(TestFramework.JUNIT5);
		props.setTestMode(testMode);
		return new GeneratedClassMetaData(props, List.of(), "Test",
				new SingleTestGenerator.GeneratedClassData("Test", "pkg", Path.of("Test.java")));
	}

	private static BodyParser javaBodyParser() {
		return new RestAssuredBodyParser() {
		};
	}

	@Test
	void mockMvcQueryParamsWhen_filtersAbsentAndNullServerValuesAndFormatsLines() {
		assertThat(MockMvcQueryParamsWhen.allowedQueryParameter("plain")).isTrue();
		assertThat(
				MockMvcQueryParamsWhen.allowedQueryParameter(new MatchingStrategy("v", MatchingStrategy.Type.EQUAL_TO)))
			.isTrue();
		assertThat(
				MockMvcQueryParamsWhen.allowedQueryParameter(new MatchingStrategy(true, MatchingStrategy.Type.ABSENT)))
			.isFalse();
		assertThat(MockMvcQueryParamsWhen
			.allowedQueryParameter(QueryParameter.build("absent", new DslProperty<>(new Request().absent(), null))))
			.isFalse();
		assertThat(
				MockMvcQueryParamsWhen.allowedQueryParameter(QueryParameter.build("absent2", new Request().absent())))
			.isFalse();
		assertThat(MockMvcQueryParamsWhen.allowedQueryParameter(QueryParameter.build("keep", "val"))).isTrue();

		Contract contract = Contract.make((c) -> {
			c.request((r) -> {
				r.method("GET");
				r.urlPath("/items", (u) -> u.queryParameters((qp) -> {
					qp.parameter("a", "1");
					qp.parameter("b", new ExecutionProperty("compute()"));
					qp.parameter("absentNull", new DslProperty<>(r.absent(), null));
					qp.parameter("absentStrat", r.absent());
				}));
			});
			c.response((resp) -> resp.status(200));
		});

		BlockBuilder bb = new BlockBuilder(" ");
		MockMvcQueryParamsWhen when = new MockMvcQueryParamsWhen(bb, javaBodyParser());
		SingleContractMetadata meta = metadata(contract, TestMode.MOCKMVC);
		assertThat(when.accept(meta)).isTrue();
		assertThat(when.apply(meta)).isSameAs(when);
		assertThat(bb.toString()).contains(".queryParam(\"a\",\"1\")\n")
			.contains(".queryParam(\"b\",compute())")
			.doesNotContain(".queryParam(\"b\",compute())\n")
			.doesNotContain("absentNull")
			.doesNotContain("absentStrat");

		Contract urlContract = Contract.make((c) -> {
			c.request((r) -> {
				r.method("GET");
				r.url("/direct", (u) -> u.queryParameters((qp) -> qp.parameter("k", "v")));
			});
			c.response((resp) -> resp.status(200));
		});
		BlockBuilder urlBb = new BlockBuilder(" ");
		new MockMvcQueryParamsWhen(urlBb, javaBodyParser()).apply(metadata(urlContract, TestMode.MOCKMVC));
		assertThat(urlBb.toString()).contains(".queryParam(\"k\",\"v\")");

		Contract noParamsContract = Contract.make((c) -> {
			c.request((r) -> {
				r.method("GET");
				r.url("/plain");
			});
			c.response((resp) -> resp.status(200));
		});
		assertThat(new MockMvcQueryParamsWhen(new BlockBuilder(" "), javaBodyParser())
			.accept(metadata(noParamsContract, TestMode.MOCKMVC))).isFalse();

		Contract noUrlContract = new Contract();
		noUrlContract.setRequest(new Request());
		assertThatThrownBy(() -> new MockMvcQueryParamsWhen(new BlockBuilder(" "), javaBodyParser())
			.apply(metadata(noUrlContract, TestMode.MOCKMVC))).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void customModeQueryParamsGiven_filtersAbsentAndNullServerValuesAndFormatsLines() {
		Contract contract = Contract.make((c) -> {
			c.request((r) -> {
				r.method("GET");
				r.urlPath("/items", (u) -> u.queryParameters((qp) -> {
					qp.parameter("a", "1");
					qp.parameter("b", "2");
					qp.parameter("absentNull", new DslProperty<>(r.absent(), null));
					qp.parameter("absentStrat", r.absent());
				}));
			});
			c.response((resp) -> resp.status(200));
		});

		BlockBuilder bb = new BlockBuilder(" ");
		CustomModeQueryParamsGiven given = new CustomModeQueryParamsGiven(bb, javaBodyParser());
		SingleContractMetadata meta = metadata(contract, TestMode.CUSTOM);
		assertThat(given.accept(meta)).isTrue();
		assertThat(given.apply(meta)).isSameAs(given);
		assertThat(bb.toString()).contains(".queryParam(\"a\",\"1\")\n")
			.contains(".queryParam(\"b\",\"2\")")
			.doesNotContain(".queryParam(\"b\",\"2\")\n")
			.doesNotContain("absentNull")
			.doesNotContain("absentStrat");

		Contract urlContract = Contract.make((c) -> {
			c.request((r) -> {
				r.method("GET");
				r.url("/direct", (u) -> u.queryParameters((qp) -> qp.parameter("k", "v")));
			});
			c.response((resp) -> resp.status(200));
		});
		BlockBuilder urlBb = new BlockBuilder(" ");
		new CustomModeQueryParamsGiven(urlBb, javaBodyParser()).apply(metadata(urlContract, TestMode.CUSTOM));
		assertThat(urlBb.toString()).contains(".queryParam(\"k\",\"v\")");

		Contract noParamsContract = Contract.make((c) -> {
			c.request((r) -> {
				r.method("GET");
				r.url("/plain");
			});
			c.response((resp) -> resp.status(200));
		});
		assertThat(new CustomModeQueryParamsGiven(new BlockBuilder(" "), javaBodyParser())
			.accept(metadata(noParamsContract, TestMode.CUSTOM))).isFalse();

		Contract noRequestContract = new Contract();
		assertThat(new CustomModeQueryParamsGiven(new BlockBuilder(" "), javaBodyParser())
			.accept(metadata(noRequestContract, TestMode.CUSTOM))).isFalse();

		Contract noUrlContract = new Contract();
		noUrlContract.setRequest(new Request());
		assertThatThrownBy(() -> new CustomModeQueryParamsGiven(new BlockBuilder(" "), javaBodyParser())
			.apply(metadata(noUrlContract, TestMode.CUSTOM))).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void jaxRsUrlPathWhen_filtersAbsentAndNullServerValuesAndFormatsPathAndParams() {
		Contract urlPathContract = Contract.make((c) -> {
			c.request((r) -> {
				r.method("GET");
				r.urlPath("/items", (u) -> u.queryParameters((qp) -> {
					qp.parameter("a", "1");
					qp.parameter("eq", new MatchingStrategy("v", MatchingStrategy.Type.EQUAL_TO));
					qp.parameter("nestedKeep", new DslProperty<>("c", new DslProperty<>("c2", "s2")));
					qp.parameter("nestedAbsent", new DslProperty<>("c", new DslProperty<>("c2", r.absent())));
					qp.parameter("b", new ExecutionProperty("compute()"));
					qp.parameter("absentNull", new DslProperty<>(r.absent(), null));
					qp.parameter("absentStrat", r.absent());
				}));
			});
			c.response((resp) -> resp.status(200));
		});

		BlockBuilder bb = new BlockBuilder(" ");
		JaxRsUrlPathWhen when = new JaxRsUrlPathWhen(bb, classMeta(TestMode.JAXRSCLIENT), javaBodyParser());
		SingleContractMetadata meta = metadata(urlPathContract, TestMode.JAXRSCLIENT);
		assertThat(when.accept(meta)).isTrue();
		assertThat(
				new JaxRsUrlPathWhen(new BlockBuilder(" "), classMeta(TestMode.MOCKMVC), javaBodyParser()).accept(meta))
			.isFalse();
		assertThat(when.apply(meta)).isSameAs(when);
		assertThat(bb.toString()).contains(".path(\"/items\")")
			.contains(".queryParam(\"a\", \"1\")\n")
			.contains(".queryParam(\"eq\", \"v\")\n")
			.contains(".queryParam(\"nestedKeep\", \"s2\")\n")
			.contains(".queryParam(\"b\", compute())")
			.doesNotContain(".queryParam(\"b\", compute())\n")
			.doesNotContain("nestedAbsent")
			.doesNotContain("absentNull")
			.doesNotContain("absentStrat");

		Contract urlContract = Contract.make((c) -> {
			c.request((r) -> {
				r.method("GET");
				r.url(new DslProperty<>("/exec", new ExecutionProperty("url()")));
			});
			c.response((resp) -> resp.status(200));
		});
		BlockBuilder urlBb = new BlockBuilder(" ");
		new JaxRsUrlPathWhen(urlBb, classMeta(TestMode.JAXRSCLIENT), javaBodyParser())
			.apply(metadata(urlContract, TestMode.JAXRSCLIENT));
		assertThat(urlBb.toString()).contains(".path(url())").doesNotContain(".queryParam(");
	}

}
