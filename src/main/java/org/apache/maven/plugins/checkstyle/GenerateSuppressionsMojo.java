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
import javax.inject.Named;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import com.puppycrawl.tools.checkstyle.api.CheckstyleException;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.annotations.ResolutionScope;
import org.apache.maven.plugins.checkstyle.exec.CheckstyleExecutor;
import org.apache.maven.plugins.checkstyle.exec.CheckstyleExecutorException;
import org.apache.maven.plugins.checkstyle.exec.CheckstyleExecutorRequest;
import org.sonatype.plexus.build.incremental.BuildContext;

/**
 * Writes an XPath suppressions file for the current Checkstyle violations, as the Checkstyle command line does
 * with <code>--generate-xpath-suppression</code>. Use the file to adopt a ruleset on existing code: the
 * violations it lists are suppressed, new ones are reported.
 * <p>
 * The goal takes the same configuration, source and file selection parameters as <code>checkstyle:check</code>,
 * and never fails the build because of violations. Violations that the <code>suppressionsLocation</code> file already
 * suppresses are not written again. Parameters that only concern <code>checkstyle:check</code>, such as
 * <code>outputFile</code> and <code>failOnViolation</code>, have no effect.
 * <p>
 * The file is written for the <code>SuppressionXpathFilter</code> module, which has to be added to the
 * <code>TreeWalker</code> of the configuration. The <code>suppressionsLocation</code> parameter, which configures
 * the <code>SuppressionFilter</code> module, does not read it.
 *
 * @since 3.7.0
 */
@Mojo(name = "generate-suppressions", requiresDependencyResolution = ResolutionScope.NONE, threadSafe = true)
public class GenerateSuppressionsMojo extends CheckstyleViolationCheckMojo {

    /**
     * Specifies the path and filename to write the XPath suppressions to. An existing file is overwritten. The
     * file is empty if there are no violations.
     *
     * @since 3.7.0
     */
    @Parameter(
            property = "checkstyle.xpath.suppressions.file",
            defaultValue = "${project.build.directory}/checkstyle-xpath-suppressions.xml")
    private File xpathSuppressionsFile;

    @Inject
    public GenerateSuppressionsMojo(
            final @Named("default") CheckstyleExecutor checkstyleExecutor, final BuildContext buildContext) {
        super(checkstyleExecutor, buildContext);
    }

    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {
        if (isSkipped()) {
            return;
        }
        if (isSkipExec()) {
            getLog().info("Not generating XPath suppressions because skipExec is set.");
            return;
        }

        String effectiveConfigLocation = getEffectiveConfigLocation();

        ClassLoader currentClassLoader = Thread.currentThread().getContextClassLoader();
        try {
            CheckstyleExecutorRequest request = createRequest(effectiveConfigLocation);
            request.setXpathSuppressionsFile(xpathSuppressionsFile).setFailsOnError(false);
            checkstyleExecutor.executeCheckstyle(request);
        } catch (CheckstyleException e) {
            throw new MojoExecutionException("Failed during checkstyle configuration", e);
        } catch (CheckstyleExecutorException e) {
            throw new MojoExecutionException("Failed during checkstyle execution", e);
        } finally {
            // be sure to restore original context classloader
            Thread.currentThread().setContextClassLoader(currentClassLoader);
        }

        int count;
        try {
            count = countSuppressions(xpathSuppressionsFile);
        } catch (IOException e) {
            throw new MojoExecutionException("Unable to read " + xpathSuppressionsFile, e);
        }
        if (count == 0) {
            getLog().info("No violations to suppress, the XPath suppressions file is empty: " + xpathSuppressionsFile);
        } else {
            getLog().info("Wrote " + count + " XPath suppression" + (count > 1 ? "s" : "") + " to "
                    + xpathSuppressionsFile);
        }
    }

    private static int countSuppressions(File file) throws IOException {
        String content = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        int count = 0;
        for (int i = content.indexOf("<suppress-xpath"); i >= 0; i = content.indexOf("<suppress-xpath", i + 1)) {
            count++;
        }
        return count;
    }
}
