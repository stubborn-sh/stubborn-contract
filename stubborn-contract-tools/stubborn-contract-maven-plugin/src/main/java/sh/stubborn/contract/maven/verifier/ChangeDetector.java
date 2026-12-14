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

final class ChangeDetector {

	private static final String INPUT_FILES_DIGEST_FILENAME = "inputFiles.sha256";

	private ChangeDetector() {
	}

	static boolean inputFilesChangeDetected(File contractsDirectory, MojoExecution mojoExecution, MavenSession session)
			throws MojoExecutionException {
		if (session.getGoals().contains("clean")) {
			return true;
		}
		IncrementalBuildHelper incrementalBuildHelper = new IncrementalBuildHelper(mojoExecution, session);

		DirectoryScanner scanner = incrementalBuildHelper.getDirectoryScanner();
		scanner.setBasedir(contractsDirectory);
		scanner.scan();
		String[] inputFiles = scanner.getIncludedFiles();
		boolean changeDetected = digestChanged(incrementalBuildHelper.getMojoStatusDirectory().toPath(),
				digestOf(contractsDirectory.toPath(), inputFiles));
		if (inputFiles.length == 0) {
			// at least one input file must exist to consider changed/unchanged
			// return true to skip incremental build and make visible no input file at all
			return true;
		}
		return changeDetected;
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

	private static boolean digestChanged(Path statusDirectory, String digest) throws MojoExecutionException {
		Path digestFile = statusDirectory.resolve(INPUT_FILES_DIGEST_FILENAME);
		try {
			if (Files.exists(digestFile)
					&& MessageDigest.isEqual(Files.readAllBytes(digestFile), digest.getBytes(StandardCharsets.UTF_8))) {
				return false;
			}
			Files.writeString(digestFile, digest);
			return true;
		}
		catch (IOException ex) {
			throw new MojoExecutionException("Error storing the digest of the input files", ex);
		}
	}

}
