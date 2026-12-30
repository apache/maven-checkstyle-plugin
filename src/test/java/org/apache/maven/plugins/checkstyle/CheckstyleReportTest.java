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
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Locale;
import java.util.ResourceBundle;

import org.apache.maven.api.plugin.testing.Basedir;
import org.apache.maven.api.plugin.testing.InjectMojo;
import org.apache.maven.api.plugin.testing.MojoParameter;
import org.apache.maven.api.plugin.testing.MojoTest;
import org.apache.maven.artifact.DependencyResolutionRequiredException;
import org.apache.maven.artifact.repository.ArtifactRepository;
import org.apache.maven.doxia.tools.SiteTool;
import org.apache.maven.execution.DefaultMavenExecutionRequest;
import org.apache.maven.execution.MavenExecutionRequest;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.internal.aether.DefaultRepositorySystemSessionFactory;
import org.apache.maven.model.Plugin;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.project.MavenProject;
import org.apache.maven.reporting.MavenReportException;
import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.repository.RemoteRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import static org.apache.maven.api.plugin.testing.MojoExtension.getVariableValueFromObject;
import static org.apache.maven.api.plugin.testing.MojoExtension.setVariableValueToObject;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * @author Edwin Punzalan
 */
@MojoTest
public class CheckstyleReportTest {

    /**
     * The project to test.
     */
    @Inject
    private MavenProject testMavenProject;

    @Inject
    private MavenSession mavenSession;

    @Inject
    private DefaultRepositorySystemSessionFactory repoSessionFactory;

    @Inject
    private MojoExecution mojoExecution;

    @BeforeEach
    public void setUp() throws Exception {
        // prepare realistic repository session
        ArtifactRepository localRepo = Mockito.mock(ArtifactRepository.class);
        Mockito.when(localRepo.getBasedir()).thenReturn(new File("target/local-repo").getAbsolutePath());

        MavenExecutionRequest request = new DefaultMavenExecutionRequest();
        request.setLocalRepository(localRepo);

        RemoteRepository centralRepo =
                new RemoteRepository.Builder("central", "default", "https://repo.maven.apache.org/maven2").build();

        DefaultRepositorySystemSession systemSession = repoSessionFactory.newRepositorySession(request);
        Mockito.when(mavenSession.getRepositorySession()).thenReturn(systemSession);
        Mockito.when(testMavenProject.getRemoteProjectRepositories())
                .thenReturn(Collections.singletonList(centralRepo));

        Mockito.when(mojoExecution.getPlugin()).thenReturn(new Plugin());
    }

    @Basedir("/plugin-configs")
    @InjectMojo(goal = "checkstyle", pom = "src/test/resources/plugin-configs/no-source-plugin-config.xml")
    @MojoParameter(name = "siteDirectory", value = "src/site")
    @Test
    public void testNoSource(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        File outputDir = mojo.getReportOutputDirectory();
        String filename = mojo.getOutputPath() + ".html";
        File generatedReport = new File(outputDir, filename);
        assertFalse(new File(generatedReport.getAbsolutePath()).exists());
    }

    // We need to change the basedir to point to test repository without site.xml file.
    // without it test will use real project site.xml without skin configuration
    @Basedir("/plugin-configs")
    @InjectMojo(goal = "checkstyle", pom = "min-plugin-config.xml")
    @MojoParameter(name = "siteDirectory", value = "src/site")
    @Test
    public void testMinConfiguration(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        assertGeneratedReport(mojo);
    }

    @Basedir("/plugin-configs")
    @InjectMojo(goal = "checkstyle", pom = "min-plugin-config.xml")
    @MojoParameter(name = "outputFileFormat", value = "invalid")
    @Test
    public void testInvalidFormatKeepsOutputFile(CheckstyleReport mojo, @TempDir Path tempDir) throws Exception {
        Path outputFile = tempDir.resolve("checkstyle-result.xml");
        Files.write(outputFile, "previous result".getBytes(StandardCharsets.UTF_8));
        setVariableValueToObject(mojo, "outputFile", outputFile.toFile());

        MavenReportException e = assertThrows(MavenReportException.class, () -> mojo.executeReport(Locale.ENGLISH));

        assertEquals("Invalid output file format: (invalid). Must be 'plain', 'sarif' or 'xml'.", e.getMessage());
        assertEquals("previous result", new String(Files.readAllBytes(outputFile), StandardCharsets.UTF_8));
    }

    // We need to change the basedir to point to test repository without site.xml file.
    // without it test will use real project site.xml without skin configuration
    @Basedir("/plugin-configs")
    @InjectMojo(goal = "checkstyle", pom = "custom-plugin-config.xml")
    @MojoParameter(name = "siteDirectory", value = "src/site")
    @Test
    public void testCustomConfiguration(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        assertGeneratedReport(mojo);
    }
    // We need to change the basedir to point to test repository without site.xml file.
    // without it test will use real project site.xml without skin configuration
    @Basedir("/plugin-configs")
    @InjectMojo(goal = "checkstyle", pom = "useFile-plugin-config.xml")
    @MojoParameter(name = "siteDirectory", value = "src/site")
    @Test
    public void testUseFile(CheckstyleReport mojo) throws Exception {
        mojo.execute();
        assertGeneratedReport(mojo);
    }

    // We need to change the basedir to point to test repository without site.xml file.
    // without it test will use real project site.xml without skin configuration
    @Basedir("/plugin-configs")
    @InjectMojo(goal = "checkstyle", pom = "no-rules-plugin-config.xml")
    @MojoParameter(name = "siteDirectory", value = "src/site")
    @Test
    public void testNoRulesSummary(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        assertGeneratedReport(mojo);
    }

    // We need to change the basedir to point to test repository without site.xml file.
    // without it test will use real project site.xml without skin configuration
    @Basedir("/plugin-configs")
    @InjectMojo(goal = "checkstyle", pom = "no-severity-plugin-config.xml")
    @MojoParameter(name = "siteDirectory", value = "src/site")
    @Test
    public void testNoSeveritySummary(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        assertGeneratedReport(mojo);
    }

    // We need to change the basedir to point to test repository without site.xml file.
    // without it test will use real project site.xml without skin configuration
    @Basedir("/plugin-configs")
    @InjectMojo(goal = "checkstyle", pom = "no-files-plugin-config.xml")
    @MojoParameter(name = "siteDirectory", value = "src/site")
    @Test
    public void testNoFilesSummary(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        assertGeneratedReport(mojo);
    }

    // We need to change the basedir to point to test repository without site.xml file.
    // without it test will use real project site.xml without skin configuration
    @Basedir("/plugin-configs")
    @InjectMojo(goal = "checkstyle", pom = "fail-on-error-plugin-config.xml")
    @MojoParameter(name = "siteDirectory", value = "src/site")
    @Test
    @Disabled // TODO the junit 3 version produce a false exception (see description in PR
    // https://github.com/apache/maven-checkstyle-plugin/pull/645)
    // See https://github.com/apache/maven-checkstyle-plugin/issues/656
    public void testFailOnError(CheckstyleReport mojo) {
        try {
            mojo.execute();
            // TODO if this necessary
            // See https://github.com/apache/maven-checkstyle-plugin/issues/656
            assertGeneratedReport(mojo);
            fail("Must throw exception on errors");
        } catch (Exception e) {
            assertNotNull(e.getMessage());
        }
    }

    // We need to change the basedir to point to test repository without site.xml file.
    // without it test will use real project site.xml without skin configuration
    @Basedir("/plugin-configs")
    @InjectMojo(goal = "checkstyle", pom = "dep-resolution-exception-plugin-config.xml")
    @MojoParameter(name = "siteDirectory", value = "src/site")
    @Test
    public void testDependencyResolutionException(CheckstyleReport mojo) {
        try {
            mojo.execute();

            fail("Must throw exception on errors");
        } catch (Exception e) {
            if (!(e.getCause().getCause().getCause() instanceof DependencyResolutionRequiredException)) {
                e.printStackTrace();
                fail("Must throw exception DependencyResolutionRequiredException on errors and not "
                        + e.getClass().getName() + ", " + e.getMessage());
            }
        }
    }

    // We need to change the basedir to point to test repository without site.xml file.
    // without it test will use real project site.xml without skin configuration
    @Basedir("/plugin-configs")
    @InjectMojo(goal = "checkstyle", pom = "test-source-directory-plugin-config.xml")
    @MojoParameter(name = "siteDirectory", value = "src/site")
    @Test
    public void testTestSourceDirectory(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        assertGeneratedReport(mojo);
    }

    private void assertGeneratedReport(CheckstyleReport mojo) throws IllegalAccessException, IOException {
        File outputDir = mojo.getReportOutputDirectory();
        String filename = mojo.getOutputPath() + ".html";

        File generatedReport = new File(outputDir, filename);
        assertTrue(new File(generatedReport.getAbsolutePath()).exists());

        File outputFile = (File) getVariableValueFromObject(mojo, "outputFile");
        assertNotNull(outputFile, "Test output file");
        assertTrue(outputFile.exists(), "Test output file exists");

        String cacheFile = (String) getVariableValueFromObject(mojo, "cacheFile");
        if (cacheFile != null) {
            assertTrue(new File(cacheFile).exists(), "Test cache file exists");
        }

        File useFile = (File) getVariableValueFromObject(mojo, "useFile");
        if (useFile != null) {
            assertTrue(useFile.exists(), "Test useFile exists");
        }

        String str = new String(Files.readAllBytes(generatedReport.toPath()), StandardCharsets.UTF_8);
        // severities are text: the report must not rely on the site skin's severity images
        assertFalse(str.contains("images/icon_"), "Report references a site skin image");

        ResourceBundle bundle =
                ResourceBundle.getBundle("checkstyle-report", SiteTool.DEFAULT_LOCALE, getClassLoader());
        boolean searchHeaderFound = str.contains(getHtmlHeader(bundle.getString("report.checkstyle.rules")));
        Boolean rules = (Boolean) getVariableValueFromObject(mojo, "enableRulesSummary");
        if (rules) {
            assertTrue(searchHeaderFound, "Test for Rules Summary");
        } else {
            assertFalse(searchHeaderFound, "Test for Rules Summary");
        }

        searchHeaderFound = str.contains(getHtmlHeader(bundle.getString("report.checkstyle.summary")));
        Boolean severity = (Boolean) getVariableValueFromObject(mojo, "enableSeveritySummary");
        if (severity) {
            assertTrue(searchHeaderFound, "Test for Severity Summary");
            assertSeverityHeaders(str, bundle);
        } else {
            assertFalse(searchHeaderFound, "Test for Severity Summary");
        }

        searchHeaderFound = str.contains(getHtmlHeader(bundle.getString("report.checkstyle.files")));
        Boolean files = (Boolean) getVariableValueFromObject(mojo, "enableFilesSummary");
        if (files) {
            assertTrue(searchHeaderFound, "Test for Files Summary");
            assertSeverityHeaders(str, bundle);
        } else {
            assertFalse(searchHeaderFound, "Test for Files Summary");
        }
    }

    /** The severity columns have a Unicode icon, which is written as character reference, in front of the name. */
    private static void assertSeverityHeaders(String report, ResourceBundle bundle) {
        assertSeverityHeader(report, "&#x1f4a1;", bundle.getString("report.checkstyle.infos"));
        assertSeverityHeader(report, "&#x26c5;", bundle.getString("report.checkstyle.warnings"));
        assertSeverityHeader(report, "&#x1f329;&#xfe0f;", bundle.getString("report.checkstyle.errors"));
    }

    private static void assertSeverityHeader(String report, String icon, String text) {
        String header = "<th>" + icon + "&#160;" + text + "</th>";
        assertTrue(report.contains(header), () -> "Severity header is missing: " + header);
    }

    private ClassLoader getClassLoader() {
        return this.getClass().getClassLoader();
    }

    private static String getHtmlHeader(String s) {
        return ">" + s + "</h2>";
    }
}
