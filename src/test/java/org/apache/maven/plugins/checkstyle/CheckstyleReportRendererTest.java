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

import java.io.File;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * GH-605: the ruleset named in the report must not expose paths of the build machine.
 */
public class CheckstyleReportRendererTest {

    @TempDir
    File basedir;

    @Test
    public void testRelativeLocationIsKept() {
        assertEquals(
                "src/main/config/cs.xml", CheckstyleReportRenderer.displayRuleset("src/main/config/cs.xml", basedir));
    }

    @Test
    public void testClasspathResourceIsKept() {
        assertEquals("sun_checks.xml", CheckstyleReportRenderer.displayRuleset("sun_checks.xml", basedir));
        assertEquals(
                "config/maven_checks.xml", CheckstyleReportRenderer.displayRuleset("config/maven_checks.xml", basedir));
    }

    @Test
    public void testUrlIsKept() {
        String url = "https://example.org/rules/cs.xml";
        assertEquals(url, CheckstyleReportRenderer.displayRuleset(url, basedir));
    }

    @Test
    public void testAbsoluteLocationInProjectIsRelative() {
        File ruleset = new File(basedir, "config/cs.xml");
        assertEquals("config/cs.xml", CheckstyleReportRenderer.displayRuleset(ruleset.getAbsolutePath(), basedir));
    }

    @Test
    public void testAbsoluteLocationOutsideProjectIsFileName() {
        File ruleset = new File(basedir.getParentFile(), "elsewhere/cs.xml");
        assertEquals("cs.xml", CheckstyleReportRenderer.displayRuleset(ruleset.getAbsolutePath(), basedir));
    }

    @Test
    public void testFileUrlOutsideProjectIsFileName() {
        File ruleset = new File(basedir.getParentFile(), "elsewhere/cs.xml");
        assertEquals(
                "cs.xml",
                CheckstyleReportRenderer.displayRuleset(ruleset.toURI().toString(), basedir));
    }

    @Test
    public void testFileUrlInProjectIsRelative() {
        File ruleset = new File(basedir, "config/cs.xml");
        assertEquals(
                "config/cs.xml",
                CheckstyleReportRenderer.displayRuleset(ruleset.toURI().toString(), basedir));
    }

    @Test
    public void testNull() {
        assertNull(CheckstyleReportRenderer.displayRuleset(null, basedir));
    }
}
