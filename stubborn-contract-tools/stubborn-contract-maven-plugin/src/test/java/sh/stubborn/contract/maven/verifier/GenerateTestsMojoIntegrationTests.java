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

package sh.stubborn.contract.maven.verifier;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.apache.maven.api.plugin.testing.Basedir;
import org.apache.maven.api.plugin.testing.InjectMojo;
import org.apache.maven.api.plugin.testing.MojoExtension;
import org.apache.maven.model.Resource;
import org.apache.maven.plugin.logging.Log;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.BDDAssertions.then;
import static org.assertj.core.api.BDDAssertions.thenThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class GenerateTestsMojoIntegrationTests extends AbstractMojoIntegrationTests {

	private static final String GENERATED_SOURCES = "generated-test-sources/contracts";

	private static final String GENERATED_RESOURCES = "generated-test-resources/contracts";

	@Test
	@InjectMojo(goal = "generateTests", pom = "pom.xml")
	@Basedir("src/test/projects/basic")
	void shouldGenerateTestsFromContracts(GenerateTestsMojo mojo) throws Exception {
		Path targetDir = prepareTargetDir(mojo);

		mojo.execute();

		Path generatedSources = targetDir.resolve(GENERATED_SOURCES);
		then(Files.exists(generatedSources)).isTrue();
		then(Files.exists(targetDir.resolve(GENERATED_RESOURCES))).isTrue();
		List<Path> generatedJava = filesEndingWith(generatedSources, ".java");
		then(generatedJava).isNotEmpty();
		then(Files.readString(generatedJava.get(0))).contains("/users");
		MavenProject project = (MavenProject) MojoExtension.getVariableValueFromObject(mojo, "project");
		then(project.getTestCompileSourceRoots()).contains(generatedSources.toString());
	}

	@Test
	@InjectMojo(goal = "generateTests", pom = "pom.xml")
	@Basedir("src/test/projects/avro-contracts-properties")
	void shouldGenerateTypedAvroAssertionsWhenTurnedOnInContractsProperties(GenerateTestsMojo mojo) throws Exception {
		Path targetDir = prepareTargetDir(mojo);

		mojo.execute();

		List<Path> generatedJava = filesEndingWith(targetDir.resolve(GENERATED_SOURCES), ".java");
		then(Files.readString(generatedJava.get(0)))
			.contains("readWith(fileToBytes(this, \"order_created_reader_schema.avsc\"))")
			.doesNotContain("assertThatJson");
		then(filesEndingWith(targetDir.resolve(GENERATED_RESOURCES), "order_created_reader_schema.avsc")).hasSize(1);
	}

	@Test
	@InjectMojo(goal = "generateTests", pom = "pom.xml")
	@Basedir("src/test/projects/basic")
	void shouldKeepGeneratedTestsInTheTestSourcesWhenNothingChanged(GenerateTestsMojo mojo) throws Exception {
		Path targetDir = prepareTargetDir(mojo);
		MojoExtension.setVariableValueToObject(mojo, "incrementalContractTests", true);
		Log log = mock(Log.class);
		mojo.setLog(log);
		mojo.execute();

		// the next Maven invocation starts from a fresh project model
		setupBuildPaths(mojo, targetDir);
		mojo.execute();

		verify(log).info("Nothing to generate - all classes are up to date");
		MavenProject project = (MavenProject) MojoExtension.getVariableValueFromObject(mojo, "project");
		then(project.getTestCompileSourceRoots()).contains(targetDir.resolve(GENERATED_SOURCES).toString());
		then(project.getTestResources()).extracting(Resource::getDirectory)
			.contains(targetDir.resolve(GENERATED_RESOURCES).toString());
	}

	@Test
	@InjectMojo(goal = "generateTests", pom = "pom.xml")
	@Basedir("src/test/projects/basic")
	void shouldRegenerateTestsWhenContractContentChanged(GenerateTestsMojo mojo, @TempDir Path contracts)
			throws Exception {
		Path targetDir = prepareTargetDir(mojo);
		MojoExtension.setVariableValueToObject(mojo, "incrementalContractTests", true);
		Path contract = contracts.resolve("Sample.groovy");
		Files.copy(Path.of(MojoExtension.getBasedir(), "src/test/resources/contracts/Sample.groovy"), contract);
		MojoExtension.setVariableValueToObject(mojo, "contractsDirectory", contracts.toFile());
		mojo.execute();

		Files.writeString(contract, Files.readString(contract).replace("/users/john", "/users/jane"));
		setupBuildPaths(mojo, targetDir);
		mojo.execute();

		List<Path> generatedJava = filesEndingWith(targetDir.resolve(GENERATED_SOURCES), ".java");
		then(Files.readString(generatedJava.get(0))).contains("/users/jane").doesNotContain("/users/john");
	}

	@Test
	@InjectMojo(goal = "generateTests", pom = "pom.xml")
	@Basedir("src/test/projects/basic")
	void shouldRegenerateTestsWhenTheGenerationFailedOnTheSameContracts(GenerateTestsMojo mojo, @TempDir Path contracts)
			throws Exception {
		Path targetDir = prepareTargetDir(mojo);
		MojoExtension.setVariableValueToObject(mojo, "incrementalContractTests", true);
		Files.writeString(contracts.resolve("in-progress.yml"), """
				inProgress: true
				request:
				  method: GET
				  url: /users/john
				response:
				  status: 200
				""");
		MojoExtension.setVariableValueToObject(mojo, "contractsDirectory", contracts.toFile());
		thenThrownBy(mojo::execute).hasMessageContaining("In progress contracts found");

		// the contracts stay the same, the build is fixed by the plugin configuration
		MojoExtension.setVariableValueToObject(mojo, "failOnInProgress", false);
		setupBuildPaths(mojo, targetDir);
		mojo.execute();

		Path generatedSources = targetDir.resolve(GENERATED_SOURCES);
		then(Files.exists(generatedSources)).isTrue();
		then(filesEndingWith(generatedSources, ".java")).isNotEmpty();
	}

	private Path prepareTargetDir(GenerateTestsMojo mojo) throws Exception {
		Path targetDir = Path.of(MojoExtension.getBasedir()).resolve("target");
		deleteDirectoryIfExists(targetDir);
		Files.createDirectories(targetDir);
		setupBuildPaths(mojo, targetDir);
		MojoExtension.setVariableValueToObject(mojo, "generatedTestSourcesDir",
				targetDir.resolve(GENERATED_SOURCES).toFile());
		MojoExtension.setVariableValueToObject(mojo, "generatedTestResourcesDir",
				targetDir.resolve(GENERATED_RESOURCES).toFile());
		MojoExtension.setVariableValueToObject(mojo, "incrementalContractTests", false);
		return targetDir;
	}

	private static List<Path> filesEndingWith(Path directory, String suffix) throws Exception {
		try (Stream<Path> paths = Files.walk(directory)) {
			return paths.filter((path) -> path.toString().endsWith(suffix)).toList();
		}
	}

}
