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
import java.util.Locale;
import java.util.regex.Pattern;

import org.apache.maven.api.di.Provides;
import org.apache.maven.api.plugin.testing.Basedir;
import org.apache.maven.api.plugin.testing.InjectMojo;
import org.apache.maven.api.plugin.testing.MojoParameter;
import org.apache.maven.api.plugin.testing.MojoTest;
import org.apache.maven.model.Build;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugin.descriptor.PluginDescriptor;
import org.apache.maven.plugin.logging.SystemStreamLog;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.FileUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.sonatype.plexus.build.incremental.BuildContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Runs <code>checkstyle:check</code> against the scenarios in <code>src/test/resources/check-scenarios</code>, with
 * the real Checkstyle executor, and asserts on the plugin log and the failure message.
 * <p>
 * The log of the plugin is recorded. The executor logs through SLF4J instead, so what it writes to
 * <code>System.err</code> is captured as well (<code>simplelogger.properties</code> enables its debug level).
 * <p>
 * Some tests change the JVM-wide default locale and standard error stream, so this class must not run its tests in
 * parallel with others; the build runs them sequentially.
 */
@MojoTest
public class CheckstyleViolationCheckScenarioTest {

    @Inject
    private MavenProject project;

    private final BuildContext buildContext = mock(BuildContext.class);

    @Provides
    public BuildContext getBuildContext() {
        return buildContext;
    }

    /**
     * The scenarios are copied to <code>target/test-classes</code> and write their own <code>target</code> directory,
     * which has to be gone before a scenario runs, as with <code>mvn clean</code> in an integration test.
     */
    @BeforeEach
    public void cleanScenarioBuildDirectory() throws IOException {
        FileUtils.deleteDirectory(new File(project.getBasedir(), "target"));
    }

    @Provides
    public PluginDescriptor getPluginDescriptor() {
        PluginDescriptor descriptorStub = new PluginDescriptor();
        descriptorStub.setGroupId("org.apache.maven.plugins");
        descriptorStub.setArtifactId("maven-checkstyle-plugin");
        return descriptorStub;
    }

    /** MCHECKSTYLE-268: a violation severity of warning counts the warnings of google_checks.xml. */
    @Basedir("/check-scenarios/MCHECKSTYLE-268")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @Test
    public void testViolationSeverityWarning(CheckstyleViolationCheckMojo mojo) throws Exception {
        project.addCompileSourceRoot("src/main/java");

        Execution execution = execute(mojo);

        assertEquals(
                "You have 3 Checkstyle violations (error: 0, warning: 3).",
                execution.failure(MojoFailureException.class).getMessage());
    }

    /**
     * MCHECKSTYLE-405: violations below violationSeverity are not counted and not listed per severity level, but the
     * message says how many there are.
     */
    @Basedir("/check-scenarios/MCHECKSTYLE-268")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @MojoParameter(name = "violationSeverity", value = "error")
    @Test
    public void testViolationsBelowViolationSeverityAreMentioned(CheckstyleViolationCheckMojo mojo) throws Exception {
        project.addCompileSourceRoot("src/main/java");

        Execution execution = execute(mojo);

        assertNull(execution.failure, () -> "Unexpected failure: " + execution.failure);
        assertTrue(
                execution.output.contains("[INFO] You have 0 Checkstyle violations. In addition, there are 3 violations"
                        + " below the violation severity level."),
                () -> "Missing the violation count in: " + execution.output);
    }

    /** Violations ignored by violationIgnore are neither counted nor mentioned in the message. */
    @Basedir("/check-scenarios/MCHECKSTYLE-347")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @MojoParameter(name = "violationIgnore", value = "JavadocPackage")
    @Test
    public void testIgnoredViolationsAreNotMentioned(CheckstyleViolationCheckMojo mojo) throws Exception {
        project.addCompileSourceRoot("src/main/java");

        Execution execution = execute(mojo);

        assertNull(execution.failure, () -> "Unexpected failure: " + execution.failure);
        assertTrue(
                execution.output.contains("[INFO] You have 0 Checkstyle violations."),
                () -> "Missing the violation count in: " + execution.output);
        assertFalse(
                execution.output.contains("In addition"), () -> "Ignored violations mentioned in: " + execution.output);
    }

    /**
     * The counted violations are listed per severity level that reaches violationSeverity, the violations below it
     * are only mentioned with their number and the ignored ones are not mentioned at all.
     */
    @Basedir("/check-scenarios/violation-count-per-severity")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @Test
    public void testCountedAndNotCountedViolations(CheckstyleViolationCheckMojo mojo) throws Exception {
        project.addCompileSourceRoot("src/main/java");

        Execution execution = execute(mojo);

        assertEquals(
                "You have 3 Checkstyle violations (error: 2, warning: 1). In addition, there is 1 violation"
                        + " below the violation severity level.",
                execution.failure(MojoFailureException.class).getMessage());
    }

    /** MCHECKSTYLE-295: resources matching resourceIncludes are checked, other rules than the default apply. */
    @Basedir("/check-scenarios/MCHECKSTYLE-295")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @Test
    public void testTestResourcesWithInlineRules(CheckstyleViolationCheckMojo mojo) throws Exception {
        Execution execution = execute(mojo);

        assertTrue(
                execution.output.contains("There are 2 errors reported by Checkstyle"),
                () -> "Missing the error count in: " + execution.output);
        assertEquals(
                "You have 2 Checkstyle violations (error: 2).",
                execution.failure(MojoFailureException.class).getMessage());
    }

    /** MCHECKSTYLE-347: a blank violationIgnore ignores nothing. */
    @Basedir("/check-scenarios/MCHECKSTYLE-347")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @MojoParameter(name = "violationIgnore", value = "")
    @Test
    public void testBlankViolationIgnore(CheckstyleViolationCheckMojo mojo) throws Exception {
        project.addCompileSourceRoot("src/main/java");

        Execution execution = execute(mojo);

        assertEquals(
                "You have 1 Checkstyle violation (error: 1).",
                execution.failure(MojoFailureException.class).getMessage());
    }

    /** check-fail: the violations of the default configuration are counted. */
    @Basedir("/check-scenarios/check-fail")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @Test
    public void testDefaultConfigurationViolation(CheckstyleViolationCheckMojo mojo) throws Exception {
        project.addCompileSourceRoot("src/main/java");

        Execution execution = execute(mojo);

        assertEquals(
                "You have 1 Checkstyle violation (error: 1).",
                execution.failure(MojoFailureException.class).getMessage());
    }

    /** MCHECKSTYLE-422: by default, the file of a violation is logged relative to the base directory. */
    @Basedir("/check-scenarios/check-fail")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @Test
    public void testRelativePathsByDefault(CheckstyleViolationCheckMojo mojo) throws Exception {
        project.addCompileSourceRoot("src/main/java");

        Execution execution = execute(mojo);

        String relativePath = "src" + File.separator + "main" + File.separator + "java" + File.separator + "org"
                + File.separator + "MyClass.java";
        assertTrue(
                execution.output.contains("[ERROR] " + relativePath + ":["),
                () -> "Missing the relative path in: " + execution.output);
    }

    /** MCHECKSTYLE-422: with printAbsolutePaths, the file of a violation is logged with its absolute path. */
    @Basedir("/check-scenarios/check-fail")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @MojoParameter(name = "printAbsolutePaths", value = "true")
    @Test
    public void testPrintAbsolutePaths(CheckstyleViolationCheckMojo mojo) throws Exception {
        project.addCompileSourceRoot("src/main/java");

        Execution execution = execute(mojo);

        String absolutePath = new File(project.getBasedir(), "src/main/java/org/MyClass.java").getAbsolutePath();
        assertTrue(
                execution.output.contains("[ERROR] " + absolutePath + ":["),
                () -> "Missing the absolute path " + absolutePath + " in: " + execution.output);
    }

    /** MCHECKSTYLE-371: violations within maxAllowedViolations pass and the log states the maximum. */
    @Basedir("/check-scenarios/MCHECKSTYLE-371")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @Test
    public void testMaxAllowedViolations(CheckstyleViolationCheckMojo mojo) throws Exception {
        Execution execution = execute(mojo);

        assertNull(execution.failure, () -> "Unexpected failure: " + execution.failure);
        assertTrue(
                execution.output.contains(
                        "[INFO] You have 1 Checkstyle violation (error: 0, warning: 1). The maximum number of allowed violations is 10."),
                () -> "Missing the violation count in: " + execution.output);
    }

    /** MCHECKSTYLE-412: with excludeGeneratedSources, source roots below the build directory are not checked. */
    @Basedir("/check-scenarios/MCHECKSTYLE-412")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @Test
    public void testExcludeGeneratedSources(CheckstyleViolationCheckMojo mojo) throws Exception {
        Build build = new Build();
        build.setDirectory(new File(project.getBasedir(), "build").getAbsolutePath());
        project.getModel().setBuild(build);
        project.addCompileSourceRoot("src/main/java");
        project.addCompileSourceRoot("build/generated-sources/antlr4");

        Execution execution = execute(mojo);

        assertNull(execution.failure, () -> "Unexpected failure: " + execution.failure);
        assertTrue(
                execution.output.contains("[INFO] You have 0 Checkstyle violations."),
                () -> "Missing the violation count in: " + execution.output);
    }

    /** MCHECKSTYLE-444: by default, generated resources under the build directory are checked. */
    @Basedir("/check-scenarios/MCHECKSTYLE-444")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @Test
    public void testGeneratedResourcesIncludedByDefault(CheckstyleViolationCheckMojo mojo) throws Exception {
        Build build = new Build();
        build.setDirectory(new File(project.getBasedir(), "build").getAbsolutePath());
        project.getModel().setBuild(build);

        Execution execution = execute(mojo);

        assertEquals(
                "You have 2 Checkstyle violations (error: 2).",
                execution.failure(MojoFailureException.class).getMessage());
        String result = readResult(mojo);
        assertTrue(result.contains("app.properties"), () -> "Missing src main resource in: " + result);
        assertTrue(result.contains("test-app.properties"), () -> "Missing src test resource in: " + result);
        assertTrue(result.contains("gen.properties"), () -> "Missing generated main resource in: " + result);
        assertTrue(result.contains("test-gen.properties"), () -> "Missing generated test resource in: " + result);
    }

    /** MCHECKSTYLE-444: with excludeGeneratedResources, generated resources under the build directory are skipped. */
    @Basedir("/check-scenarios/MCHECKSTYLE-444")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @MojoParameter(name = "excludeGeneratedResources", value = "true")
    @Test
    public void testExcludeGeneratedResources(CheckstyleViolationCheckMojo mojo) throws Exception {
        Build build = new Build();
        build.setDirectory(new File(project.getBasedir(), "build").getAbsolutePath());
        project.getModel().setBuild(build);

        Execution execution = execute(mojo);

        assertNull(execution.failure, () -> "Unexpected failure: " + execution.failure);
        assertTrue(
                execution.output.contains("[INFO] You have 0 Checkstyle violations."),
                () -> "Missing the violation count in: " + execution.output);
        String result = readResult(mojo);
        assertTrue(result.contains("app.properties"), () -> "Missing src main resource in: " + result);
        assertTrue(result.contains("test-app.properties"), () -> "Missing src test resource in: " + result);
        assertFalse(result.contains("gen.properties"), () -> "Generated main resource was not excluded: " + result);
        assertFalse(
                result.contains("test-gen.properties"), () -> "Generated test resource was not excluded: " + result);
    }

    /** MCHECKSTYLE-214: a resource that is excluded from the jar, but matches resourceIncludes, is still checked. */
    @Basedir("/check-scenarios/MCHECKSTYLE-214-basedir-resource")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @Test
    public void testResourceInBasedir(CheckstyleViolationCheckMojo mojo) throws Exception {
        Execution execution = execute(mojo);

        // LICENSE.txt has 2 errors, src/main/resources/README.txt has 1 error
        assertTrue(
                execution.output.contains("There are 3 errors reported by Checkstyle"),
                () -> "Missing the error count in: " + execution.output);
        assertEquals(
                "You have 3 Checkstyle violations (error: 3).",
                execution.failure(MojoFailureException.class).getMessage());
        String result = readResult(mojo);
        assertEquals(2, count(result, "<file "), () -> "Files in the result: " + result);
    }

    /** MCHECKSTYLE-219: a missing header file is only fatal when the configuration uses it. */
    @Basedir("/check-scenarios/MCHECKSTYLE-219-no-license_failure")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @Test
    public void testNoLicenseFailure(CheckstyleViolationCheckMojo mojo) throws Exception {
        Execution execution = execute(mojo);

        assertFalse(execution.output.contains("The resource 'LICENSE.txt' was found"));
        assertTrue(
                execution.output.contains("Unable to process header location: LICENSE.txt"),
                () -> "Missing the header warning in: " + execution.output);
        assertTrue(
                execution.output.contains("Checkstyle will throw exception if ${checkstyle.header.file} is used"),
                () -> "Missing the header warning in: " + execution.output);
        // Maven reports the messages of the whole cause chain
        String messages = causeMessages(execution.failure(MojoExecutionException.class));
        assertTrue(
                messages.contains("Failed during checkstyle configuration"), () -> "Unexpected failure: " + messages);
        assertTrue(
                messages.contains("Property ${checkstyle.header.file} has not been set"),
                () -> "Unexpected failure: " + messages);
    }

    /** MCHECKSTYLE-219: the default configuration does not use the header file, so a missing one is not an error. */
    @Basedir("/check-scenarios/MCHECKSTYLE-219-no-license_success")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @Test
    public void testNoLicenseSuccess(CheckstyleViolationCheckMojo mojo) throws Exception {
        Execution execution = execute(mojo);

        assertNull(execution.failure, () -> "Unexpected failure: " + execution.failure);
        assertFalse(execution.output.contains("The resource 'LICENSE.txt' was found"));
        assertTrue(
                execution.output.contains("Unable to process header location: LICENSE.txt"),
                () -> "Missing the header warning in: " + execution.output);
        assertTrue(
                execution.output.contains("Checkstyle will throw exception if ${checkstyle.header.file} is used"),
                () -> "Missing the header warning in: " + execution.output);
    }

    /** MCHECKSTYLE-220: the debug output has no MalformedURLException. */
    @Basedir("/check-scenarios/MCHECKSTYLE-220")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @Test
    public void testNoMalformedUrlException(CheckstyleViolationCheckMojo mojo) throws Exception {
        project.addCompileSourceRoot("src/main/java");

        Execution execution = execute(mojo);

        assertNull(execution.failure, () -> "Unexpected failure: " + execution.failure);
        assertTrue(
                execution.output.contains("headerLocation"),
                () -> "The debug output of the executor is not captured: " + execution.output);
        assertFalse(execution.output.contains("java.net.MalformedURLException"));
    }

    /** MCHECKSTYLE-70: several source roots, main and test, are all checked. */
    @Basedir("/check-scenarios/MCHECKSTYLE-70-multi-source-directory")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @Test
    public void testMultipleSourceDirectories(CheckstyleViolationCheckMojo mojo) throws Exception {
        project.addCompileSourceRoot("src/additional/java");
        project.addTestCompileSourceRoot("src/test-additional/java");

        Execution execution = execute(mojo);

        // 2 errors in src/additional/java and 1 error in src/test-additional/java
        assertTrue(
                execution.output.contains("There are 3 errors reported by Checkstyle"),
                () -> "Missing the error count in: " + execution.output);
        assertEquals(
                "You have 3 Checkstyle violations (error: 3).",
                execution.failure(MojoFailureException.class).getMessage());
    }

    /** MCHECKSTYLE-420: with the default includes, every Java file below the source directory is checked. */
    @Basedir("/check-scenarios/MCHECKSTYLE-420-includes")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @Test
    public void testDefaultIncludes(CheckstyleViolationCheckMojo mojo) throws Exception {
        project.addCompileSourceRoot("src/main/java");

        Execution execution = execute(mojo);

        assertEquals(
                "You have 2 Checkstyle violations (error: 2).",
                execution.failure(MojoFailureException.class).getMessage());
        assertChecked(execution, "Included.java", "Other.java");
    }

    /** MCHECKSTYLE-420: includes are matched against the path relative to the source directory. */
    @Basedir("/check-scenarios/MCHECKSTYLE-420-includes")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @MojoParameter(name = "includes", value = "org/included/**/*.java")
    @Test
    public void testIncludesRelativeToSourceDirectory(CheckstyleViolationCheckMojo mojo) throws Exception {
        project.addCompileSourceRoot("src/main/java");

        Execution execution = execute(mojo);

        assertEquals(
                "You have 1 Checkstyle violation (error: 1).",
                execution.failure(MojoFailureException.class).getMessage());
        assertChecked(execution, "Included.java");
        assertNotChecked(execution, "Other.java");
    }

    /**
     * MCHECKSTYLE-420: includes are not matched against the path relative to the project base directory, so a
     * pattern starting with the source directory itself selects no file.
     */
    @Basedir("/check-scenarios/MCHECKSTYLE-420-includes")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @MojoParameter(name = "includes", value = "src/**/*.java")
    @Test
    public void testIncludesRelativeToBasedirMatchNothing(CheckstyleViolationCheckMojo mojo) throws Exception {
        project.addCompileSourceRoot("src/main/java");

        Execution execution = execute(mojo);

        assertNull(execution.failure, () -> "Unexpected failure: " + execution.failure);
        assertTrue(
                execution.output.contains("Added 0 source files found in"),
                () -> "Expected no source files to be selected in: " + execution.output);
        assertNotChecked(execution, "Included.java", "Other.java");
    }

    /** MCHECKSTYLE-420: excludes are matched against the path relative to the source directory, as includes are. */
    @Basedir("/check-scenarios/MCHECKSTYLE-420-includes")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @MojoParameter(name = "excludes", value = "org/other/**")
    @Test
    public void testExcludesRelativeToSourceDirectory(CheckstyleViolationCheckMojo mojo) throws Exception {
        project.addCompileSourceRoot("src/main/java");

        Execution execution = execute(mojo);

        assertEquals(
                "You have 1 Checkstyle violation (error: 1).",
                execution.failure(MojoFailureException.class).getMessage());
        assertChecked(execution, "Included.java");
        assertNotChecked(execution, "Other.java");
    }

    /** check-tests-only: a project with test sources only is checked, and failsOnError reports the error count. */
    @Basedir("/check-scenarios/check-tests-only")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @Test
    public void testOnlyTestSources(CheckstyleViolationCheckMojo mojo) throws Exception {
        project.addTestCompileSourceRoot("src/test/java");

        Execution execution = execute(mojo);

        MojoExecutionException failure = execution.failure(MojoExecutionException.class);
        assertEquals("Failed during checkstyle execution", failure.getMessage());
        assertTrue(
                Pattern.compile("There are \\d+ errors reported by Checkstyle")
                        .matcher(failure.getCause().getMessage())
                        .find(),
                () -> "Unexpected cause: " + failure.getCause().getMessage());
    }

    /** MCHECKSTYLE-337: the plain output file lists the violations. */
    @Basedir("/check-scenarios/MCHECKSTYLE-337")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @Test
    public void testPlainOutputFile(CheckstyleViolationCheckMojo mojo) throws Exception {
        project.addCompileSourceRoot("src/main/java");
        Locale defaultLocale = Locale.getDefault();
        Locale.setDefault(Locale.US);
        try {
            Execution execution = execute(mojo);

            assertEquals(
                    "You have 1 Checkstyle violation (error: 1).",
                    execution.failure(MojoFailureException.class).getMessage());
        } finally {
            Locale.setDefault(defaultLocale);
        }
        File plainOutput = new File(project.getBasedir(), "target/checkstyle-result.txt");
        assertTrue(plainOutput.exists(), "Plain output file exists");
        String text = new String(Files.readAllBytes(plainOutput.toPath()), StandardCharsets.UTF_8);
        assertTrue(
                text.contains("'{' at column 1 should be on the previous line. [LeftCurly]"),
                () -> "Unexpected plain output: " + text);
    }

    /** MCHECKSTYLE-675: an error is reported to the build context with its file, line and column. */
    @Basedir("/check-scenarios/check-fail")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @Test
    public void testViolationIsReportedToBuildContext(CheckstyleViolationCheckMojo mojo) throws Exception {
        project.addCompileSourceRoot("src/main/java");

        Execution execution = execute(mojo);

        execution.failure(MojoFailureException.class);
        File file = new File(project.getBasedir(), "src/main/java/org/MyClass.java");
        verify(buildContext).removeMessages(file);
        ArgumentCaptor<Integer> line = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(buildContext)
                .addMessage(
                        eq(file),
                        line.capture(),
                        anyInt(),
                        message.capture(),
                        eq(BuildContext.SEVERITY_ERROR),
                        isNull());
        String logged = "MyClass.java:[" + line.getValue() + ",";
        assertTrue(execution.output.contains(logged), () -> "Line " + line.getValue() + " not in: " + execution.output);
        assertTrue(message.getValue().contains("LeftCurly"), () -> "Unexpected message: " + message.getValue());
    }

    /** MCHECKSTYLE-675: with a violation severity of warning, the warnings are reported with the warning severity. */
    @Basedir("/check-scenarios/MCHECKSTYLE-268")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @Test
    public void testWarningIsReportedToBuildContext(CheckstyleViolationCheckMojo mojo) throws Exception {
        project.addCompileSourceRoot("src/main/java");

        execute(mojo).failure(MojoFailureException.class);

        verify(buildContext, never())
                .addMessage(any(), anyInt(), anyInt(), anyString(), eq(BuildContext.SEVERITY_ERROR), any());
        verify(buildContext, times(3))
                .addMessage(any(), anyInt(), anyInt(), anyString(), eq(BuildContext.SEVERITY_WARNING), isNull());
    }

    /** MCHECKSTYLE-675: without a violation, nothing is reported to the build context. */
    @Basedir("/check-scenarios/MCHECKSTYLE-412")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @Test
    public void testNoMessageWithoutViolation(CheckstyleViolationCheckMojo mojo) throws Exception {
        project.addCompileSourceRoot("src/main/java");

        Execution execution = execute(mojo);

        assertNull(execution.failure, () -> "Unexpected failure: " + execution.failure);
        verifyNoInteractions(buildContext);
    }

    /** #308: the violations are written as XPath suppressions, and the build does not fail on them. */
    @Basedir("/check-scenarios/generate-suppressions")
    @InjectMojo(goal = "generate-suppressions", pom = "pom.xml")
    @Test
    public void testGenerateSuppressions(GenerateSuppressionsMojo mojo) throws Exception {
        project.addCompileSourceRoot("src/main/java");

        Execution execution = execute(mojo);

        assertNull(execution.failure, "The build must not fail on violations");
        File suppressions = new File(project.getBasedir(), "target/checkstyle-xpath-suppressions.xml");
        String text = new String(Files.readAllBytes(suppressions.toPath()), StandardCharsets.UTF_8);
        assertTrue(text.contains("<suppressions>"), () -> "Unexpected suppressions: " + text);
        assertEquals(3, count(text, "<suppress-xpath"), () -> "Unexpected suppressions: " + text);
        assertEquals(2, count(text, "checks=\"LeftCurlyCheck\""), () -> "Unexpected suppressions: " + text);
        assertTrue(
                text.contains("checks=\"EmptyStatementCheck\"")
                        && text.contains("files=\"MyClass.java\"")
                        && text.contains("query=\"/COMPILATION_UNIT/CLASS_DEF[./IDENT[@text='MyClass']]/OBJBLOCK\""),
                () -> "Unexpected suppressions: " + text);
        assertTrue(
                execution.output.contains("Wrote 3 XPath suppressions to " + suppressions),
                () -> "Missing the result in: " + execution.output);
    }

    /** #308: without violations the file is empty, and the log says so. */
    @Basedir("/check-scenarios/generate-suppressions")
    @InjectMojo(goal = "generate-suppressions", pom = "pom.xml")
    @MojoParameter(name = "excludes", value = "**/MyClass.java")
    @Test
    public void testGenerateSuppressionsWithoutViolations(GenerateSuppressionsMojo mojo) throws Exception {
        project.addCompileSourceRoot("src/main/java");

        Execution execution = execute(mojo);

        assertNull(execution.failure, "The build must not fail");
        File suppressions = new File(project.getBasedir(), "target/checkstyle-xpath-suppressions.xml");
        assertEquals(0, suppressions.length(), "An empty file is written");
        assertTrue(
                execution.output.contains("No violations to suppress, the XPath suppressions file is empty"),
                () -> "Missing the result in: " + execution.output);
    }

    /**
     * #308: a generated file suppresses the violations through the SuppressionXpathFilter module of the
     * configuration. The file is the one {@link #testGenerateSuppressions} generates.
     */
    @Basedir("/check-scenarios/xpath-suppressions-adopted")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @Test
    public void testGeneratedSuppressionsAreApplied(CheckstyleViolationCheckMojo mojo) throws Exception {
        project.addCompileSourceRoot("src/main/java");

        Execution execution = execute(mojo);

        assertNull(execution.failure, () -> "The violations are suppressed: " + execution.output);
        assertTrue(
                execution.output.contains("You have 0 Checkstyle violations."),
                () -> "Unexpected output: " + execution.output);
    }

    /** #308: the suppressionsLocation parameter reads SuppressionFilter files: it loads a generated XPath file but suppresses nothing. */
    @Basedir("/check-scenarios/generate-suppressions")
    @InjectMojo(goal = "check", pom = "pom.xml")
    @MojoParameter(
            name = "suppressionsLocation",
            value = "../xpath-suppressions-adopted/checkstyle-xpath-suppressions.xml")
    @Test
    public void testGeneratedSuppressionsAsSuppressionsLocation(CheckstyleViolationCheckMojo mojo) throws Exception {
        project.addCompileSourceRoot("src/main/java");

        Execution execution = execute(mojo);

        assertEquals(
                "You have 3 Checkstyle violations (error: 3).",
                execution.failure(MojoFailureException.class).getMessage());
    }

    private static String causeMessages(Throwable failure) {
        StringBuilder messages = new StringBuilder();
        for (Throwable t = failure; t != null; t = t.getCause()) {
            messages.append(t.getMessage()).append('\n');
        }
        return messages.toString();
    }

    private String readResult(CheckstyleViolationCheckMojo mojo) throws Exception {
        File outputFile =
                (File) org.apache.maven.api.plugin.testing.MojoExtension.getVariableValueFromObject(mojo, "outputFile");
        assertNotNull(outputFile);
        return new String(Files.readAllBytes(outputFile.toPath()), StandardCharsets.UTF_8);
    }

    /** Asserts that a violation was logged for each of the given files, i.e. that they were checked. */
    private static void assertChecked(Execution execution, String... fileNames) {
        for (String fileName : fileNames) {
            assertTrue(
                    execution.output.contains(fileName + ":["),
                    () -> fileName + " was not checked: " + execution.output);
        }
    }

    /** Asserts that no violation was logged for any of the given files, i.e. that they were not checked. */
    private static void assertNotChecked(Execution execution, String... fileNames) {
        for (String fileName : fileNames) {
            assertFalse(
                    execution.output.contains(fileName + ":["), () -> fileName + " was checked: " + execution.output);
        }
    }

    private static int count(String text, String part) {
        int count = 0;
        for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + part.length())) {
            count++;
        }
        return count;
    }

    /**
     * Runs the mojo, recording what it logs and what the executor writes to the standard error stream.
     */
    private static Execution execute(AbstractMojo mojo) throws Exception {
        StringBuilder pluginLog = new StringBuilder();
        mojo.setLog(new RecordingLog(pluginLog));

        Exception failure = null;
        try (StandardErrorCapture err = new StandardErrorCapture()) {
            try {
                mojo.execute();
            } catch (MojoExecutionException | MojoFailureException e) {
                failure = e;
            }
            return new Execution(pluginLog + err.text(), failure);
        }
    }

    private static final class Execution {
        private final String output;

        private final Exception failure;

        private Execution(String output, Exception failure) {
            this.output = output;
            this.failure = failure;
        }

        private <T extends Exception> T failure(Class<T> type) {
            assertNotNull(failure, "The build must fail");
            return assertThrows(type, () -> {
                throw failure;
            });
        }
    }

    private static final class RecordingLog extends SystemStreamLog {
        private final StringBuilder lines;

        private RecordingLog(StringBuilder lines) {
            this.lines = lines;
        }

        @Override
        public void info(CharSequence content) {
            lines.append("[INFO] ").append(content).append('\n');
        }

        @Override
        public void warn(CharSequence content) {
            lines.append("[WARNING] ").append(content).append('\n');
        }

        @Override
        public void error(CharSequence content) {
            lines.append("[ERROR] ").append(content).append('\n');
        }
    }
}
