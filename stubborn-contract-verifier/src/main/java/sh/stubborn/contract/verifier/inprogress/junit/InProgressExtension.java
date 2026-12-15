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

import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.LifecycleMethodExecutionExceptionHandler;
import org.junit.jupiter.api.extension.TestExecutionExceptionHandler;
import org.opentest4j.TestAbortedException;
import sh.stubborn.contract.verifier.inprogress.InProgressContracts;

/**
 * Rethrows any failure of a test marked {@link InProgress} as a
 * {@link TestAbortedException}, with the original failure as its cause. Covers the test
 * itself and its {@code @BeforeEach} and {@code @AfterEach} methods, which are typically
 * declared by the base class of the generated test.
 *
 * @author Jakub Havlik
 * @since 0.2.6
 */
public class InProgressExtension implements TestExecutionExceptionHandler, LifecycleMethodExecutionExceptionHandler {

	@Override
	public void handleTestExecutionException(ExtensionContext context, Throwable throwable) {
		throw aborted(context, throwable);
	}

	@Override
	public void handleBeforeEachMethodExecutionException(ExtensionContext context, Throwable throwable) {
		throw aborted(context, throwable);
	}

	@Override
	public void handleAfterEachMethodExecutionException(ExtensionContext context, Throwable throwable) {
		throw aborted(context, throwable);
	}

	private static TestAbortedException aborted(ExtensionContext context, Throwable throwable) {
		return new TestAbortedException(InProgressContracts.notMetYet(context.getRequiredTestMethod().getName()),
				throwable);
	}

}
