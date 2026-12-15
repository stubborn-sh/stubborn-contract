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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.shared.incremental.IncrementalBuildHelper;
import org.apache.maven.shared.utils.io.DirectoryScanner;
import org.jspecify.annotations.Nullable;

/**
 * Tells whether the input files differ from the ones of the last successful run. Checking
 * is read-only: the state is recorded by {@link #markUpToDate()}, which the caller
 * invokes once the output has been generated. Otherwise a failed generation would leave a
 * state behind that makes the next run report "Nothing to generate".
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
	 * Compares the input files with the state of the last successful run.
	 * @param incremental when {@code false} every run reports a change and records
	 * nothing
	 * @param inputDirectory the directory with the input files
	 * @param mojoExecution the execution whose status directory holds the state
	 * @param session the current session, checked for the {@code clean} goal
	 * @throws MojoExecutionException when an input file or the state cannot be read
	 */
	ChangeDetector(boolean incremental, File inputDirectory, MojoExecution mojoExecution, MavenSession session)
			throws MojoExecutionException {
		if (!incremental) {
			this.recording = null;
			this.changeDetected = true;
			return;
		}
		IncrementalBuildHelper incrementalBuildHelper = new IncrementalBuildHelper(mojoExecution, session);

		String[] inputFiles = new String[0];
		if (inputDirectory.isDirectory()) {
			DirectoryScanner scanner = incrementalBuildHelper.getDirectoryScanner();
			scanner.setBasedir(inputDirectory);
			scanner.scan();
			inputFiles = scanner.getIncludedFiles();
		}
		Path digestFile = incrementalBuildHelper.getMojoStatusDirectory().toPath().resolve(INPUT_FILES_DIGEST_FILENAME);
		String digest = digestOf(inputDirectory.toPath(), inputFiles);
		// recorded after a clean run too, so that the next run does not generate again
		this.recording = new Recording(digestFile, digest);
		// at least one input file must exist to consider changed/unchanged
		// return true to skip incremental build and make visible no input file at all
		this.changeDetected = session.getGoals().contains("clean") || inputFiles.length == 0
				|| !isRecorded(digestFile, digest);
	}

	boolean changeDetected() {
		return this.changeDetected;
	}

	/**
	 * Records the input files as generated, to be called after a successful generation.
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
	 * Digest of the names and the content of the input files, so that an added, a removed
	 * and an edited file all count as a change.
	 * @param directory the directory the input file paths are relative to
	 * @param inputFiles the input file paths, in any order
	 * @return the SHA-256 digest as a hex string
	 * @throws MojoExecutionException when an input file cannot be read
	 */
	private static String digestOf(Path directory, String[] inputFiles) throws MojoExecutionException {
		String[] sorted = inputFiles.clone();
		Arrays.sort(sorted);
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			for (String inputFile : sorted) {
				digest.update(inputFile.getBytes(StandardCharsets.UTF_8));
				digest.update((byte) 0);
				digest.update(Files.readAllBytes(directory.resolve(inputFile)));
			}
			return HexFormat.of().formatHex(digest.digest());
		}
		catch (IOException | NoSuchAlgorithmException ex) {
			throw new MojoExecutionException("Error computing the digest of the input files", ex);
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
	 * What {@link #markUpToDate()} stores: the digest of the input files and where.
	 *
	 * @since 0.2.6
	 */
	private record Recording(Path file, String digest) {
	}

}
