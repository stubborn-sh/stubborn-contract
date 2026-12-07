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
import java.util.List;

import javax.inject.Inject;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.ArchiveOperations;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileSystemOperations;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

/**
 * Unpacks contracts from one or more JAR/ZIP archives resolved by Gradle into a local
 * directory so {@link ContractsCopyTask} can consume them without invoking Aether.
 *
 * @since 0.2.5
 */
@CacheableTask
class UnpackContractsTask extends DefaultTask {

	static final String TASK_NAME = "unpackContractStubs";

	private final ConfigurableFileCollection archives;

	private final ListProperty<String> includes;

	private final ListProperty<String> excludes;

	private final Property<String> stripPathPrefix;

	private final DirectoryProperty outputDir;

	private final ArchiveOperations archiveOperations;

	private final FileSystemOperations fileSystemOperations;

	@Inject
	public UnpackContractsTask(final ObjectFactory objects, final ArchiveOperations archiveOperations,
			final FileSystemOperations fileSystemOperations) {
		this.archiveOperations = archiveOperations;
		this.fileSystemOperations = fileSystemOperations;
		this.archives = objects.fileCollection();
		this.includes = objects.listProperty(String.class);
		this.excludes = objects.listProperty(String.class);
		this.stripPathPrefix = objects.property(String.class);
		this.outputDir = objects.directoryProperty();
	}

	@TaskAction
	void unpack() {
		List<String> includePatterns = this.includes.get();
		List<String> excludePatterns = this.excludes.get();
		String prefixToStrip = this.stripPathPrefix.getOrElse("");
		File targetDir = this.outputDir.get().getAsFile();

		this.fileSystemOperations.sync(spec -> {
			for (File archive : this.archives.getFiles()) {
				spec.from(this.archiveOperations.zipTree(archive), copySpec -> {
					if (!includePatterns.isEmpty()) {
						copySpec.include(includePatterns);
					}
					if (!excludePatterns.isEmpty()) {
						copySpec.exclude(excludePatterns);
					}
					if (!prefixToStrip.isEmpty()) {
						copySpec.eachFile(details -> {
							String relativePath = details.getPath();
							String normalized = relativePath.startsWith("/") ? relativePath : "/" + relativePath;
							int idx = normalized.indexOf(prefixToStrip);
							if (idx >= 0) {
								String stripped = normalized.substring(idx + prefixToStrip.length());
								while (stripped.startsWith("/")) {
									stripped = stripped.substring(1);
								}
								if (!stripped.isEmpty()) {
									details.setPath(stripped);
								}
							}
						});
					}
					copySpec.setIncludeEmptyDirs(false);
				});
			}
			spec.into(targetDir);
		});
	}

	@InputFiles
	@PathSensitive(PathSensitivity.NONE)
	ConfigurableFileCollection getArchives() {
		return this.archives;
	}

	@Input
	ListProperty<String> getIncludes() {
		return this.includes;
	}

	@Input
	ListProperty<String> getExcludes() {
		return this.excludes;
	}

	@Input
	@Optional
	Property<String> getStripPathPrefix() {
		return this.stripPathPrefix;
	}

	@OutputDirectory
	DirectoryProperty getOutputDir() {
		return this.outputDir;
	}

}
