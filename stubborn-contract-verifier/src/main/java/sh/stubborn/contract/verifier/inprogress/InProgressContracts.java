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

package sh.stubborn.contract.verifier.inprogress;

/**
 * Shared by the JUnit 5, TestNG and Spock support, so a contract that is not met yet is
 * reported the same way whatever the test framework.
 *
 * @author Jakub Havlik
 * @since 0.2.6
 */
public final class InProgressContracts {

	private InProgressContracts() {
	}

	/**
	 * The reason an in progress test reports when its contract is not met yet.
	 * @param testName the name of the generated test method or feature
	 * @return the reason, naming the test
	 */
	public static String notMetYet(String testName) {
		return "In progress contract [" + testName + "] is not met yet";
	}

}
