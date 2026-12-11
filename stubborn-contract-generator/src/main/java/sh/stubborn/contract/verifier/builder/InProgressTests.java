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

import org.jspecify.annotations.Nullable;
import sh.stubborn.contract.verifier.config.ContractVerifierConfigProperties;
import sh.stubborn.contract.verifier.config.TestFramework;
import sh.stubborn.contract.verifier.file.ContractMetadata;
import sh.stubborn.contract.verifier.file.SingleContractMetadata;

/**
 * Decides how a test generated from an in progress contract is emitted: disabled (the
 * default), or run leniently when {@code runInProgressTests} is set, so that a failure
 * aborts the test instead of failing the build. An ignored contract stays disabled either
 * way.
 *
 * @author Tim Ysewyn
 * @since 0.2.6
 */
final class InProgressTests {

	private static final String JUNIT5_ABORT = "org.opentest4j.TestAbortedException";

	private static final String TESTNG_SKIP = "org.testng.SkipException";

	private InProgressTests() {
	}

	static boolean disabled(SingleContractMetadata contract, ContractVerifierConfigProperties properties) {
		return contract.isIgnored() || (contract.isInProgress() && !runsLeniently(contract, properties));
	}

	static boolean disabled(ContractMetadata contract, ContractVerifierConfigProperties properties) {
		return contract.isIgnored() || contract.getConvertedContractWithMetadata()
			.stream()
			.anyMatch((singleContract) -> disabled(singleContract, properties));
	}

	/**
	 * The fully qualified exception a lenient in progress test throws to report a failure
	 * as aborted, or {@code null} when the test is not run leniently.
	 * @param contract the contract the test is generated from
	 * @param properties the plugin configuration
	 * @return the exception type, or {@code null}
	 */
	static @Nullable String abortException(SingleContractMetadata contract,
			ContractVerifierConfigProperties properties) {
		if (!runsLeniently(contract, properties)) {
			return null;
		}
		return (properties.getTestFramework() == TestFramework.JUNIT5) ? JUNIT5_ABORT : TESTNG_SKIP;
	}

	// Spock and CUSTOM stay disabled: Spock's then: conditions only assert at the top
	// level of the block, so its body cannot be wrapped. TestGenerator rejects the
	// switch for them up front.
	private static boolean runsLeniently(SingleContractMetadata contract, ContractVerifierConfigProperties properties) {
		TestFramework framework = properties.getTestFramework();
		return properties.isRunInProgressTests() && contract.isInProgress() && !contract.isIgnored()
				&& (framework == TestFramework.JUNIT5 || framework == TestFramework.TESTNG);
	}

}
