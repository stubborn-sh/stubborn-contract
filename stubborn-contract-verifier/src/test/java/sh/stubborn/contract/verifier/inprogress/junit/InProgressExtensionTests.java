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

package sh.stubborn.contract.verifier.inprogress.junit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.testkit.engine.EngineTestKit;
import org.junit.platform.testkit.engine.EventConditions;
import org.junit.platform.testkit.engine.Events;
import org.junit.platform.testkit.engine.TestExecutionResultConditions;
import org.opentest4j.TestAbortedException;

import static org.assertj.core.api.Assertions.assertThat;

class InProgressExtensionTests {

	@Test
	void failing_in_progress_test_is_aborted_with_its_failure_as_the_cause() {
		Events events = execute(FailingAssertion.class);

		events.assertStatistics((stats) -> stats.started(1).aborted(1).failed(0).succeeded(0));
		events.assertThatEvents()
			.haveExactly(1,
					EventConditions.event(EventConditions.test("validate_contract"),
							EventConditions.abortedWithReason(
									TestExecutionResultConditions.instanceOf(TestAbortedException.class),
									TestExecutionResultConditions
										.message("In progress contract [validate_contract] is not met yet"),
									TestExecutionResultConditions
										.cause(TestExecutionResultConditions.instanceOf(AssertionError.class)))));
	}

	@Test
	void in_progress_test_throwing_an_exception_is_aborted() {
		execute(ThrowingException.class)
			.assertStatistics((stats) -> stats.started(1).aborted(1).failed(0).succeeded(0));
	}

	@Test
	void in_progress_test_whose_before_each_fails_is_aborted() {
		execute(FailingBeforeEach.class)
			.assertStatistics((stats) -> stats.started(1).aborted(1).failed(0).succeeded(0));
	}

	@Test
	void passing_in_progress_test_succeeds() {
		execute(Passing.class).assertStatistics((stats) -> stats.started(1).aborted(0).failed(0).succeeded(1));
	}

	@Test
	void failing_test_without_the_annotation_still_fails() {
		execute(NotInProgress.class).assertStatistics((stats) -> stats.started(1).aborted(0).failed(1).succeeded(0));
	}

	private static Events execute(Class<?> testClass) {
		return EngineTestKit.engine("junit-jupiter")
			.selectors(DiscoverySelectors.selectClass(testClass))
			.execute()
			.testEvents();
	}

	static class FailingAssertion {

		@Test
		@InProgress
		void validate_contract() {
			assertThat(1).isEqualTo(2);
		}

	}

	static class ThrowingException {

		@Test
		@InProgress
		void validate_contract() {
			throw new IllegalStateException("not implemented yet");
		}

	}

	static class FailingBeforeEach {

		@BeforeEach
		void setup() {
			throw new IllegalStateException("base class setup failed");
		}

		@Test
		@InProgress
		void validate_contract() {
			// Never reached: the failure comes from setup().
		}

	}

	static class Passing {

		@Test
		@InProgress
		void validate_contract() {
			assertThat(1).isEqualTo(1);
		}

	}

	static class NotInProgress {

		@Test
		void validate_contract() {
			assertThat(1).isEqualTo(2);
		}

	}

}
