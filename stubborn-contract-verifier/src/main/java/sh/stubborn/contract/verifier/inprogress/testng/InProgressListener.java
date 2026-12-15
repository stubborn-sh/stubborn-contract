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

import org.testng.IInvokedMethod;
import org.testng.IInvokedMethodListener;
import org.testng.ITestResult;
import org.testng.SkipException;
import sh.stubborn.contract.verifier.inprogress.InProgressContracts;

/**
 * Turns a failure of a test marked {@link InProgress} into a skip, with a
 * {@link SkipException} carrying the original failure as its cause. Registered by the
 * generated test class through {@code @Listeners}. Listeners called after this one see
 * the skip.
 *
 * @author Jakub Havlik
 * @since 0.2.6
 */
public class InProgressListener implements IInvokedMethodListener {

	@Override
	public void afterInvocation(IInvokedMethod method, ITestResult testResult) {
		if (testResult.getStatus() == ITestResult.FAILURE && inProgress(method)) {
			testResult.setThrowable(new SkipException(
					InProgressContracts.notMetYet(method.getTestMethod().getMethodName()), testResult.getThrowable()));
			testResult.setStatus(ITestResult.SKIP);
		}
	}

	private static boolean inProgress(IInvokedMethod method) {
		return method.getTestMethod().getConstructorOrMethod().getMethod().isAnnotationPresent(InProgress.class);
	}

}
