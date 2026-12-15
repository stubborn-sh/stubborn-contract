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

import org.apache.maven.execution.MavenSession;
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
		MavenProject project = new MavenProject();
		project.getBuild().setDirectory(directory.resolve("target").toString());
		given(this.session.getCurrentProject()).willReturn(project);
		given(this.session.getGoals()).willReturn(List.of("test"));
		PluginDescriptor pluginDescriptor = new PluginDescriptor();
		pluginDescriptor.setArtifactId("stubborn-contract-maven-plugin");
		MojoDescriptor mojoDescriptor = new MojoDescriptor();
		mojoDescriptor.setPluginDescriptor(pluginDescriptor);
		mojoDescriptor.setGoal("generateTests");
		given(this.mojoExecution.getMojoDescriptor()).willReturn(mojoDescriptor);
		given(this.mojoExecution.getExecutionId()).willReturn("default");
		writeContracts();
	}

	@Test
	void should_mark_that_input_files_have_changed_when_goal_clean_was_called() throws Exception {
		successfulRun();
		given(this.session.getGoals()).willReturn(List.of("clean", "install"));

		then(successfulRun()).isTrue();
	}

	@Test
	void should_mark_that_input_files_have_not_changed_after_a_run_with_goal_clean() throws Exception {
		given(this.session.getGoals()).willReturn(List.of("clean", "install"));
		successfulRun();
		given(this.session.getGoals()).willReturn(List.of("install"));

		then(successfulRun()).isFalse();
	}

	@Test
	void should_mark_that_input_files_have_changed_when_the_input_directory_is_missing() throws Exception {
		deleteContracts();
		Files.delete(this.contracts);

		then(successfulRun()).isTrue();
		given(this.session.getGoals()).willReturn(List.of("clean", "install"));
		then(successfulRun()).isTrue();
	}

	@Test
	void should_mark_that_input_files_have_changed_and_record_nothing_when_not_incremental() throws Exception {
		ChangeDetector notIncremental = new ChangeDetector(false, this.contracts.toFile(), this.mojoExecution,
				this.session);
		notIncremental.markUpToDate();

		then(notIncremental.changeDetected()).isTrue();
		then(changeDetector().changeDetected()).isTrue();
	}

	@Test
	void should_mark_that_input_files_have_changed_on_the_first_run() throws Exception {
		then(successfulRun()).isTrue();
	}

	@Test
	void should_mark_that_input_files_have_not_changed_when_run_again() throws Exception {
		successfulRun();

		then(successfulRun()).isFalse();
	}

	@Test
	void should_keep_reporting_a_change_until_the_run_is_marked_up_to_date() throws Exception {
		then(changeDetector().changeDetected()).isTrue();
		then(changeDetector().changeDetected()).isTrue();
	}

	@Test
	void should_mark_that_input_files_have_changed_when_a_file_was_edited() throws Exception {
		successfulRun();
		Files.writeString(this.contracts.resolve("first.yml"), "edited");

		then(successfulRun()).isTrue();
		then(successfulRun()).isFalse();
	}

	@Test
	void should_mark_that_input_files_have_changed_when_a_file_was_added() throws Exception {
		successfulRun();
		Files.writeString(this.contracts.resolve("third.yml"), "third");

		then(successfulRun()).isTrue();
	}

	@Test
	void should_mark_that_input_files_have_changed_when_a_file_was_removed() throws Exception {
		successfulRun();
		Files.delete(this.contracts.resolve("second.yml"));

		then(successfulRun()).isTrue();
	}

	@Test
	void should_mark_that_input_files_have_changed_when_a_file_was_renamed() throws Exception {
		successfulRun();
		Files.move(this.contracts.resolve("second.yml"), this.contracts.resolve("renamed.yml"));

		then(successfulRun()).isTrue();
	}

	@Test
	void should_mark_that_input_files_have_changed_when_there_are_no_input_files() throws Exception {
		successfulRun();
		deleteContracts();

		then(successfulRun()).isTrue();
		then(successfulRun()).isTrue();
	}

	@Test
	void should_mark_that_input_files_have_changed_when_they_come_back_after_a_run_without_input_files()
			throws Exception {
		successfulRun();
		deleteContracts();
		successfulRun();
		writeContracts();

		then(successfulRun()).isTrue();
	}

	private ChangeDetector changeDetector() throws MojoExecutionException {
		return new ChangeDetector(true, this.contracts.toFile(), this.mojoExecution, this.session);
	}

	/**
	 * A run whose generation succeeded.
	 * @return whether the input files had changed
	 */
	private boolean successfulRun() throws MojoExecutionException {
		ChangeDetector changeDetector = changeDetector();
		changeDetector.markUpToDate();
		return changeDetector.changeDetected();
	}

	private void writeContracts() throws Exception {
		Files.writeString(this.contracts.resolve("first.yml"), "first");
		Files.writeString(this.contracts.resolve("second.yml"), "second");
	}

	private void deleteContracts() throws Exception {
		Files.delete(this.contracts.resolve("first.yml"));
		Files.delete(this.contracts.resolve("second.yml"));
	}

}
