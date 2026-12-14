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

package sh.stubborn.contract.verifier.inprogress.spock

import spock.lang.Specification

// Run only through InProgressExtensionTests: the names match none of the surefire
// includes, so the build never runs these deliberately failing features directly.

class FailingThenFixture extends Specification {

	@InProgress
	def validate_contract() {
		given:
			def status = 500
		expect:
			status == 200
	}

}

class ThrowingWhenFixture extends Specification {

	@InProgress
	def validate_contract() {
		when:
			throw new IllegalStateException("not implemented yet")
		then:
			noExceptionThrown()
	}

}

class PassingFixture extends Specification {

	@InProgress
	def validate_contract() {
		expect:
			1 == 1
	}

}

class DataDrivenFixture extends Specification {

	@InProgress
	def validate_contract() {
		expect:
			status == 200
		where:
			status << [200, 500]
	}

}

abstract class FailingSetupBase extends Specification {

	def setup() {
		throw new IllegalStateException("base class setup failed")
	}

}

class FailingBaseSetupFixture extends FailingSetupBase {

	@InProgress
	def validate_contract() {
		expect:
			1 == 1
	}

	def validate_other_contract() {
		expect:
			1 == 1
	}

}

abstract class FailingCleanupBase extends Specification {

	def cleanup() {
		throw new IllegalStateException("base class cleanup failed")
	}

}

class FailingBaseCleanupFixture extends FailingCleanupBase {

	@InProgress
	def validate_contract() {
		expect:
			1 == 1
	}

	def validate_other_contract() {
		expect:
			1 == 1
	}

}

class NotInProgressFixture extends Specification {

	def validate_contract() {
		expect:
			1 == 2
	}

}
