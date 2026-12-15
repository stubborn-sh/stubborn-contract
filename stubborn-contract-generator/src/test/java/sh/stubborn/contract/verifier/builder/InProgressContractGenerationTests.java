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

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.testkit.engine.EngineTestKit;
import org.junit.platform.testkit.engine.EventConditions;
import org.junit.platform.testkit.engine.Events;
import org.junit.platform.testkit.engine.TestExecutionResultConditions;
import org.opentest4j.TestAbortedException;
import sh.stubborn.contract.spec.internal.GroovyContractConverter;
import sh.stubborn.contract.verifier.config.ContractVerifierConfigProperties;
import sh.stubborn.contract.verifier.config.TestFramework;
import sh.stubborn.contract.verifier.config.TestMode;
import sh.stubborn.contract.verifier.file.ContractMetadata;
import sh.stubborn.contract.verifier.util.SyntaxChecker;

import static org.assertj.core.api.Assertions.assertThat;

class InProgressContractGenerationTests {

	// @formatter:off
	private static final String IN_PROGRESS_CONTRACT = """
			sh.stubborn.contract.spec.Contract.make {
				inProgress()
				request {
					method 'GET'
					url '/foo'
				}
				response {
					status OK()
				}
			}
			""";
	// @formatter:on

	@TempDir
	File tmp;

	@Test
	void junit5_in_progress_contract_is_disabled_by_default() throws IOException {
		String generated = generate(TestFramework.JUNIT5, false, false);

		assertThat(generated).contains("@Disabled").doesNotContain("InProgress");
	}

	@Test
	void junit5_in_progress_contract_runs_when_run_in_progress_tests_is_set() throws IOException {
		String generated = generate(TestFramework.JUNIT5, true, false);

		assertThat(generated).doesNotContain("@Disabled")
			.doesNotContain("import org.junit.jupiter.api.Disabled")
			.contains("import sh.stubborn.contract.verifier.inprogress.junit.InProgress;\n")
			.contains("\t@Test\n\t@InProgress\n\tpublic void validate_contract() throws Exception {\n")
			.doesNotContain("try {");
	}

	@Test
	void junit5_in_progress_test_aborts_instead_of_failing_when_the_contract_is_not_met() throws IOException {
		String generated = generate(TestFramework.JUNIT5, true, false);
		Class<?> testClass = SyntaxChecker.tryToCompileJava("junit5", generated);

		Events events = EngineTestKit.engine("junit-jupiter")
			.selectors(DiscoverySelectors.selectClass(testClass))
			.execute()
			.testEvents();

		events.assertStatistics((stats) -> stats.started(1).aborted(1).failed(0).succeeded(0));
		events.assertThatEvents()
			.haveExactly(1,
					EventConditions.event(EventConditions.test("validate_contract"),
							EventConditions.abortedWithReason(
									TestExecutionResultConditions.instanceOf(TestAbortedException.class),
									TestExecutionResultConditions
										.message("In progress contract [validate_contract] is not met yet"))));
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = { "JUNIT5|@Disabled", "TESTNG|@Test(enabled = false)", "SPOCK|@Ignore" })
	void ignored_in_progress_contract_stays_disabled_when_run_in_progress_tests_is_set(TestFramework framework,
			String disabledMarker) throws IOException {
		String generated = generate(framework, true, true);

		assertThat(generated).contains(disabledMarker).doesNotContain("InProgress");
	}

	@Test
	void testng_class_mixing_an_ignored_and_a_running_contract_disables_one_and_runs_the_other() throws IOException {
		String generated = generate(TestFramework.TESTNG, true,
				List.of(contract("ignored.groovy", true), contract("running.groovy", false)));

		assertThat(generated).contains("@Listeners(InProgressListener.class)\npublic class FooTest {\n")
			.contains("\t@Test(enabled = false)\n\tpublic void validate_ignored() throws Exception {\n")
			.contains("\t@Test\n\t@InProgress\n\tpublic void validate_running() throws Exception {\n");
	}

	@Test
	void testng_in_progress_contract_is_disabled_by_default() throws IOException {
		String generated = generate(TestFramework.TESTNG, false, false);

		assertThat(generated).contains("@Test(enabled = false)").doesNotContain("InProgress");
	}

	@Test
	void testng_in_progress_contract_runs_when_run_in_progress_tests_is_set() throws IOException {
		String generated = generate(TestFramework.TESTNG, true, false);

		assertThat(generated).doesNotContain("enabled = false")
			.contains("import org.testng.annotations.Listeners;\n")
			.contains("import sh.stubborn.contract.verifier.inprogress.testng.InProgress;\n")
			.contains("import sh.stubborn.contract.verifier.inprogress.testng.InProgressListener;\n")
			.contains("@Listeners(InProgressListener.class)\npublic class FooTest {\n")
			.contains("\t@Test\n\t@InProgress\n\tpublic void validate_contract() throws Exception {\n")
			.doesNotContain("try {");
	}

	@Test
	void spock_in_progress_contract_is_ignored_by_default() throws IOException {
		String generated = generate(TestFramework.SPOCK, false, false);

		assertThat(generated).contains("\t@Ignore\n").doesNotContain("InProgress");
	}

	@Test
	void spock_in_progress_contract_runs_when_run_in_progress_tests_is_set() throws IOException {
		String generated = generate(TestFramework.SPOCK, true, false);

		assertThat(generated).doesNotContain("@Ignore")
			.doesNotContain("import spock.lang.Ignore")
			.contains("import sh.stubborn.contract.verifier.inprogress.spock.InProgress\n")
			.contains("\t@InProgress\n\tdef validate_contract() throws Exception {\n");
	}

	private String generate(TestFramework framework, boolean runInProgressTests, boolean ignored) throws IOException {
		return generate(framework, runInProgressTests, List.of(contract("contract.groovy", ignored)));
	}

	private String generate(TestFramework framework, boolean runInProgressTests, List<ContractMetadata> contracts) {
		ContractVerifierConfigProperties properties = new ContractVerifierConfigProperties();
		properties.setTestFramework(framework);
		properties.setTestMode(TestMode.MOCKMVC);
		properties.setRunInProgressTests(runInProgressTests);
		properties.setGeneratedTestSourcesDir(this.tmp);
		properties.setGeneratedTestResourcesDir(this.tmp);
		return new ModelBasedTestGenerator().buildClass(properties, contracts, "com/example",
				new SingleTestGenerator.GeneratedClassData("FooTest", "com.example", contracts.get(0).getPath()));
	}

	private ContractMetadata contract(String fileName, boolean ignored) throws IOException {
		File contractFile = new File(this.tmp, fileName);
		Files.writeString(contractFile.toPath(), IN_PROGRESS_CONTRACT, StandardCharsets.UTF_8);
		return new ContractMetadata(contractFile.toPath(), ignored, 1, null,
				GroovyContractConverter.convertAsCollection(new File("/"), contractFile));
	}

}
