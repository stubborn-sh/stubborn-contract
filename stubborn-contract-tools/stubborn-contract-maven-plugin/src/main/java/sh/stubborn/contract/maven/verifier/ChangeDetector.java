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
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.PluginParameterExpressionEvaluator;
import org.apache.maven.plugin.descriptor.Parameter;
import org.apache.maven.shared.incremental.IncrementalBuildHelper;
import org.apache.maven.shared.utils.io.DirectoryScanner;
import org.codehaus.plexus.component.configurator.expression.ExpressionEvaluationException;
import org.codehaus.plexus.component.configurator.expression.ExpressionEvaluator;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.jspecify.annotations.Nullable;

/**
 * Tells whether the input files or the plugin configuration differ from the ones of the
 * last successful run, or whether its output is missing. Checking is read-only: the state
 * is recorded by {@link #markUpToDate()}, which the caller invokes once the output has
 * been generated. Otherwise a failed generation would leave a state behind that makes the
 * next run report "Nothing to generate".
 *
 * @author Marcin Grzejszczak
 * @author Mariusz Smykula
 * @since 0.2.6
 */
final class ChangeDetector {

	private static final String INPUT_FILES_DIGEST_FILENAME = "inputFiles.sha256";

	private final @Nullable Recording recording;

	private final boolean changeDetected;

	/**
	 * Compares the input files and the plugin configuration with the state of the last
	 * successful run, and checks that the output exists.
	 * @param incremental when {@code false} every run reports a change and records
	 * nothing
	 * @param inputDirectory the directory with the input files
	 * @param output the file or directory the run generates; a missing one, or a
	 * directory without files, counts as a change
	 * @param mojoExecution the execution whose status directory holds the state
	 * @param session the current session, checked for the {@code clean} goal
	 * @throws MojoExecutionException when an input file or the state cannot be read
	 */
	ChangeDetector(boolean incremental, File inputDirectory, File output, MojoExecution mojoExecution,
			MavenSession session) throws MojoExecutionException {
		if (!incremental) {
			this.recording = null;
			this.changeDetected = true;
			return;
		}
		IncrementalBuildHelper incrementalBuildHelper = new IncrementalBuildHelper(mojoExecution, session);

		String[] inputFiles = inputFiles(incrementalBuildHelper.getDirectoryScanner(), inputDirectory,
				Path.of(session.getCurrentProject().getBuild().getDirectory()));
		Path digestFile = incrementalBuildHelper.getMojoStatusDirectory().toPath().resolve(INPUT_FILES_DIGEST_FILENAME);
		String digest = digestOf(configurationOf(mojoExecution, session), inputDirectory.toPath(), inputFiles);
		// recorded after a clean run too, so that the next run does not generate again
		this.recording = new Recording(digestFile, digest);
		// at least one input file must exist to consider changed/unchanged
		// return true to skip incremental build and make visible no input file at all
		this.changeDetected = session.getGoals().contains("clean") || inputFiles.length == 0 || isMissing(output)
				|| !isRecorded(digestFile, digest);
	}

	boolean changeDetected() {
		return this.changeDetected;
	}

	/**
	 * Records the input files and the configuration as generated, to be called after a
	 * successful generation.
	 */
	void markUpToDate() throws MojoExecutionException {
		if (this.recording == null) {
			return;
		}
		try {
			Files.writeString(this.recording.file(), this.recording.digest());
		}
		catch (IOException ex) {
			throw new MojoExecutionException("Error storing the digest of the input files", ex);
		}
	}

	/**
	 * The input files, relative to the input directory. Files of version control and of
	 * the operating system do not count, nor does the build directory when the input
	 * directory holds it: the state recorded there would change the input of the next
	 * run.
	 * @param scanner the scanner to look for the files with
	 * @param inputDirectory the directory with the input files
	 * @param buildDirectory the build directory of the project
	 * @return the input files, none when the input directory is missing
	 */
	private static String[] inputFiles(DirectoryScanner scanner, File inputDirectory, Path buildDirectory) {
		if (!inputDirectory.isDirectory()) {
			return new String[0];
		}
		Path input = inputDirectory.toPath().toAbsolutePath().normalize();
		Path build = buildDirectory.toAbsolutePath().normalize();
		if (build.startsWith(input) && !build.equals(input)) {
			scanner.setExcludes(input.relativize(build) + "/**");
		}
		scanner.addDefaultExcludes();
		scanner.setBasedir(inputDirectory);
		scanner.scan();
		return scanner.getIncludedFiles();
	}

	private static boolean isMissing(File output) throws MojoExecutionException {
		if (!output.exists()) {
			return true;
		}
		// a file yields itself
		try (Stream<Path> files = Files.walk(output.toPath())) {
			return files.noneMatch(Files::isRegularFile);
		}
		catch (IOException ex) {
			throw new MojoExecutionException("Error reading the output at [" + output + "]", ex);
		}
	}

	/**
	 * The plugin version and the configuration of the execution, with the expressions it
	 * uses evaluated, so that a new plugin version, a changed setting and a changed
	 * property all count as a change. The parameters that are not editable, such as the
	 * session, are build objects rather than settings, and are left out. Passwords are
	 * left out too: they do not change the output, and the digest is stored in the build
	 * directory.
	 * @param mojoExecution the execution with the configuration
	 * @param session the session to evaluate the expressions in
	 * @return one line per configured value
	 */
	private static String configurationOf(MojoExecution mojoExecution, MavenSession session) {
		StringBuilder configuration = new StringBuilder();
		configuration.append(mojoExecution.getMojoDescriptor().getPluginDescriptor().getVersion()).append('\n');
		Xpp3Dom root = mojoExecution.getConfiguration();
		if (root == null) {
			return configuration.toString();
		}
		Map<String, Parameter> parameters = mojoExecution.getMojoDescriptor().getParameterMap();
		ExpressionEvaluator evaluator = new PluginParameterExpressionEvaluator(session, mojoExecution);
		for (Xpp3Dom parameter : root.getChildren()) {
			Parameter descriptor = parameters.get(parameter.getName());
			if (descriptor == null || descriptor.isEditable()) {
				appendValues(configuration, parameter, "", evaluator);
			}
		}
		return configuration.toString();
	}

	private static void appendValues(StringBuilder configuration, Xpp3Dom node, String parentPath,
			ExpressionEvaluator evaluator) {
		if (node.getName().toLowerCase(Locale.ROOT).contains("password")) {
			return;
		}
		String path = parentPath + "/" + node.getName();
		String value = (node.getValue() != null) ? node.getValue() : node.getAttribute("default-value");
		if (value != null) {
			configuration.append(path).append('=').append(evaluated(value, evaluator)).append('\n');
		}
		for (Xpp3Dom child : node.getChildren()) {
			appendValues(configuration, child, path, evaluator);
		}
	}

	/**
	 * The value of an expression, or the configured text when it cannot be evaluated.
	 * @param value the configured value
	 * @param evaluator the evaluator of the expressions in the value
	 * @return the value to fingerprint
	 */
	private static String evaluated(String value, ExpressionEvaluator evaluator) {
		if (!value.contains("${")) {
			return value;
		}
		try {
			return Objects.toString(evaluator.evaluate(value), "");
		}
		catch (ExpressionEvaluationException ex) {
			return value;
		}
	}

	/**
	 * Digest of the configuration and of the names and the content of the input files, so
	 * that a changed setting and an added, a removed and an edited file all count as a
	 * change. The configuration and each content enter as their own digest, of fixed
	 * length, so that two different inputs never run together into the same bytes.
	 * @param configuration the fingerprint of the plugin configuration
	 * @param directory the directory the input file paths are relative to
	 * @param inputFiles the input file paths, in any order
	 * @return the SHA-256 digest as a hex string
	 * @throws MojoExecutionException when an input file cannot be read
	 */
	private static String digestOf(String configuration, Path directory, String[] inputFiles)
			throws MojoExecutionException {
		String[] sorted = inputFiles.clone();
		Arrays.sort(sorted);
		try {
			MessageDigest digest = sha256();
			digest.update(sha256().digest(configuration.getBytes(StandardCharsets.UTF_8)));
			for (String inputFile : sorted) {
				digest.update(inputFile.getBytes(StandardCharsets.UTF_8));
				digest.update((byte) 0);
				digest.update(contentDigest(directory.resolve(inputFile)));
			}
			return HexFormat.of().formatHex(digest.digest());
		}
		catch (IOException ex) {
			throw new MojoExecutionException("Error computing the digest of the input files", ex);
		}
	}

	private static byte[] contentDigest(Path file) throws IOException {
		MessageDigest digest = sha256();
		Files.copy(file, new DigestOutputStream(OutputStream.nullOutputStream(), digest));
		return digest.digest();
	}

	private static MessageDigest sha256() {
		try {
			return MessageDigest.getInstance("SHA-256");
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 is not available", ex);
		}
	}

	private static boolean isRecorded(Path digestFile, String digest) throws MojoExecutionException {
		try {
			return Files.exists(digestFile)
					&& MessageDigest.isEqual(Files.readAllBytes(digestFile), digest.getBytes(StandardCharsets.UTF_8));
		}
		catch (IOException ex) {
			throw new MojoExecutionException("Error reading the digest of the input files", ex);
		}
	}

	/**
	 * What {@link #markUpToDate()} stores: the digest of the input files and the
	 * configuration, and where.
	 *
	 * @since 0.2.6
	 */
	private record Recording(Path file, String digest) {
	}

}
