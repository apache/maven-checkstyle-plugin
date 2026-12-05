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

import javax.inject.Inject;

import java.io.File;

import org.apache.maven.api.di.Provides;
import org.apache.maven.api.plugin.testing.InjectMojo;
import org.apache.maven.api.plugin.testing.MojoParameter;
import org.apache.maven.api.plugin.testing.MojoTest;
import org.apache.maven.plugin.descriptor.PluginDescriptor;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.FileUtils;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests empty-project skip behavior using the Mojo test harness.
 */
@MojoTest
class CheckstyleViolationCheckMojoEmptyProjectTest {

    @Inject
    private MavenProject project;

    @InjectMojo(goal = "check", pom = "src/test/resources/plugin-configs/no-source-check-plugin-config.xml")
    @MojoParameter(name = "sourceDirectories", value = "/src/test/plugin-configs/no-sources")
    @MojoParameter(name = "includeResources", value = "false")
    @MojoParameter(name = "includeTestResources", value = "false")
    @MojoParameter(
            name = "outputFile",
            value = "${basedir}/target/test-harness/checkstyle/no-source-check/checkstyle-result.xml")
    @MojoParameter(
            name = "cacheFile",
            value = "${basedir}/target/test-harness/checkstyle/no-source-check/checkstyle-cachefile")
    @Test
    void testNoSourceDoesNotCreateOutputFiles(CheckstyleViolationCheckMojo mojo) throws Exception {
        project.setPackaging("pom");
        File outputDirectory = new File(project.getBasedir(), "target/test-harness/checkstyle/no-source-check");
        FileUtils.deleteDirectory(outputDirectory);
        assertFalse(outputDirectory.exists());

        mojo.execute();

        assertFalse(outputDirectory.exists());
    }

    @InjectMojo(goal = "check", pom = "src/test/resources/plugin-configs/no-source-check-plugin-config.xml")
    @MojoParameter(name = "includeResources", value = "true")
    @MojoParameter(name = "resourceIncludes", value = "no-source-root-resource-probe.xml")
    @MojoParameter(name = "failOnViolation", value = "false")
    @MojoParameter(name = "sourceDirectories", value = "/src/test/plugin-configs/no-sources")
    @MojoParameter(
            name = "outputFile",
            value = "${basedir}/target/test-harness/checkstyle/root-resource/checkstyle-result.xml")
    @MojoParameter(
            name = "cacheFile",
            value = "${basedir}/target/test-harness/checkstyle/root-resource/checkstyle-cachefile")
    @Test
    void testProjectRootResourcePreventsEmptyProjectSkip(CheckstyleViolationCheckMojo mojo) throws Exception {
        File outputDirectory = new File(mojo.project.getBasedir(), "target/test-harness/checkstyle/root-resource");
        FileUtils.deleteDirectory(outputDirectory);
        assertFalse(outputDirectory.exists());

        mojo.execute();

        assertTrue(new File(outputDirectory, "checkstyle-result.xml").isFile());
    }

    @Provides
    public PluginDescriptor getPluginDescriptor() {
        PluginDescriptor descriptor = new PluginDescriptor();
        descriptor.setGroupId("org.apache.maven.plugins");
        descriptor.setArtifactId("maven-checkstyle-plugin");
        return descriptor;
    }
}
