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
import java.util.Properties;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.descriptor.MojoDescriptor;
import org.apache.maven.plugin.descriptor.Parameter;
import org.apache.maven.plugin.descriptor.PluginDescriptor;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.BDDMockito;

import static org.assertj.core.api.BDDAssertions.then;
import static org.mockito.BDDMockito.given;

class ChangeDetectorTests {

	private Path projectDirectory;

	private Path contracts;

	private Path output;

	private final Properties userProperties = new Properties();

	private final PluginDescriptor pluginDescriptor = new PluginDescriptor();

	private final MavenSession session = BDDMockito.mock(MavenSession.class);

	private final MojoExecution mojoExecution = BDDMockito.mock(MojoExecution.class);

	@BeforeEach
	void setUp(@TempDir Path directory) throws Exception {
		this.projectDirectory = directory;
		this.contracts = Files.createDirectory(directory.resolve("contracts"));
		this.output = Files.createDirectory(directory.resolve("output"));
		Files.writeString(this.output.resolve("generated.txt"), "generated");
		MavenProject project = new MavenProject();
		project.getBuild().setDirectory(directory.resolve("target").toString());
		given(this.session.getCurrentProject()).willReturn(project);
		given(this.session.getGoals()).willReturn(List.of("test"));
		given(this.session.getUserProperties()).willReturn(this.userProperties);
		given(this.session.getSystemProperties()).willReturn(new Properties());
		this.pluginDescriptor.setArtifactId("stubborn-contract-maven-plugin");
		this.pluginDescriptor.setVersion("1.0.0");
		MojoDescriptor mojoDescriptor = new MojoDescriptor();
		mojoDescriptor.setPluginDescriptor(this.pluginDescriptor);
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
		ChangeDetector notIncremental = new ChangeDetector(false, this.contracts.toFile(), this.output.toFile(),
				this.mojoExecution, this.session);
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

	@Test
	void should_mark_that_input_files_have_changed_when_the_plugin_configuration_changed() throws Exception {
		Xpp3Dom configuration = configuration("baseClassForTests", "com.example.FirstBase");
		given(this.mojoExecution.getConfiguration()).willReturn(configuration);
		successfulRun();
		configuration.getChild("baseClassForTests").setValue("com.example.SecondBase");

		then(successfulRun()).isTrue();
		then(successfulRun()).isFalse();
	}

	@Test
	void should_mark_that_input_files_have_changed_when_a_property_used_in_the_configuration_changed()
			throws Exception {
		given(this.mojoExecution.getConfiguration())
			.willReturn(configuration("packageWithBaseClasses", "${packageWithBaseClasses}"));
		this.userProperties.setProperty("packageWithBaseClasses", "com.example.first");
		successfulRun();
		this.userProperties.setProperty("packageWithBaseClasses", "com.example.second");

		then(successfulRun()).isTrue();
		then(successfulRun()).isFalse();
	}

	@Test
	void should_mark_that_input_files_have_changed_when_the_plugin_version_changed() throws Exception {
		successfulRun();
		this.pluginDescriptor.setVersion("1.0.1");

		then(successfulRun()).isTrue();
	}

	@Test
	void should_mark_that_input_files_have_changed_when_the_output_is_missing() throws Exception {
		successfulRun();
		Files.delete(this.output.resolve("generated.txt"));
		Files.delete(this.output);

		then(successfulRun()).isTrue();
	}

	@Test
	void should_mark_that_input_files_have_changed_when_the_output_directory_is_empty() throws Exception {
		successfulRun();
		Files.delete(this.output.resolve("generated.txt"));

		then(successfulRun()).isTrue();
	}

	@Test
	void should_mark_that_input_files_have_not_changed_when_only_a_password_changed() throws Exception {
		Xpp3Dom configuration = configuration("contractsRepositoryPassword", "first");
		given(this.mojoExecution.getConfiguration()).willReturn(configuration);
		successfulRun();
		configuration.getChild("contractsRepositoryPassword").setValue("second");

		then(successfulRun()).isFalse();
	}

	@Test
	void should_mark_that_input_files_have_not_changed_when_only_a_parameter_that_is_not_editable_changed()
			throws Exception {
		Parameter projectFinalName = new Parameter();
		projectFinalName.setName("projectFinalName");
		projectFinalName.setEditable(false);
		this.mojoExecution.getMojoDescriptor().addParameter(projectFinalName);
		Xpp3Dom configuration = configuration("projectFinalName", "first");
		given(this.mojoExecution.getConfiguration()).willReturn(configuration);
		successfulRun();
		configuration.getChild("projectFinalName").setValue("second");

		then(successfulRun()).isFalse();
	}

	@Test
	void should_mark_that_input_files_have_changed_when_content_moves_from_one_file_to_another() throws Exception {
		Files.writeString(this.contracts.resolve("first.yml"), "X");
		Files.writeString(this.contracts.resolve("second.yml"), "Y");
		successfulRun();
		Files.writeString(this.contracts.resolve("first.yml"), "Xsecond.yml\0Y");
		Files.delete(this.contracts.resolve("second.yml"));

		then(successfulRun()).isTrue();
	}

	@Test
	void should_ignore_files_of_version_control_and_of_the_operating_system() throws Exception {
		successfulRun();
		Files.writeString(this.contracts.resolve(".DS_Store"), "finder");
		Files.createDirectory(this.contracts.resolve(".git"));
		Files.writeString(this.contracts.resolve(".git/HEAD"), "ref: refs/heads/main");

		then(successfulRun()).isFalse();
	}

	@Test
	void should_ignore_the_build_directory_inside_the_input_directory() throws Exception {
		successfulRun(this.projectDirectory);

		then(successfulRun(this.projectDirectory)).isFalse();
	}

	private ChangeDetector changeDetector() throws MojoExecutionException {
		return changeDetector(this.contracts);
	}

	private ChangeDetector changeDetector(Path inputDirectory) throws MojoExecutionException {
		return new ChangeDetector(true, inputDirectory.toFile(), this.output.toFile(), this.mojoExecution,
				this.session);
	}

	private static Xpp3Dom configuration(String name, String value) {
		Xpp3Dom configuration = new Xpp3Dom("configuration");
		Xpp3Dom parameter = new Xpp3Dom(name);
		parameter.setValue(value);
		configuration.addChild(parameter);
		return configuration;
	}

	/**
	 * A run whose generation succeeded.
	 * @return whether the input files had changed
	 */
	private boolean successfulRun() throws MojoExecutionException {
		return successfulRun(this.contracts);
	}

	private boolean successfulRun(Path inputDirectory) throws MojoExecutionException {
		ChangeDetector changeDetector = changeDetector(inputDirectory);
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
