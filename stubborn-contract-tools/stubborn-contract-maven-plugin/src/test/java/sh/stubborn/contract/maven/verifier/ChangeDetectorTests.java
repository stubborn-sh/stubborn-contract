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

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Build;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.descriptor.MojoDescriptor;
import org.apache.maven.plugin.descriptor.PluginDescriptor;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.BDDMockito;

import static org.assertj.core.api.BDDAssertions.then;
import static org.mockito.BDDMockito.given;

class ChangeDetectorTests {

	private Path contracts;

	private final MavenSession session = BDDMockito.mock(MavenSession.class);

	private final MojoExecution mojoExecution = BDDMockito.mock(MojoExecution.class);

	@BeforeEach
	void setUp(@TempDir Path directory) throws Exception {
		this.contracts = Files.createDirectory(directory.resolve("contracts"));
		Build build = new Build();
		build.setDirectory(directory.resolve("target").toString());
		MavenProject project = new MavenProject();
		project.setBuild(build);
		given(this.session.getCurrentProject()).willReturn(project);
		given(this.session.getGoals()).willReturn(List.of("test"));
		PluginDescriptor pluginDescriptor = new PluginDescriptor();
		pluginDescriptor.setArtifactId("stubborn-contract-maven-plugin");
		MojoDescriptor mojoDescriptor = new MojoDescriptor();
		mojoDescriptor.setPluginDescriptor(pluginDescriptor);
		mojoDescriptor.setGoal("generateTests");
		given(this.mojoExecution.getMojoDescriptor()).willReturn(mojoDescriptor);
		given(this.mojoExecution.getExecutionId()).willReturn("default");
		Files.writeString(this.contracts.resolve("first.yml"), "first");
		Files.writeString(this.contracts.resolve("second.yml"), "second");
	}

	@Test
	void should_mark_that_input_files_have_changed_when_goal_clean_was_called() throws MojoExecutionException {
		given(this.session.getGoals()).willReturn(Arrays.asList("clean", "install"));

		then(ChangeDetector.inputFilesChangeDetected(new File("."), this.mojoExecution, this.session)).isTrue();
	}

	@Test
	void should_mark_that_input_files_have_changed_on_the_first_run() throws Exception {
		then(changeDetected()).isTrue();
	}

	@Test
	void should_mark_that_input_files_have_not_changed_when_run_again() throws Exception {
		changeDetected();

		then(changeDetected()).isFalse();
	}

	@Test
	void should_mark_that_input_files_have_changed_when_a_file_was_edited() throws Exception {
		changeDetected();
		Files.writeString(this.contracts.resolve("first.yml"), "edited");

		then(changeDetected()).isTrue();
		then(changeDetected()).isFalse();
	}

	@Test
	void should_mark_that_input_files_have_changed_when_a_file_was_added() throws Exception {
		changeDetected();
		Files.writeString(this.contracts.resolve("third.yml"), "third");

		then(changeDetected()).isTrue();
	}

	@Test
	void should_mark_that_input_files_have_changed_when_a_file_was_removed() throws Exception {
		changeDetected();
		Files.delete(this.contracts.resolve("second.yml"));

		then(changeDetected()).isTrue();
	}

	@Test
	void should_mark_that_input_files_have_changed_when_a_file_was_renamed() throws Exception {
		changeDetected();
		Files.move(this.contracts.resolve("second.yml"), this.contracts.resolve("renamed.yml"));

		then(changeDetected()).isTrue();
	}

	@Test
	void should_mark_that_input_files_have_changed_when_there_are_no_input_files() throws Exception {
		Files.delete(this.contracts.resolve("first.yml"));
		Files.delete(this.contracts.resolve("second.yml"));
		changeDetected();

		then(changeDetected()).isTrue();
	}

	private boolean changeDetected() throws MojoExecutionException {
		return ChangeDetector.inputFilesChangeDetected(this.contracts.toFile(), this.mojoExecution, this.session);
	}

}
