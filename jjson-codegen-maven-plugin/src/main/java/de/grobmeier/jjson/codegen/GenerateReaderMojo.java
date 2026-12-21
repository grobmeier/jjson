/*
 *  Copyright 2026 Christian Grobmeier
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *  http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing,
 *  software distributed under the License is distributed
 *  on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND,
 *  either express or implied. See the License for the specific
 *  language governing permissions and limitations under the License.
 */
package de.grobmeier.jjson.codegen;

import de.grobmeier.jjson.internal.codegen.ReaderSource;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.UUID;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;

/** Generates a Java reader from a local JSON contract. */
@Mojo(name = "generate", defaultPhase = LifecyclePhase.GENERATE_SOURCES, threadSafe = true)
public final class GenerateReaderMojo extends AbstractMojo {
    /** Local JSON Schema file. */
    @Parameter(property = "jjson.schema", required = true)
    private File schema;

    /** Java package of the generated reader. */
    @Parameter(property = "jjson.packageName", required = true)
    private String packageName;

    /** Simple name of the generated reader class. */
    @Parameter(property = "jjson.readerClass", required = true)
    private String readerClass;

    /** Directory where the generator writes Java sources. */
    @Parameter(defaultValue = "${project.build.directory}/generated-sources/jjson")
    private File outputDirectory;

    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    private MavenProject project;

    @Parameter(defaultValue = "${mojoExecution}", readonly = true, required = true)
    private MojoExecution execution;

    @Override
    public void execute() throws MojoExecutionException {
        try {
            String source = SchemaDocument.generate(schema.toPath(), packageName, readerClass);
            String owner = project.getGroupId() + ":" + project.getArtifactId() + ":" + execution.getExecutionId();
            String executionKey = UUID.nameUUIDFromBytes(owner.getBytes(StandardCharsets.UTF_8)).toString();
            Path executionDirectory = outputDirectory.toPath().resolve(executionKey);
            Path directory = executionDirectory.resolve(packageName.replace('.', '/'));
            Path output = directory.resolve(readerClass + ".java");
            Files.createDirectories(directory);
            if (!Files.isRegularFile(output) || !source.equals(Files.readString(output))) {
                Files.writeString(output, source);
            }
            removeObsoleteSources(executionDirectory, output);
            project.addCompileSourceRoot(executionDirectory.toAbsolutePath().toString());
        } catch (IOException | IllegalArgumentException failure) {
            throw new MojoExecutionException("Could not generate reader from " + schema + ". " + failure.getMessage(),
                    failure);
        }
    }

    private static void removeObsoleteSources(Path directory, Path currentSource) throws IOException {
        try (var files = Files.walk(directory)) {
            var obsolete = files
                    .filter(path -> !path.equals(currentSource))
                    .filter(path -> path.getFileName().toString().endsWith(".java"))
                    .filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    .toList();
            for (Path path : obsolete) {
                boolean generated;
                try (var reader = Files.newBufferedReader(path)) {
                    generated = ReaderSource.GENERATED_HEADER.equals(reader.readLine());
                }
                if (generated) {
                    Files.delete(path);
                }
            }
        }
    }
}
