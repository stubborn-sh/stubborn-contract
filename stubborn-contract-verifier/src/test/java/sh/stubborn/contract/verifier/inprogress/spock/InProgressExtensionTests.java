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

package sh.stubborn.contract.verifier.inprogress.spock;

import org.junit.jupiter.api.Test;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.testkit.engine.EngineTestKit;
import org.junit.platform.testkit.engine.EventConditions;
import org.junit.platform.testkit.engine.Events;
import org.junit.platform.testkit.engine.TestExecutionResultConditions;
import org.opentest4j.TestAbortedException;
import org.spockframework.runtime.ConditionNotSatisfiedError;

class InProgressExtensionTests {

	@Test
	void in_progress_feature_with_a_failed_condition_is_aborted_with_the_failure_as_the_cause() {
		Events events = execute("sh.stubborn.contract.verifier.inprogress.spock.FailingThenFixture");

		events.assertStatistics((stats) -> stats.started(1).aborted(1).failed(0).succeeded(0));
		events.assertThatEvents()
			.haveExactly(1, EventConditions.event(EventConditions.test(),
					EventConditions.displayName("validate_contract"),
					EventConditions.abortedWithReason(
							TestExecutionResultConditions.instanceOf(TestAbortedException.class),
							TestExecutionResultConditions
								.message("In progress contract [validate_contract] is not met yet"),
							TestExecutionResultConditions
								.cause(TestExecutionResultConditions.instanceOf(ConditionNotSatisfiedError.class)))));
	}

	@Test
	void in_progress_feature_throwing_an_exception_is_aborted() {
		execute("sh.stubborn.contract.verifier.inprogress.spock.ThrowingWhenFixture")
			.assertStatistics((stats) -> stats.started(1).aborted(1).failed(0).succeeded(0));
	}

	@Test
	void passing_in_progress_feature_succeeds() {
		execute("sh.stubborn.contract.verifier.inprogress.spock.PassingFixture")
			.assertStatistics((stats) -> stats.started(1).aborted(0).failed(0).succeeded(1));
	}

	@Test
	void in_progress_feature_whose_base_class_setup_fails_is_aborted_while_other_features_fail() {
		execute("sh.stubborn.contract.verifier.inprogress.spock.FailingBaseSetupFixture")
			.assertStatistics((stats) -> stats.started(2).aborted(1).failed(1).succeeded(0));
	}

	@Test
	void in_progress_feature_whose_base_class_cleanup_fails_is_aborted_while_other_features_fail() {
		execute("sh.stubborn.contract.verifier.inprogress.spock.FailingBaseCleanupFixture")
			.assertStatistics((stats) -> stats.started(2).aborted(1).failed(1).succeeded(0));
	}

	@Test
	void only_the_failing_iteration_of_a_data_driven_in_progress_feature_is_aborted() {
		execute("sh.stubborn.contract.verifier.inprogress.spock.DataDrivenFixture")
			.assertStatistics((stats) -> stats.aborted(1).failed(0));
	}

	@Test
	void failing_feature_without_the_annotation_still_fails() {
		execute("sh.stubborn.contract.verifier.inprogress.spock.NotInProgressFixture")
			.assertStatistics((stats) -> stats.started(1).aborted(0).failed(1).succeeded(0));
	}

	private static Events execute(String specification) {
		return EngineTestKit.engine("spock")
			.selectors(DiscoverySelectors.selectClass(specification))
			.execute()
			.testEvents();
	}

}
