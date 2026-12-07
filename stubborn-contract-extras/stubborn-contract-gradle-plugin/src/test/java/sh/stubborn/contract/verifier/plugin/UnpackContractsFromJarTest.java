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
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.BDDAssertions.then;

/**
 * Tests for
 * <a href="https://github.com/stubborn-sh/stubborn-contract/issues/285">#285</a>:
 * resolving and unpacking contracts directly from JAR archives via the built-in
 * {@code contractStubs} configuration and {@code contractsFromJar} DSL with the Gradle
 * configuration cache enabled.
 */
class UnpackContractsFromJarTest extends ContractVerifierIntegrationTest {

	@Test
	@DisplayName("should unpack only matching service contracts from a multi-service stubs jar with configuration cache")
	void shouldUnpackFilteredServiceContractsFromMultiServiceStubsJar() throws IOException {
		File root = getTestProjectDir();
		Path stubsJar = root.toPath().resolve("libs/platform-api-1.0.0-stubs.jar");
		createStubsJar(stubsJar,
				Map.of("META-INF/com.example/platform-api/1.0.0/contracts/orders-service/getOrder.yml",
						"request:\n  method: GET\n  url: /orders/1\nresponse:\n  status: 200\n",
						"META-INF/com.example/platform-api/1.0.0/contracts/inventory-service/getInventory.yml",
						"request:\n  method: GET\n  url: /inventory/1\nresponse:\n  status: 200\n",
						"META-INF/com.example/platform-api/1.0.0/mappings/orders-service/getOrder.json", "{}"));

		write(root.toPath().resolve("settings.gradle"), "rootProject.name = 'orders-service'\n");
		write(root.toPath().resolve("gradle.properties"),
				"org.gradle.configuration-cache=true\n" + "org.gradle.configuration-cache.problems=fail\n");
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

				dependencies {
					contractStubs files('libs/platform-api-1.0.0-stubs.jar')
				}

				contracts {
					testFramework = sh.stubborn.contract.verifier.config.TestFramework.JUNIT5
					testMode = sh.stubborn.contract.verifier.config.TestMode.EXPLICIT
					contractsFromJar {
						include('META-INF/*/*/*/contracts/orders-service/**')
					}
				}
				""".formatted(System.getProperty("stubbornVersion")));

		BuildResult firstRun = run("generateContractTests", "--stacktrace");

		validateTasksOutcome(firstRun, TaskOutcome.SUCCESS, "unpackContractStubs", "copyContracts",
				"generateContractTests");
		then(firstRun.getOutput()).contains("Configuration cache entry stored");
		then(generatedTestFileNames(root)).containsExactly("Orders_serviceTest.java");

		BuildResult secondRun = run("generateContractTests", "--stacktrace");
		then(secondRun.getOutput()).contains("Configuration cache entry reused");
	}

	@Test
	@DisplayName("should unpack all contracts automatically when a stubs jar is added to contractStubs")
	void shouldUnpackAllContractsWhenStubsJarAddedToContractStubs() throws IOException {
		File root = getTestProjectDir();
		Path stubsJar = root.toPath().resolve("libs/orders-api-1.0.0-stubs.jar");
		createStubsJar(stubsJar, Map.of("META-INF/com.example/orders-api/1.0.0/contracts/orders/getOrder.yml",
				"request:\n  method: GET\n  url: /orders/1\nresponse:\n  status: 200\n"));

		write(root.toPath().resolve("settings.gradle"), "rootProject.name = 'orders-service'\n");
		write(root.toPath().resolve("gradle.properties"),
				"org.gradle.configuration-cache=true\n" + "org.gradle.configuration-cache.problems=fail\n");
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

				dependencies {
					contractStubs files('libs/orders-api-1.0.0-stubs.jar')
				}

				contracts {
					testFramework = sh.stubborn.contract.verifier.config.TestFramework.JUNIT5
					testMode = sh.stubborn.contract.verifier.config.TestMode.EXPLICIT
				}
				""".formatted(System.getProperty("stubbornVersion")));

		BuildResult result = run("generateContractTests", "--stacktrace");

		validateTasksOutcome(result, TaskOutcome.SUCCESS, "unpackContractStubs", "copyContracts",
				"generateContractTests");
		then(result.getOutput()).contains("Configuration cache entry stored");
		then(generatedTestFileNames(root)).containsExactly("OrdersTest.java");
	}

	@Test
	@DisplayName("should support custom archives, exclude patterns, and custom stripPathPrefix")
	void shouldSupportCustomArchivesExcludesAndStripPathPrefix() throws IOException {
		File root = getTestProjectDir();
		Path customArchive = root.toPath().resolve("libs/custom-contracts.zip");
		createStubsJar(customArchive,
				Map.of("specs/v1/billing/createInvoice.yml",
						"request:\n  method: POST\n  url: /invoices\nresponse:\n  status: 201\n",
						"specs/v1/billing/deprecated.yml",
						"request:\n  method: GET\n  url: /invoices/legacy\nresponse:\n  status: 200\n"));

		write(root.toPath().resolve("settings.gradle"), "rootProject.name = 'billing-service'\n");
		write(root.toPath().resolve("gradle.properties"),
				"org.gradle.configuration-cache=true\n" + "org.gradle.configuration-cache.problems=fail\n");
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
					contractsFromJar {
						archives.setFrom(files('libs/custom-contracts.zip'))
						include('specs/v1/**')
						exclude('**/deprecated.yml')
						stripPathPrefix = 'specs/v1/'
					}
				}
				""".formatted(System.getProperty("stubbornVersion")));

		BuildResult result = run("generateContractTests", "--stacktrace");

		validateTasksOutcome(result, TaskOutcome.SUCCESS, "unpackContractStubs", "copyContracts",
				"generateContractTests");
		then(result.getOutput()).contains("Configuration cache entry stored");
		List<Path> generatedTests = generatedTestFiles(root);
		then(generatedTests).extracting(p -> p.getFileName().toString()).containsExactly("BillingTest.java");
		then(Files.readString(generatedTests.get(0))).contains("validate_createInvoice").doesNotContain("deprecated");
	}

	private static void createStubsJar(Path jarPath, Map<String, String> entries) throws IOException {
		Files.createDirectories(jarPath.getParent());
		try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jarPath))) {
			for (Map.Entry<String, String> entry : entries.entrySet()) {
				out.putNextEntry(new JarEntry(entry.getKey()));
				out.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
				out.closeEntry();
			}
		}
	}

	private static List<String> generatedTestFileNames(File root) throws IOException {
		return generatedTestFiles(root).stream().map(p -> p.getFileName().toString()).toList();
	}

	private static List<Path> generatedTestFiles(File root) throws IOException {
		Path generatedSources = root.toPath().resolve("build/generated-test-sources/contractTest");
		if (!Files.exists(generatedSources)) {
			return List.of();
		}
		try (var paths = Files.walk(generatedSources)) {
			return paths.filter(Files::isRegularFile).toList();
		}
	}

	private static void write(Path path, String content) throws IOException {
		Files.createDirectories(path.getParent());
		Files.writeString(path, content, StandardCharsets.UTF_8);
	}

}
