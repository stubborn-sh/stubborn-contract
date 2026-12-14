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

package sh.stubborn.contract.verifier.inprogress.testng;

import org.junit.jupiter.api.Test;
import org.testng.ITestResult;
import org.testng.SkipException;
import org.testng.TestListenerAdapter;
import org.testng.TestNG;
import org.testng.annotations.Listeners;

import static org.assertj.core.api.Assertions.assertThat;

class InProgressListenerTests {

	@Test
	void failing_in_progress_test_is_skipped_with_its_failure_as_the_cause() {
		TestListenerAdapter results = run(FailingAssertion.class);

		assertThat(results.getFailedTests()).isEmpty();
		assertThat(results.getPassedTests()).isEmpty();
		assertThat(results.getSkippedTests()).singleElement().satisfies((result) -> {
			assertThat(result.getStatus()).isEqualTo(ITestResult.SKIP);
			assertThat(result.getThrowable()).isInstanceOf(SkipException.class)
				.hasMessage("In progress contract [validate_contract] is not met yet")
				.hasCauseInstanceOf(AssertionError.class);
		});
	}

	@Test
	void in_progress_test_throwing_an_exception_is_skipped() {
		TestListenerAdapter results = run(ThrowingException.class);

		assertThat(results.getFailedTests()).isEmpty();
		assertThat(results.getSkippedTests()).hasSize(1);
	}

	@Test
	void passing_in_progress_test_passes() {
		TestListenerAdapter results = run(Passing.class);

		assertThat(results.getPassedTests()).hasSize(1);
		assertThat(results.getSkippedTests()).isEmpty();
		assertThat(results.getFailedTests()).isEmpty();
	}

	@Test
	void failing_test_without_the_annotation_still_fails() {
		TestListenerAdapter results = run(NotInProgress.class);

		assertThat(results.getFailedTests()).hasSize(1);
		assertThat(results.getSkippedTests()).isEmpty();
	}

	private static TestListenerAdapter run(Class<?> testClass) {
		TestListenerAdapter results = new TestListenerAdapter();
		TestNG testNG = new TestNG(false);
		testNG.setUseDefaultListeners(false);
		testNG.setTestClasses(new Class<?>[] { testClass });
		testNG.addListener(results);
		testNG.run();
		return results;
	}

	@Listeners(InProgressListener.class)
	public static class FailingAssertion {

		@org.testng.annotations.Test
		@InProgress
		public void validate_contract() {
			assertThat(1).isEqualTo(2);
		}

	}

	@Listeners(InProgressListener.class)
	public static class ThrowingException {

		@org.testng.annotations.Test
		@InProgress
		public void validate_contract() {
			throw new IllegalStateException("not implemented yet");
		}

	}

	@Listeners(InProgressListener.class)
	public static class Passing {

		@org.testng.annotations.Test
		@InProgress
		public void validate_contract() {
			assertThat(1).isEqualTo(1);
		}

	}

	@Listeners(InProgressListener.class)
	public static class NotInProgress {

		@org.testng.annotations.Test
		public void validate_contract() {
			assertThat(1).isEqualTo(2);
		}

	}

}
