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
import java.util.Arrays;
import java.util.Collections;

import org.apache.maven.api.plugin.testing.Basedir;
import org.apache.maven.api.plugin.testing.InjectMojo;
import org.apache.maven.api.plugin.testing.MojoParameter;
import org.apache.maven.api.plugin.testing.MojoTest;
import org.apache.maven.artifact.repository.ArtifactRepository;
import org.apache.maven.execution.DefaultMavenExecutionRequest;
import org.apache.maven.execution.MavenExecutionRequest;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.internal.aether.DefaultRepositorySystemSessionFactory;
import org.apache.maven.model.Plugin;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.logging.Log;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.FileUtils;
import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.repository.RemoteRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.apache.maven.api.plugin.testing.MojoExtension.setVariableValueToObject;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Generates the <code>checkstyle</code> report for the scenarios in <code>src/test/resources/report-scenarios</code>
 * and asserts on the generated files.
 */
@MojoTest
public class CheckstyleReportScenarioTest {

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
        // the scenarios are copied to target/test-classes and write their own target directory: clean it, as
        // mvn clean does in an integration test
        FileUtils.deleteDirectory(new File(testMavenProject.getBasedir(), "target"));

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

    /** MCHECKSTYLE-137: the source directory may be a parent of the package directories. */
    @Basedir("/report-scenarios/MCHECKSTYLE-137")
    @InjectMojo(goal = "checkstyle", pom = "pom.xml")
    @Test
    public void testSourceDirectoryAboveSources(CheckstyleReport mojo) throws Exception {
        try (StandardErrorCapture err = new StandardErrorCapture()) {
            mojo.execute();

            // the result file only lists files with violations, so the debug output of the executor tells
            File sourceDirectory = new File(testMavenProject.getBasedir(), "src");
            assertTrue(
                    err.text().contains("Added 1 source files found in '" + sourceDirectory.getAbsolutePath() + "'"),
                    () -> "The source directory is not checked: " + err.text());
        }
        assertReportGenerated(mojo);
    }

    /** MCHECKSTYLE-173: a configuration that sets the charset of the Checker is accepted. */
    @Basedir("/report-scenarios/MCHECKSTYLE-173-with-charset")
    @InjectMojo(goal = "checkstyle", pom = "pom.xml")
    @Test
    public void testConfigurationWithCharset(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        assertReportGenerated(mojo);
    }

    /** MCHECKSTYLE-173: a configuration without a charset gets the input encoding. */
    @Basedir("/report-scenarios/MCHECKSTYLE-173-without-charset")
    @InjectMojo(goal = "checkstyle", pom = "pom.xml")
    @Test
    public void testConfigurationWithoutCharset(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        assertReportGenerated(mojo);
    }

    /** MCHECKSTYLE-193: resourceExcludes keeps a resource out of the report. */
    @Basedir("/report-scenarios/MCHECKSTYLE-193")
    @InjectMojo(goal = "checkstyle", pom = "pom.xml")
    @MojoParameter(name = "resourceExcludes", value = "**/test.properties")
    @Test
    public void testResourceExcludes(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        assertFalse(resultFileMentions("test.properties"));
    }

    /** MCHECKSTYLE-193: includeResources=false keeps all resources out of the report. */
    @Basedir("/report-scenarios/MCHECKSTYLE-193")
    @InjectMojo(goal = "checkstyle", pom = "pom.xml")
    @MojoParameter(name = "includeResources", value = "false")
    @Test
    public void testIncludeResourcesFalse(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        assertFalse(resultFileMentions("test.properties"));
    }

    /** MCHECKSTYLE-193: control for the two tests above, the resource is checked and fails the build. */
    @Basedir("/report-scenarios/MCHECKSTYLE-193")
    @InjectMojo(goal = "checkstyle", pom = "pom.xml")
    @Test
    public void testResourceIsCheckedByDefault(CheckstyleReport mojo) {
        MojoExecutionException failure = assertThrows(MojoExecutionException.class, mojo::execute);
        assertTrue(
                failure.getCause().getCause().getMessage().contains("There is 1 error reported by Checkstyle"),
                () -> "Unexpected failure: " + failure.getCause().getCause());
    }

    /** MCHECKSTYLE-351: by default, failsOnError ignores the warnings of google_checks.xml. */
    @Basedir("/report-scenarios/MCHECKSTYLE-351")
    @InjectMojo(goal = "checkstyle", pom = "pom.xml")
    @Test
    public void testFailsOnErrorIgnoresWarningsByDefault(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        assertReportGenerated(mojo);
    }

    /** MCHECKSTYLE-351: with violationSeverity warning, failsOnError fails on the warnings of google_checks.xml. */
    @Basedir("/report-scenarios/MCHECKSTYLE-351")
    @InjectMojo(goal = "checkstyle", pom = "pom.xml")
    @MojoParameter(name = "violationSeverity", value = "warning")
    @Test
    public void testFailsOnErrorWithViolationSeverityWarning(CheckstyleReport mojo) {
        MojoExecutionException failure = assertThrows(MojoExecutionException.class, mojo::execute);
        assertTrue(
                failure.getCause()
                        .getCause()
                        .getMessage()
                        .contains("There are 3 violations of severity warning or higher reported by Checkstyle"),
                () -> "Unexpected failure: " + failure.getCause().getCause());
    }

    /** MCHECKSTYLE-351: an invalid violationSeverity is rejected. */
    @Basedir("/report-scenarios/MCHECKSTYLE-351")
    @InjectMojo(goal = "checkstyle", pom = "pom.xml")
    @MojoParameter(name = "violationSeverity", value = "fatal")
    @Test
    public void testInvalidViolationSeverity(CheckstyleReport mojo) {
        MojoExecutionException failure = assertThrows(MojoExecutionException.class, mojo::execute);
        assertTrue(
                failure.getCause().getCause().getMessage().contains("Invalid violationSeverity 'fatal'"),
                () -> "Unexpected failure: " + failure.getCause().getCause());
    }

    /** MCHECKSTYLE-222: a project with resources only gets a report. */
    @Basedir("/report-scenarios/MCHECKSTYLE-222-resources")
    @InjectMojo(goal = "checkstyle", pom = "pom.xml")
    @Test
    public void testResourcesOnly(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        assertReportGenerated(mojo);
    }

    /** MCHECKSTYLE-222: a project with test resources only gets a report. */
    @Basedir("/report-scenarios/MCHECKSTYLE-222-testResources")
    @InjectMojo(goal = "checkstyle", pom = "pom.xml")
    @Test
    public void testTestResourcesOnly(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        assertReportGenerated(mojo);
    }

    /** MCHECKSTYLE-253: Java 8 syntax is parsed. */
    @Basedir("/report-scenarios/MCHECKSTYLE-253-jdk8")
    @InjectMojo(goal = "checkstyle", pom = "pom.xml")
    @Test
    public void testJava8Syntax(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        String result = read(mojo, "target/checkstyle-result.xml");
        assertTrue(result.contains("MyClass.java"), () -> "MyClass.java is checked: " + result);
        assertFalse(result.contains("expecting EOF, found &apos;return&apos;"), () -> "Parse error in: " + result);
    }

    /** MCHECKSTYLE-357: inline rules, the files of the execution are written. */
    @Basedir("/report-scenarios/MCHECKSTYLE-357")
    @InjectMojo(goal = "checkstyle", pom = "pom.xml")
    @Test
    public void testInlineRules(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        assertReportGenerated(mojo);
        for (String file : new String[] {
            "checkstyle-cachefile", "checkstyle-checker.xml", "checkstyle-result.xml", "checkstyle-rules.xml"
        }) {
            File generated = new File(testMavenProject.getBasedir(), "target/" + file);
            assertTrue(generated.exists(), () -> "File exists: " + generated);
        }
    }

    /** MCHECKSTYLE-365: the report lists a rule once per file, with or without a custom message. */
    @Basedir("/report-scenarios/MCHECKSTYLE-365")
    @InjectMojo(goal = "checkstyle", pom = "pom.xml")
    @Test
    public void testRuleNamesWithCustomMessages(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        String html = new String(
                Files.readAllBytes(new File(mojo.getReportOutputDirectory(), mojo.getOutputPath() + ".html").toPath()),
                StandardCharsets.UTF_8);
        // no custom message
        assertEquals(3, count(html, ">FileTabCharacter<"), () -> "Unexpected report: " + html);
        // custom message
        assertEquals(3, count(html, ">RegexpSingleline<"), () -> "Unexpected report: " + html);
    }

    /** MCHECKSTYLE-312: the rules section lists custom checks and checks configured by their class name. */
    @Basedir("/report-scenarios/MCHECKSTYLE-312")
    @InjectMojo(goal = "checkstyle", pom = "pom.xml")
    @Test
    public void testRulesSectionWithCustomChecks(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        String html = new String(
                Files.readAllBytes(new File(mojo.getReportOutputDirectory(), mojo.getOutputPath() + ".html").toPath()),
                StandardCharsets.UTF_8);
        String rules = rulesSection(html);
        // custom check configured twice by its fully qualified class name, once per severity
        assertEquals(
                2,
                count(rules, "<td>org.apache.maven.plugins.checkstyle.custom.ForbiddenWordCheck"),
                () -> "Custom check is missing in the rules section: " + rules);
        assertTrue(rules.contains("&quot;ALPHA&quot;"), () -> "Property is missing in the rules section: " + rules);
        assertTrue(rules.contains("&quot;BETA&quot;"), () -> "Property is missing in the rules section: " + rules);
        // Checkstyle check configured with the Check suffix links to its documentation
        assertTrue(
                rules.contains("href=\"https://checkstyle.org/checks/whitespace/filetabcharacter.html\""),
                () -> "Checkstyle check with suffix is missing in the rules section: " + rules);
        assertEquals(3, count(rules, "<td>1</td>"), () -> "Each rule has one violation: " + rules);
    }

    /** MCHECKSTYLE-289: by default, the rules section lists only the rules with violations. */
    @Basedir("/report-scenarios/MCHECKSTYLE-289")
    @InjectMojo(goal = "checkstyle", pom = "pom.xml")
    @Test
    public void testRulesSectionWithoutRulesWithoutViolation(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        String rules = rulesSection(readReport(mojo));
        assertTrue(rules.contains(">FileTabCharacter<"), () -> "Violated rule is missing: " + rules);
        for (String rule : new String[] {
            ">NewlineAtEndOfFile<", "ForbiddenWordCheck", ">UpperEll<", ">MethodLength<", ">SuppressWarningsHolder<"
        }) {
            assertFalse(rules.contains(rule), () -> "Rule without violation is listed: " + rule + " in " + rules);
        }
    }

    /** MCHECKSTYLE-289: the rules section lists the rules without violations, if asked to. */
    @Basedir("/report-scenarios/MCHECKSTYLE-289")
    @InjectMojo(goal = "checkstyle", pom = "pom.xml")
    @MojoParameter(name = "showRulesWithoutViolation", value = "true")
    @Test
    public void testRulesSectionWithRulesWithoutViolation(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        String rules = rulesSection(readReport(mojo));
        assertTrue(rules.contains(">FileTabCharacter<"), () -> "Violated rule is missing: " + rules);
        // rules without violations, with the category of the Checkstyle check
        assertTrue(
                rules.contains("href=\"https://checkstyle.org/checks/misc/newlineatendoffile.html\""),
                () -> "Rule without violation is missing: " + rules);
        assertTrue(
                rules.contains("href=\"https://checkstyle.org/checks/misc/upperell.html\""),
                () -> "Rule without violation is missing: " + rules);
        assertTrue(
                rules.contains("href=\"https://checkstyle.org/checks/sizes/methodlength.html\""),
                () -> "Rule without violation is missing: " + rules);
        assertTrue(rules.contains("&quot;200&quot;"), () -> "Property is missing: " + rules);
        assertTrue(
                rules.contains("<td>org.apache.maven.plugins.checkstyle.custom.ForbiddenWordCheck"),
                () -> "Custom rule without violation is missing: " + rules);
        assertTrue(rules.contains(">SuppressWarningsHolder<"), () -> "Rule without violation is missing: " + rules);
        // a filter is no rule
        assertFalse(rules.contains("SuppressWarningsFilter"), () -> "Filter is listed as rule: " + rules);
        // FileTabCharacter has one violation, the other five rules none
        assertEquals(1, count(rules, "<td>1</td>"), () -> "Unexpected violation counts: " + rules);
        assertEquals(5, count(rules, "<td>0</td>"), () -> "Unexpected violation counts: " + rules);
    }

    /** MCHECKSTYLE-289: rules without violations are not listed if the rules section is disabled. */
    @Basedir("/report-scenarios/MCHECKSTYLE-289")
    @InjectMojo(goal = "checkstyle", pom = "pom.xml")
    @MojoParameter(name = "showRulesWithoutViolation", value = "true")
    @MojoParameter(name = "enableRulesSummary", value = "false")
    @Test
    public void testRulesWithoutViolationWithoutRulesSection(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        String html = readReport(mojo);
        assertFalse(html.contains("<h2>Rules</h2>"), () -> "Rules section is rendered: " + html);
        assertFalse(html.contains("UpperEll"), () -> "Rule without violation is rendered: " + html);
    }

    /** GH-173: by default, the sections without content are rendered. */
    @Basedir("/report-scenarios/GH-173")
    @InjectMojo(goal = "checkstyle", pom = "pom.xml")
    @Test
    public void testEmptySectionsAreRenderedByDefault(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        String html = readReport(mojo);
        assertTrue(html.contains("<h2>Summary</h2>"), () -> "Summary section is missing: " + html);
        assertTrue(html.contains("<h2>Files</h2>"), () -> "Files section is missing: " + html);
        assertTrue(html.contains("<h2>Rules</h2>"), () -> "Rules section is missing: " + html);
        assertTrue(html.contains("<h2>Details</h2>"), () -> "Details section is missing: " + html);
    }

    /** GH-173: the sections without content are left out, if asked to. */
    @Basedir("/report-scenarios/GH-173")
    @InjectMojo(goal = "checkstyle", pom = "pom.xml")
    @MojoParameter(name = "hideEmptySections", value = "true")
    @Test
    public void testEmptySectionsAreHidden(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        String html = readReport(mojo);
        assertTrue(html.contains("<h2>Summary</h2>"), () -> "Summary section is missing: " + html);
        assertFalse(html.contains("<h2>Files</h2>"), () -> "Files section is rendered: " + html);
        assertFalse(html.contains("<h2>Rules</h2>"), () -> "Rules section is rendered: " + html);
        assertFalse(html.contains("<h2>Details</h2>"), () -> "Details section is rendered: " + html);
    }

    /** GH-173: the sections with content are kept, if the empty ones are left out. */
    @Basedir("/report-scenarios/MCHECKSTYLE-289")
    @InjectMojo(goal = "checkstyle", pom = "pom.xml")
    @MojoParameter(name = "hideEmptySections", value = "true")
    @Test
    public void testSectionsWithContentAreKept(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        String html = readReport(mojo);
        assertTrue(html.contains("<h2>Files</h2>"), () -> "Files section is missing: " + html);
        assertTrue(html.contains("<h2>Rules</h2>"), () -> "Rules section is missing: " + html);
        assertTrue(html.contains("<h2>Details</h2>"), () -> "Details section is missing: " + html);
    }

    private static String readReport(CheckstyleReport mojo) throws IOException {
        return new String(
                Files.readAllBytes(new File(mojo.getReportOutputDirectory(), mojo.getOutputPath() + ".html").toPath()),
                StandardCharsets.UTF_8);
    }

    /** The rules section of the report: from its heading to the next section. */
    private static String rulesSection(String html) {
        int start = html.indexOf("<h2>Rules</h2>");
        assertTrue(start >= 0, () -> "No rules section in: " + html);
        int end = html.indexOf("</section>", start);
        return html.substring(start, end < 0 ? html.length() : end);
    }

    /** checkstyle-goal: the files of the execution are written and the report declares its charset. */
    @Basedir("/report-scenarios/checkstyle-goal")
    @InjectMojo(goal = "checkstyle", pom = "pom.xml")
    @Test
    public void testGeneratedFiles(CheckstyleReport mojo) throws Exception {
        mojo.execute();

        for (String file : new String[] {
            "checkstyle-cachefile", "checkstyle-checker.xml", "checkstyle-header.txt", "checkstyle-result.xml"
        }) {
            File generated = new File(testMavenProject.getBasedir(), "target/" + file);
            assertTrue(generated.exists(), () -> "File exists: " + generated);
        }
        String html = new String(
                Files.readAllBytes(new File(mojo.getReportOutputDirectory(), mojo.getOutputPath() + ".html").toPath()),
                StandardCharsets.UTF_8);
        assertTrue(html.contains("<meta charset=\"UTF-8\" />"), () -> "Unexpected report: " + html);
    }

    private static int count(String text, String part) {
        int count = 0;
        for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + part.length())) {
            count++;
        }
        return count;
    }

    /** MCHECKSTYLE-172: a single module project does not get an aggregate report. */
    @Basedir("/report-scenarios/MCHECKSTYLE-172")
    @InjectMojo(goal = "checkstyle-aggregate", pom = "pom.xml")
    @Test
    public void testNoAggregateReportForSingleModule(CheckstyleAggregateReport mojo) throws Exception {
        testMavenProject.setExecutionRoot(true);
        setVariableValueToObject(mojo, "reactorProjects", Collections.singletonList(testMavenProject));

        assertFalse(mojo.canGenerateReport());
    }

    /** MCHECKSTYLE-172: control for the test above, the execution root of a reactor gets an aggregate report. */
    @Basedir("/report-scenarios/MCHECKSTYLE-172")
    @InjectMojo(goal = "checkstyle-aggregate", pom = "pom.xml")
    @Test
    public void testAggregateReportForReactor(CheckstyleAggregateReport mojo) throws Exception {
        testMavenProject.setExecutionRoot(true);
        setVariableValueToObject(mojo, "reactorProjects", Arrays.asList(testMavenProject, new MavenProject()));

        assertTrue(mojo.canGenerateReport());
    }

    /** #815: with excludeGeneratedSources, the source roots below the build directory of each module are not checked. */
    @Basedir("/report-scenarios/GH-815")
    @InjectMojo(goal = "checkstyle-aggregate", pom = "pom.xml")
    @MojoParameter(name = "excludeGeneratedSources", value = "true")
    @Test
    public void testAggregateReportExcludesGeneratedSources(CheckstyleAggregateReport mojo) throws Exception {
        executeAggregateReport(mojo);

        for (String module : new String[] {"A", "B"}) {
            assertTrue(resultFileMentions("Main" + module + ".java"));
            assertTrue(resultFileMentions("MainTest" + module + ".java"));
            assertFalse(resultFileMentions("Generated" + module + ".java"));
            assertFalse(resultFileMentions("GeneratedTest" + module + ".java"));
        }
    }

    /** #815: control for the test above, by default the generated sources of the modules are checked. */
    @Basedir("/report-scenarios/GH-815")
    @InjectMojo(goal = "checkstyle-aggregate", pom = "pom.xml")
    @Test
    public void testAggregateReportChecksGeneratedSourcesByDefault(CheckstyleAggregateReport mojo) throws Exception {
        Log log = executeAggregateReport(mojo);

        for (String module : new String[] {"A", "B"}) {
            assertTrue(resultFileMentions("Main" + module + ".java"));
            assertTrue(resultFileMentions("MainTest" + module + ".java"));
            assertTrue(resultFileMentions("Generated" + module + ".java"));
            assertTrue(resultFileMentions("GeneratedTest" + module + ".java"));
        }
        Mockito.verify(log, Mockito.never()).debug(Mockito.contains("ourceDirectories'"));
    }

    /** #815: the aggregate report ignores configured source directories, and logs it. */
    @Basedir("/report-scenarios/GH-815")
    @InjectMojo(goal = "checkstyle-aggregate", pom = "pom.xml")
    @MojoParameter(name = "sourceDirectories", value = "module-a/src/main/java")
    @MojoParameter(name = "testSourceDirectories", value = "module-a/src/test/java")
    @Test
    public void testAggregateReportLogsIgnoredSourceDirectories(CheckstyleAggregateReport mojo) throws Exception {
        Log log = executeAggregateReport(mojo);

        assertTrue(resultFileMentions("MainB.java"));
        assertTrue(resultFileMentions("MainTestB.java"));
        Mockito.verify(log).debug(Mockito.contains("'sourceDirectories'"));
        Mockito.verify(log).debug(Mockito.contains("'testSourceDirectories'"));
    }

    private Log executeAggregateReport(CheckstyleAggregateReport mojo) throws Exception {
        testMavenProject.setExecutionRoot(true);
        setVariableValueToObject(
                mojo, "reactorProjects", Arrays.asList(testMavenProject, module("module-a"), module("module-b")));
        Log log = Mockito.mock(Log.class);
        mojo.setLog(log);

        mojo.execute();
        return log;
    }

    private MavenProject module(String name) {
        File basedir = new File(testMavenProject.getBasedir(), name);
        MavenProject module = new MavenProject();
        module.setFile(new File(basedir, "pom.xml"));
        module.getBuild().setDirectory(new File(basedir, "build").getAbsolutePath());
        module.getBuild().setOutputDirectory(new File(basedir, "build/classes").getAbsolutePath());
        module.getBuild().setTestOutputDirectory(new File(basedir, "build/test-classes").getAbsolutePath());
        module.addCompileSourceRoot(new File(basedir, "src/main/java").getAbsolutePath());
        module.addCompileSourceRoot(new File(basedir, "build/generated-sources").getAbsolutePath());
        module.addTestCompileSourceRoot(new File(basedir, "src/test/java").getAbsolutePath());
        module.addTestCompileSourceRoot(new File(basedir, "build/generated-test-sources").getAbsolutePath());
        return module;
    }

    /** A result file is only written when there are files to check. */
    private boolean resultFileMentions(String text) throws IOException {
        File result = new File(testMavenProject.getBasedir(), "target/checkstyle-result.xml");
        return result.exists()
                && new String(Files.readAllBytes(result.toPath()), StandardCharsets.UTF_8).contains(text);
    }

    private void assertReportGenerated(CheckstyleReport mojo) {
        File report = new File(mojo.getReportOutputDirectory(), mojo.getOutputPath() + ".html");
        assertTrue(report.exists(), () -> "Report exists: " + report);
    }

    private String read(CheckstyleReport mojo, String path) throws IOException {
        File file = new File(testMavenProject.getBasedir(), path);
        assertTrue(file.exists(), () -> "File exists: " + file);
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }
}
