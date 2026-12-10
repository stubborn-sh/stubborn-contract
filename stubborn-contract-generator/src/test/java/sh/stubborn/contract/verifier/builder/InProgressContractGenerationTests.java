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
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.opentest4j.TestAbortedException;
import sh.stubborn.contract.spec.internal.GroovyContractConverter;
import sh.stubborn.contract.verifier.config.ContractVerifierConfigProperties;
import sh.stubborn.contract.verifier.config.TestFramework;
import sh.stubborn.contract.verifier.config.TestMode;
import sh.stubborn.contract.verifier.file.ContractMetadata;
import sh.stubborn.contract.verifier.util.SyntaxChecker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Generation of tests from contracts marked {@code inProgress}: disabled by default, run
 * leniently (a failure aborts instead of failing) when {@code runInProgressTests} is set.
 */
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

		assertThat(generated).contains("@Disabled").doesNotContain("TestAbortedException");
	}

	@Test
	void junit5_in_progress_contract_runs_when_run_in_progress_tests_is_set() throws IOException {
		String generated = generate(TestFramework.JUNIT5, true, false);

		assertThat(generated).doesNotContain("@Disabled")
			.doesNotContain("import org.junit.jupiter.api.Disabled")
			.contains("\t\ttry {\n")
			.contains("\t\tcatch (Throwable inProgressFailure) {\n")
			.contains("throw new org.opentest4j.TestAbortedException(");
	}

	@Test
	void junit5_in_progress_test_aborts_instead_of_failing_when_the_contract_is_not_met() throws Exception {
		String generated = generate(TestFramework.JUNIT5, true, false);
		Class<?> testClass = SyntaxChecker.tryToCompileJava("junit5", generated);
		Method method = testClass.getMethod("validate_contract");

		Throwable thrown = catchThrowable(() -> method.invoke(testClass.getDeclaredConstructor().newInstance()));

		assertThat(thrown).isInstanceOf(InvocationTargetException.class);
		Throwable aborted = thrown.getCause();
		assertThat(aborted).isInstanceOf(TestAbortedException.class)
			.hasMessageContaining("In progress contract [validate_contract] is not met yet");
		assertThat(aborted.getCause()).isNotNull();
	}

	@Test
	void ignored_in_progress_contract_stays_disabled_when_run_in_progress_tests_is_set() throws IOException {
		String generated = generate(TestFramework.JUNIT5, true, true);

		assertThat(generated).contains("@Disabled").doesNotContain("TestAbortedException");
	}

	@Test
	void testng_in_progress_contract_is_disabled_by_default() throws IOException {
		String generated = generate(TestFramework.TESTNG, false, false);

		assertThat(generated).contains("@Test(enabled = false)").doesNotContain("SkipException");
	}

	@Test
	void testng_in_progress_contract_runs_when_run_in_progress_tests_is_set() throws IOException {
		String generated = generate(TestFramework.TESTNG, true, false);

		assertThat(generated).doesNotContain("enabled = false")
			.contains("\t\tcatch (Throwable inProgressFailure) {\n")
			.contains("throw new org.testng.SkipException(");
	}

	private String generate(TestFramework framework, boolean runInProgressTests, boolean ignored) throws IOException {
		File contractFile = new File(this.tmp, "contract.groovy");
		Files.writeString(contractFile.toPath(), IN_PROGRESS_CONTRACT, StandardCharsets.UTF_8);
		ContractVerifierConfigProperties properties = new ContractVerifierConfigProperties();
		properties.setTestFramework(framework);
		properties.setTestMode(TestMode.MOCKMVC);
		properties.setRunInProgressTests(runInProgressTests);
		properties.setGeneratedTestSourcesDir(this.tmp);
		properties.setGeneratedTestResourcesDir(this.tmp);
		ContractMetadata contract = new ContractMetadata(contractFile.toPath(), ignored, 1, null,
				GroovyContractConverter.convertAsCollection(new File("/"), contractFile));
		return new ModelBasedTestGenerator().buildClass(properties, List.of(contract), "com/example",
				new SingleTestGenerator.GeneratedClassData("FooTest", "com.example", contractFile.toPath()));
	}

}
