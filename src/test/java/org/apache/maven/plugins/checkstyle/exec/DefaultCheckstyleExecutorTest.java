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
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;

import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests that the files selected for checking honor the standard default excludes (for example files below a
 * {@code CVS} or {@code .svn} directory), in addition to any user supplied excludes.
 */
class DefaultCheckstyleExecutorTest {

    @TempDir
    File sourceDirectory;

    @Test
    void testDefaultExcludesAreApplied() throws Exception {
        File included = new File(sourceDirectory, "Included.java");
        writeFile(included, "public class Included {}");

        File cvs = new File(sourceDirectory, "CVS");
        assertTrue(cvs.mkdirs(), "Unable to create " + cvs);
        File excluded = new File(cvs, "Excluded.java");
        writeFile(excluded, "public class Excluded {}");

        List<String> names = getFilesToProcess(null).stream().map(File::getName).collect(Collectors.toList());

        assertTrue(names.contains("Included.java"), "The regular source file should be checked: " + names);
        assertFalse(
                names.contains("Excluded.java"),
                "A file below a default-excluded directory (CVS) must not be checked: " + names);
    }

    @Test
    void testUserExcludesAreCombinedWithDefaultExcludes() throws Exception {
        File excludedByUser = new File(sourceDirectory, "ExcludedByUser.java");
        writeFile(excludedByUser, "public class ExcludedByUser {}");

        File included = new File(sourceDirectory, "Included.java");
        writeFile(included, "public class Included {}");

        File cvs = new File(sourceDirectory, "CVS");
        assertTrue(cvs.mkdirs(), "Unable to create " + cvs);
        File excludedByDefault = new File(cvs, "ExcludedByDefault.java");
        writeFile(excludedByDefault, "public class ExcludedByDefault {}");

        List<String> names = getFilesToProcess("**/ExcludedByUser.java").stream()
                .map(File::getName)
                .collect(Collectors.toList());

        assertTrue(names.contains("Included.java"), "The regular source file should be checked: " + names);
        assertFalse(names.contains("ExcludedByUser.java"), "The user excluded file must not be checked: " + names);
        assertFalse(
                names.contains("ExcludedByDefault.java"),
                "A file below a default-excluded directory (CVS) must not be checked: " + names);
    }

    /**
     * The checker writes one {@code <file>} element per processed file, in processing order, so the order of the
     * files handed to it decides the order of the result file. It must not depend on the order of the source
     * directories or on the directory listing order of the file system (MCHECKSTYLE-369).
     */
    @Test
    void testFilesToProcessAreSortedByPath(@TempDir File otherDirectory) throws Exception {
        File zDirectory = new File(sourceDirectory, "z");
        File aDirectory = new File(sourceDirectory, "a");
        assertTrue(zDirectory.mkdirs() && aDirectory.mkdirs());
        writeFile(new File(zDirectory, "Zed.java"), "public class Zed {}");
        writeFile(new File(zDirectory, "Alpha.java"), "public class Alpha {}");
        writeFile(new File(aDirectory, "Mid.java"), "public class Mid {}");
        writeFile(new File(otherDirectory, "Other.java"), "public class Other {}");

        // deliberately not in sorted order
        List<File> directories = Arrays.asList(otherDirectory, zDirectory, aDirectory);
        List<File> expected = new ArrayList<>(Arrays.asList(
                new File(otherDirectory, "Other.java"),
                new File(zDirectory, "Zed.java"),
                new File(zDirectory, "Alpha.java"),
                new File(aDirectory, "Mid.java")));
        expected.sort(Comparator.comparing(File::getPath));

        CheckstyleExecutorRequest request = new CheckstyleExecutorRequest();
        request.setIncludes("**/*.java");
        request.setSourceDirectories(directories);

        List<File> actual = new DefaultCheckstyleExecutor(null, null, null).getFilesToProcess(request);

        assertEquals(expected, actual);

        Collections.reverse(directories);
        request.setSourceDirectories(directories);
        assertEquals(
                expected,
                new DefaultCheckstyleExecutor(null, null, null).getFilesToProcess(request),
                "The order of the source directories must not change the order of the files");
    }

    @Test
    void testDefaultPropertiesForLocalConfiguration() throws Exception {
        File configDirectory = new File(sourceDirectory, "config");
        assertTrue(configDirectory.mkdirs(), "Unable to create " + configDirectory);
        File config = new File(configDirectory, "checkstyle.xml");
        writeFile(config, "<module name=\"Checker\"/>");

        Properties p = getOverridingProperties(config.getAbsolutePath(), null);

        assertEquals(sourceDirectory.getAbsolutePath(), p.getProperty("basedir"));
        assertEquals(sourceDirectory.getAbsolutePath(), p.getProperty("project_loc"));
        assertEquals(configDirectory.getAbsolutePath(), p.getProperty("config_loc"));
        assertEquals(configDirectory.getAbsolutePath(), p.getProperty("samedir"));
    }

    @Test
    void testRelativeConfigurationIsResolvedAgainstBasedir() throws Exception {
        File configDirectory = new File(sourceDirectory, "config");
        assertTrue(configDirectory.mkdirs(), "Unable to create " + configDirectory);
        writeFile(new File(configDirectory, "checkstyle.xml"), "<module name=\"Checker\"/>");

        Properties p = getOverridingProperties("config/checkstyle.xml", null);

        assertEquals(configDirectory.getAbsolutePath(), p.getProperty("config_loc"));
    }

    @Test
    void testPropertyExpansionOverridesDefaults() throws Exception {
        File config = new File(sourceDirectory, "checkstyle.xml");
        writeFile(config, "<module name=\"Checker\"/>");

        Properties p = getOverridingProperties(config.getAbsolutePath(), "config_loc=/custom\nbasedir=/other");

        assertEquals("/custom", p.getProperty("config_loc"));
        assertEquals("/other", p.getProperty("basedir"));
        assertEquals(sourceDirectory.getAbsolutePath(), p.getProperty("samedir"));
    }

    @Test
    void testNoConfigurationDirectoryForNonFileLocations() throws Exception {
        for (String location : new String[] {"sun_checks.xml", "https://example.org/checkstyle.xml", "", null}) {
            Properties p = getOverridingProperties(location, null);

            assertNull(p.getProperty("config_loc"), "config_loc for " + location);
            assertNull(p.getProperty("samedir"), "samedir for " + location);
            assertEquals(sourceDirectory.getAbsolutePath(), p.getProperty("basedir"));
        }
    }

    private Properties getOverridingProperties(String configLocation, String propertyExpansion) throws Exception {
        MavenProject project = new MavenProject();
        project.setFile(new File(sourceDirectory, "pom.xml"));

        CheckstyleExecutorRequest request = new CheckstyleExecutorRequest();
        request.setProject(project);
        request.setConfigLocation(configLocation);
        request.setPropertyExpansion(propertyExpansion);

        return new DefaultCheckstyleExecutor(null, null, null).getOverridingProperties(request);
    }

    private static void writeFile(File file, String content) throws IOException {
        try (Writer writer = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8)) {
            writer.write(content);
        }
    }

    /**
     * Calls {@code getFilesToProcess}, where the default excludes are applied.
     */
    private List<File> getFilesToProcess(String excludes) throws Exception {
        CheckstyleExecutorRequest request = new CheckstyleExecutorRequest();
        request.setIncludes("**/*.java");
        request.setExcludes(excludes);
        request.setSourceDirectories(Collections.singletonList(sourceDirectory));

        DefaultCheckstyleExecutor executor = new DefaultCheckstyleExecutor(null, null, null);
        return executor.getFilesToProcess(request);
    }
}
