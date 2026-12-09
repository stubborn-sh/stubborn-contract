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

package sh.stubborn.contract.verifier.plugin;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.BDDAssertions.then;

/**
 * Regression test for
 * <a href="https://github.com/stubborn-sh/stubborn-contract/issues/286">#286</a>:
 * {@code generateContractTests} must remove stale generated test classes when contracts
 * are removed, without requiring a manual {@code clean} task, and while remaining
 * compatible with the Gradle configuration cache.
 */
class GenerateContractTestsRemovesStaleOutputsTest extends ContractVerifierIntegrationTest {

	@Test
	@DisplayName("should remove stale generated test sources when a contract is deleted")
	void shouldRemoveStaleGeneratedTestSourcesWhenContractDeleted() throws IOException {
		File root = getTestProjectDir();
		write(root.toPath().resolve("settings.gradle"), "rootProject.name = 'stale-contracts'\n");
		write(root.toPath().resolve("gradle.properties"),
				"org.gradle.configuration-cache=true\n" + "org.gradle.configuration-cache.problems=fail\n");
		Path ordersContract = root.toPath().resolve("src/contractTest/resources/contracts/orders/getOrder.yml");
		Path inventoryContract = root.toPath()
			.resolve("src/contractTest/resources/contracts/inventory/getInventory.yml");
		write(ordersContract, "request:\n  method: GET\n  url: /orders/1\nresponse:\n  status: 200\n");
		write(inventoryContract, "request:\n  method: GET\n  url: /inventory/1\nresponse:\n  status: 200\n");
		write(root.toPath().resolve("build.gradle"), """
				plugins {
					id 'java'
					id 'sh.stubborn.contract'
				}

				repositories {
					mavenLocal()
					mavenCentral()
				}

				configurations.configureEach {
					resolutionStrategy.eachDependency {
						if (requested.group == 'sh.stubborn') {
							useVersion('%s')
						}
					}
				}

				contracts {
					testFramework = sh.stubborn.contract.verifier.config.TestFramework.JUNIT5
					testMode = sh.stubborn.contract.verifier.config.TestMode.EXPLICIT
				}
				""".formatted(System.getProperty("stubbornVersion")));

		BuildResult firstRun = run("generateContractTests", "--stacktrace");

		validateTasksOutcome(firstRun, TaskOutcome.SUCCESS, "copyContracts", "generateContractTests");
		then(firstRun.getOutput()).contains("Configuration cache entry stored");
		then(generatedTestFileNames(root)).containsExactlyInAnyOrder("OrdersTest.java", "InventoryTest.java");

		Files.delete(inventoryContract);

		BuildResult secondRun = run("generateContractTests", "--stacktrace");

		validateTasksOutcome(secondRun, TaskOutcome.SUCCESS, "copyContracts", "generateContractTests");
		then(secondRun.getOutput()).contains("Configuration cache entry reused");
		then(generatedTestFileNames(root)).containsExactly("OrdersTest.java");
	}

	private static List<String> generatedTestFileNames(File root) throws IOException {
		Path generatedSources = root.toPath().resolve("build/generated-test-sources/contractTest");
		if (!Files.exists(generatedSources)) {
			return List.of();
		}
		try (var paths = Files.walk(generatedSources)) {
			return paths.filter(Files::isRegularFile).map(p -> p.getFileName().toString()).toList();
		}
	}

	private static void write(Path path, String content) throws IOException {
		Files.createDirectories(path.getParent());
		Files.writeString(path, content, StandardCharsets.UTF_8);
	}

}
