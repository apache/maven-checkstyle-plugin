/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.maven.plugins.checkstyle.exec;

import java.io.File;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.apache.maven.model.Build;
import org.apache.maven.model.Resource;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuildDirectoryFilterTest {

    @TempDir
    Path tempDir;

    @Test
    void filterDirectoriesExcludesNormalizedPathsUnderBuildDirectory() {
        MavenProject project = createProject("target");
        List<String> directories = Arrays.asList(
                "src/main/java",
                "target/generated-sources/antlr4",
                "target/../target/generated-test-sources/test-annotations",
                new File(tempDir.toFile(), "target/generated-sources/jaxb").getAbsolutePath());

        List<String> filtered = BuildDirectoryFilter.filterDirectories(project, directories, true);
        assertEquals(Collections.singletonList("src/main/java"), filtered);

        assertSame(directories, BuildDirectoryFilter.filterDirectories(project, directories, false));
    }

    @Test
    void filterResourcesExcludesResourcesUnderBuildDirectory() {
        MavenProject project = createProject("build");
        Resource srcResource = resource("src/main/resources");
        Resource generatedResource =
                resource(new File(tempDir.toFile(), "build/generated-resources").getAbsolutePath());
        Resource normalizedGeneratedResource = resource("build/../build/generated-test-resources");
        Resource noDirectoryResource = new Resource();
        List<Resource> resources =
                Arrays.asList(srcResource, generatedResource, normalizedGeneratedResource, noDirectoryResource);

        List<Resource> filtered = BuildDirectoryFilter.filterResources(project, resources, true);
        assertEquals(Arrays.asList(srcResource, noDirectoryResource), filtered);

        assertSame(resources, BuildDirectoryFilter.filterResources(project, resources, false));
    }

    @Test
    void handlesNullAndMissingBuildMetadataSafely() {
        MavenProject projectWithoutBuild = new MavenProject();
        projectWithoutBuild.getModel().setBuild(null);
        List<String> directories = Collections.singletonList("target/generated-sources");
        List<Resource> resources = Collections.singletonList(resource("target/generated-resources"));

        assertNull(BuildDirectoryFilter.filterDirectories(projectWithoutBuild, null, true));
        assertSame(directories, BuildDirectoryFilter.filterDirectories(projectWithoutBuild, directories, true));
        assertSame(resources, BuildDirectoryFilter.filterResources(null, resources, true));
        assertSame(resources, BuildDirectoryFilter.filterResources(projectWithoutBuild, resources, true));
    }

    @Test
    void executorRequestExcludeGeneratedResourcesDefaultsToFalse() {
        CheckstyleExecutorRequest request = new CheckstyleExecutorRequest();
        assertFalse(request.isExcludeGeneratedResources());
        assertSame(request, request.setExcludeGeneratedResources(true));
        assertTrue(request.isExcludeGeneratedResources());
    }

    private MavenProject createProject(String buildDirectory) {
        MavenProject project = new MavenProject();
        project.setFile(new File(tempDir.toFile(), "pom.xml"));
        Build build = new Build();
        build.setDirectory(new File(tempDir.toFile(), buildDirectory).getAbsolutePath());
        project.getModel().setBuild(build);
        return project;
    }

    private static Resource resource(String directory) {
        Resource resource = new Resource();
        resource.setDirectory(directory);
        return resource;
    }
}
