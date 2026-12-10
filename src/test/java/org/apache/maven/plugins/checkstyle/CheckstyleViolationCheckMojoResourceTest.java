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
package org.apache.maven.plugins.checkstyle;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

import org.apache.maven.model.Resource;
import org.apache.maven.plugin.descriptor.PluginDescriptor;
import org.apache.maven.plugins.checkstyle.exec.CheckstyleExecutor;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sonatype.plexus.build.incremental.BuildContext;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Tests resource matching when a project has no source directories.
 */
class CheckstyleViolationCheckMojoResourceTest {

    @Test
    void testProjectRootResourceIncludes(@TempDir Path directory) throws Exception {
        Files.write(directory.resolve("resource.xml"), "<resource/>".getBytes(StandardCharsets.UTF_8));
        Resource resource = new Resource();
        resource.setDirectory(directory.toString());
        resource.addInclude("**/*.xml");
        CheckstyleExecutor executor = mock(CheckstyleExecutor.class);
        resourceMojo(directory, resource, executor, false).execute();
        verify(executor).executeCheckstyle(any());
    }

    @Test
    void testProjectRootTestResourceIncludes(@TempDir Path directory) throws Exception {
        Files.write(directory.resolve("resource.xml"), "<resource/>".getBytes(StandardCharsets.UTF_8));
        Resource resource = new Resource();
        resource.setDirectory(directory.toString());
        resource.addInclude("**/*.xml");
        CheckstyleExecutor executor = mock(CheckstyleExecutor.class);
        resourceMojo(directory, resource, executor, true).execute();
        verify(executor).executeCheckstyle(any());
    }

    @Test
    void testProjectRootResourceExcludes(@TempDir Path directory) throws Exception {
        Files.write(directory.resolve("resource.properties"), "key=value".getBytes(StandardCharsets.UTF_8));
        Resource resource = new Resource();
        resource.setDirectory(directory.toString());
        resource.addExclude("**/*.properties");
        CheckstyleExecutor executor = mock(CheckstyleExecutor.class);
        resourceMojo(directory, resource, executor, false).execute();
        verifyNoInteractions(executor);
    }

    @Test
    void testNonRootResourceIncludesAreNotMerged(@TempDir Path directory) throws Exception {
        Path resources = Files.createDirectory(directory.resolve("resources"));
        Files.write(resources.resolve("resource.xml"), "<resource/>".getBytes(StandardCharsets.UTF_8));
        Resource resource = new Resource();
        resource.setDirectory(resources.toString());
        resource.addInclude("**/*.xml");
        CheckstyleExecutor executor = mock(CheckstyleExecutor.class);
        resourceMojo(directory, resource, executor, false).execute();
        verifyNoInteractions(executor);
    }

    private CheckstyleViolationCheckMojo resourceMojo(
            Path directory, Resource resource, CheckstyleExecutor executor, boolean testResources) throws Exception {
        MavenProject resourceProject = new MavenProject();
        resourceProject.setFile(directory.resolve("pom.xml").toFile());
        resourceProject.setPackaging("pom");
        CheckstyleViolationCheckMojo mojo = new CheckstyleViolationCheckMojo(executor, mock(BuildContext.class));
        setField(mojo, "project", resourceProject);
        setField(mojo, "plugin", pluginDescriptor());
        setField(mojo, "sourceDirectories", Collections.emptyList());
        setField(mojo, "resourceIncludes", "**/*.properties");
        setField(mojo, "includeResources", !testResources);
        setField(mojo, "includeTestResources", testResources);
        setField(mojo, testResources ? "testResources" : "resources", Collections.singletonList(resource));
        setField(mojo, "outputFile", directory.resolve("checkstyle-result.xml").toFile());
        return mojo;
    }

    private void setField(CheckstyleViolationCheckMojo mojo, String name, Object value) throws Exception {
        Field field = CheckstyleViolationCheckMojo.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(mojo, value);
    }

    private PluginDescriptor pluginDescriptor() {
        PluginDescriptor descriptor = new PluginDescriptor();
        descriptor.setGroupId("org.apache.maven.plugins");
        descriptor.setArtifactId("maven-checkstyle-plugin");
        return descriptor;
    }
}
