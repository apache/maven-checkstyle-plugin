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
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import com.puppycrawl.tools.checkstyle.ModuleFactory;
import com.puppycrawl.tools.checkstyle.PackageNamesLoader;
import com.puppycrawl.tools.checkstyle.PackageObjectFactory;
import com.puppycrawl.tools.checkstyle.TreeWalkerFilter;
import com.puppycrawl.tools.checkstyle.api.AuditEvent;
import com.puppycrawl.tools.checkstyle.api.BeforeExecutionFileFilter;
import com.puppycrawl.tools.checkstyle.api.CheckstyleException;
import com.puppycrawl.tools.checkstyle.api.Configuration;
import com.puppycrawl.tools.checkstyle.api.Filter;
import com.puppycrawl.tools.checkstyle.api.SeverityLevel;
import org.apache.commons.lang3.StringUtils;
import org.apache.maven.doxia.sink.Sink;
import org.apache.maven.doxia.tools.SiteTool;
import org.apache.maven.doxia.util.DoxiaUtils;
import org.apache.maven.plugins.checkstyle.exec.CheckstyleResults;
import org.apache.maven.project.MavenProject;
import org.apache.maven.reporting.AbstractMavenReportRenderer;
import org.codehaus.plexus.i18n.I18N;

/**
 * Generate a report based on CheckstyleResults.
 */
public class CheckstyleReportRenderer extends AbstractMavenReportRenderer {
    private static final Pattern URL_SCHEME = Pattern.compile("^[a-zA-Z][a-zA-Z0-9+.-]+:");

    private static final int TEXT_SIMPLE = 1;
    private static final int TEXT_TITLE = 2;
    private static final int TEXT_ABBREV = 3;

    private final I18N i18n;

    private final Locale locale;

    private final MavenProject project;

    private final Configuration checkstyleConfig;

    private final boolean enableRulesSummary;

    private final boolean showRulesWithoutViolation;

    private final boolean enableSeveritySummary;

    private final boolean enableFilesSummary;

    private final boolean hideEmptySections;

    private final SiteTool siteTool;

    private String xrefLocation;

    private String xrefTestLocation;

    private List<File> testSourceDirectories;

    private List<String> treeWalkerNames = Collections.singletonList("TreeWalker");

    private final String ruleset;

    private String rulesetLink;

    private final CheckstyleResults results;

    /** Resolves configured module names to classes, created when first needed. */
    private ModuleFactory moduleFactory;

    public CheckstyleReportRenderer(
            Sink sink,
            I18N i18n,
            Locale locale,
            MavenProject project,
            SiteTool siteTool,
            String ruleset,
            String xrefLocation,
            String xrefTestLocation,
            List<File> testSourceDirectories,
            boolean enableRulesSummary,
            boolean showRulesWithoutViolation,
            boolean enableSeveritySummary,
            boolean enableFilesSummary,
            boolean hideEmptySections,
            CheckstyleResults results) {
        super(sink);
        this.i18n = i18n;
        this.locale = locale;
        this.project = project;
        this.siteTool = siteTool;
        this.ruleset = ruleset;
        this.xrefLocation = xrefLocation;
        this.xrefTestLocation = xrefTestLocation;
        this.testSourceDirectories = testSourceDirectories;
        this.enableRulesSummary = enableRulesSummary;
        this.showRulesWithoutViolation = showRulesWithoutViolation;
        this.enableSeveritySummary = enableSeveritySummary;
        this.enableFilesSummary = enableFilesSummary;
        this.hideEmptySections = hideEmptySections;
        this.results = results;
        this.checkstyleConfig = results.getConfiguration();
    }

    @Override
    public String getTitle() {
        return getI18nString("title");
    }

    /**
     * @param key the key
     * @return the translated string
     */
    private String getI18nString(String key) {
        return i18n.getString("checkstyle-report", locale, "report.checkstyle." + key);
    }

    @Override
    protected void renderBody() {
        startSection(getTitle());

        sink.paragraph();
        sink.text(getI18nString("checkstylelink") + " ");
        sink.link("https://checkstyle.org/");
        sink.text("Checkstyle");
        sink.link_();
        String version = getCheckstyleVersion();
        if (version != null) {
            sink.text(" ");
            sink.text(version);
        }
        sink.text(" ");
        renderRuleset();
        sink.text(".");
        sink.paragraph_();

        renderSeveritySummarySection();

        renderFilesSummarySection();

        renderRulesSummarySection();

        renderDetailsSection();

        endSection();
    }

    /**
     * Renders the ruleset of the intro sentence. The ruleset is a link if the report has a copy of it.
     */
    private void renderRuleset() {
        String name = displayRuleset(ruleset, project.getBasedir());
        String format = getI18nString("ruleset");
        int placeholder = format.indexOf("%s");
        if (rulesetLink == null || placeholder < 0 || format.contains("%%")) {
            sink.text(String.format(format, name));
            return;
        }
        sink.text(format.substring(0, placeholder));
        sink.link(rulesetLink);
        sink.text(name);
        sink.link_();
        sink.text(format.substring(placeholder + 2));
    }

    /**
     * Names a ruleset location in the report without exposing the file system of the build machine: a file in the
     * project is shown relative to the project, any other file by its name. Classpath resources and URLs are shown as
     * they are.
     *
     * @param location the configured location of the ruleset
     * @param basedir the base directory of the project
     * @return the text to show
     */
    static String displayRuleset(String location, File basedir) {
        if (location == null) {
            return null;
        }
        File file = null;
        if (URL_SCHEME.matcher(location).find()) {
            if (location.regionMatches(true, 0, "file:", 0, 5)) {
                try {
                    file = new File(new URI(location));
                } catch (URISyntaxException | IllegalArgumentException e) {
                    // not a hierarchical file URL, there is no path to hide
                    return location;
                }
            } else {
                return location;
            }
        } else if (new File(location).isAbsolute()) {
            file = new File(location);
        }
        if (file == null) {
            return location;
        }
        if (basedir != null) {
            Path base = basedir.toPath().toAbsolutePath().normalize();
            Path path = file.toPath().toAbsolutePath().normalize();
            if (path.startsWith(base) && !path.equals(base)) {
                return base.relativize(path).toString().replace('\\', '/');
            }
        }
        return file.getName();
    }

    /**
     * Link the ruleset of the intro sentence to a copy of the ruleset.
     *
     * @param rulesetLink the location of the copy, relative to the report, or {@code null} for no link
     */
    public void setRulesetLink(String rulesetLink) {
        this.rulesetLink = rulesetLink;
    }

    /**
     * Get the value of the specified property from the Checkstyle configuration.
     * If parentConfigurations is non-null and non-empty, the parent
     * configurations are searched if the property cannot be found in the
     * current configuration. If the property is still not found, the
     * specified default value will be returned.
     *
     * @param config the current Checkstyle configuration
     * @param parentConfiguration the configuration of the parent of the current configuration
     * @param propertyName the name of the property
     * @param defaultValue the default value to use if the property cannot be found in any configuration
     * @return the value of the specified property
     */
    private String getConfigProperty(
            Configuration config,
            ChainedItem<Configuration> parentConfiguration,
            String propertyName,
            String defaultValue) {
        String ret;
        try {
            ret = config.getProperty(propertyName);
        } catch (CheckstyleException e) {
            // Try to find the property in a parent, if there are any
            if (parentConfiguration != null) {
                ret = getConfigProperty(
                        parentConfiguration.value, parentConfiguration.parent, propertyName, defaultValue);
            } else {
                ret = defaultValue;
            }
        }
        return ret;
    }

    /**
     * Create the rules summary section of the report.
     */
    private void renderRulesSummarySection() {
        if (!enableRulesSummary) {
            return;
        }
        if (checkstyleConfig == null) {
            return;
        }

        // Top level should be the checker.
        boolean isChecker = "checker".equalsIgnoreCase(checkstyleConfig.getName());
        List<ConfReference> refs = isChecker ? sortConfiguration(results) : Collections.emptyList();
        if (hideEmptySections && isChecker && refs.isEmpty()) {
            return;
        }

        startSection(getI18nString("rules"));

        startTable();

        tableHeader(new String[] {
            getI18nString("rule.category"),
            getI18nString("rule"),
            getI18nString("violations"),
            getI18nString("column.severity")
        });

        if (isChecker) {
            String category = null;
            for (ConfReference ref : refs) {
                renderRuleRow(ref, results, category);

                category = ref.category;
            }
        } else {
            tableRow(new String[] {getI18nString("norule")});
        }

        endTable();

        endSection();
    }

    /**
     * Create a summary for one Checkstyle rule.
     *
     * @param ref the configuration reference for the row
     * @param results the results to summarize
     * @param previousCategory the previous row's category
     */
    private void renderRuleRow(ConfReference ref, CheckstyleResults results, String previousCategory) {
        Configuration checkerConfig = ref.configuration;
        ChainedItem<Configuration> parentConfiguration = ref.parentConfiguration;
        String ruleName = checkerConfig.getName();

        sink.tableRow();

        // column 1: rule category
        sink.tableCell();
        String category = ref.category;
        if (!category.equals(previousCategory)) {
            sink.text(category);
        }
        sink.tableCell_();

        // column 2: Rule name + configured attributes
        sink.tableCell();
        if (!"extension".equals(category)) {
            sink.link("https://checkstyle.org/checks/" + category + "/"
                    + RuleUtil.getName(ruleName).toLowerCase(Locale.ENGLISH) + ".html");
            sink.text(ruleName);
            sink.link_();
        } else {
            sink.text(ruleName);
        }

        List<String> propertyNames = new ArrayList<>(Arrays.asList(checkerConfig.getPropertyNames()));
        propertyNames.remove("severity"); // special value (deserves unique column)
        if (!propertyNames.isEmpty()) {
            sink.list();
            for (String name : propertyNames) {
                sink.listItem();

                sink.text(name);

                String value = getConfigProperty(checkerConfig, null, name, "");
                // special case, Header.header and RegexpHeader.header
                if ("header".equals(name) && ("Header".equals(ruleName) || "RegexpHeader".equals(ruleName))) {
                    String[] lines = StringUtils.split(value, "\\n");
                    int linenum = 1;
                    for (String line : lines) {
                        sink.lineBreak();
                        sink.rawText("<span style=\"color: gray\">");
                        sink.text(linenum + ":");
                        sink.rawText("</span>");
                        sink.nonBreakingSpace();
                        sink.monospaced();
                        sink.text(line);
                        sink.monospaced_();
                        linenum++;
                    }
                } else if ("headerFile".equals(name) && "RegexpHeader".equals(ruleName)) {
                    sink.text(": ");
                    sink.monospaced();
                    sink.text("\"");
                    // Make the headerFile value relative to ${basedir}
                    String path =
                            siteTool.getRelativePath(value, project.getBasedir().getAbsolutePath());
                    sink.text(path.replace('\\', '/'));
                    sink.text(value);
                    sink.text("\"");
                    sink.monospaced_();
                } else {
                    sink.text(": ");
                    sink.monospaced();
                    sink.text("\"");
                    sink.text(value);
                    sink.text("\"");
                    sink.monospaced_();
                }
                sink.listItem_();
            }
            sink.list_();
        }

        sink.tableCell_();

        // column 3: rule violation count
        sink.tableCell();
        sink.text(String.valueOf(ref.violations));
        sink.tableCell_();

        // column 4: severity
        sink.tableCell();
        // Grab the severity from the rule configuration, this time use error as default value
        // Also pass along all parent configurations, so that we can try to find the severity there
        String severity = getConfigProperty(checkerConfig, parentConfiguration, "severity", "error");
        severityText(severity, TEXT_SIMPLE);
        sink.tableCell_();

        sink.tableRow_();
    }

    /**
     * Check if a violation matches a rule.
     *
     * @param event the violation to check
     * @param ruleName the name of the rule
     * @param expectedMessage a message that, if it's not null, will be matched to the message from the violation
     * @param expectedSeverity a severity that, if it's not null, will be matched to the severity from the violation
     * @return the number of rule violations
     */
    public boolean matchRule(AuditEvent event, String ruleName, String expectedMessage, String expectedSeverity) {
        if (!ruleName.equals(RuleUtil.getName(event))) {
            return false;
        }

        // check message too, for those that have a specific one.
        // like GenericIllegalRegexp and Regexp
        if (expectedMessage != null) {
            // event.getMessage() uses java.text.MessageFormat in its implementation.
            // Read MessageFormat Javadoc about single quote:
            // https://docs.oracle.com/javase/8/docs/api/java/text/MessageFormat.html
            String msgWithoutSingleQuote = expectedMessage.replace("'", "");

            if (!(expectedMessage.equals(event.getMessage()) || msgWithoutSingleQuote.equals(event.getMessage()))) {
                return false;
            }
        }
        // Check the severity. This helps to distinguish between
        // different configurations for the same rule, where each
        // configuration has a different severity, like JavadocMethod.
        // See also https://issues.apache.org/jira/browse/MCHECKSTYLE-41
        if (expectedSeverity != null) {
            if (!expectedSeverity.equals(event.getSeverityLevel().getName())) {
                return false;
            }
        }
        return true;
    }

    private void renderSeveritySummarySection() {
        if (!enableSeveritySummary) {
            return;
        }

        startSection(getI18nString("summary"));

        startTable();

        sink.tableRow();
        sink.tableHeaderCell();
        sink.text(getI18nString("files"));
        sink.tableHeaderCell_();

        sink.tableHeaderCell();
        severityText("info", TEXT_TITLE);
        sink.tableHeaderCell_();

        sink.tableHeaderCell();
        severityText("warning", TEXT_TITLE);
        sink.tableHeaderCell_();

        sink.tableHeaderCell();
        severityText("error", TEXT_TITLE);
        sink.tableHeaderCell_();
        sink.tableRow_();

        tableRow(new String[] {
            String.valueOf(results.getFileCount()),
            String.valueOf(results.getSeverityCount(SeverityLevel.INFO)),
            String.valueOf(results.getSeverityCount(SeverityLevel.WARNING)),
            String.valueOf(results.getSeverityCount(SeverityLevel.ERROR))
        });

        endTable();

        endSection();
    }

    private void renderFilesSummarySection() {
        if (!enableFilesSummary) {
            return;
        }

        if (hideEmptySections && !hasViolations()) {
            return;
        }

        startSection(getI18nString("files"));

        startTable();

        sink.tableRow();
        sink.tableHeaderCell();
        sink.text(getI18nString("file"));
        sink.tableHeaderCell_();
        sink.tableHeaderCell();
        severityText("info", TEXT_ABBREV);
        sink.tableHeaderCell_();
        sink.tableHeaderCell();
        severityText("warning", TEXT_ABBREV);
        sink.tableHeaderCell_();
        sink.tableHeaderCell();
        severityText("error", TEXT_ABBREV);
        sink.tableHeaderCell_();
        sink.tableRow_();

        // Sort the files before writing them to the report
        List<String> fileList = new ArrayList<>(results.getFiles().keySet());
        fileList.sort(null);

        for (String filename : fileList) {
            List<AuditEvent> violations = results.getFileViolations(filename);
            if (violations.isEmpty()) {
                // skip files without violations
                continue;
            }

            sink.tableRow();

            sink.tableCell();
            sink.link("#" + DoxiaUtils.encodeId(filename));
            sink.text(filename);
            sink.link_();
            sink.tableCell_();

            sink.tableCell();
            sink.text(String.valueOf(results.getSeverityCount(violations, SeverityLevel.INFO)));
            sink.tableCell_();

            sink.tableCell();
            sink.text(String.valueOf(results.getSeverityCount(violations, SeverityLevel.WARNING)));
            sink.tableCell_();

            sink.tableCell();
            sink.text(String.valueOf(results.getSeverityCount(violations, SeverityLevel.ERROR)));
            sink.tableCell_();

            sink.tableRow_();
        }

        endTable();

        endSection();
    }

    private void renderDetailsSection() {
        if (hideEmptySections && !hasViolations()) {
            return;
        }

        startSection(getI18nString("details"));

        // Sort the files before writing their details to the report
        List<String> fileList = new ArrayList<>(results.getFiles().keySet());
        fileList.sort(null);

        for (String file : fileList) {
            List<AuditEvent> violations = results.getFileViolations(file);

            if (violations.isEmpty()) {
                // skip files without violations
                continue;
            }

            startSection(file);

            startTable();

            tableHeader(new String[] {
                getI18nString("column.severity"),
                getI18nString("rule.category"),
                getI18nString("rule"),
                getI18nString("column.message"),
                getI18nString("column.line")
            });

            renderFileEvents(violations, file);

            endTable();

            endSection();
        }

        endSection();
    }

    /**
     * @return <code>true</code> if at least one file has a violation
     */
    private boolean hasViolations() {
        for (String filename : results.getFiles().keySet()) {
            if (!results.getFileViolations(filename).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private void renderFileEvents(List<AuditEvent> eventList, String filename) {
        for (AuditEvent event : eventList) {
            SeverityLevel level = event.getSeverityLevel();

            sink.tableRow();

            sink.tableCell();
            severityText(level.getName(), TEXT_SIMPLE);
            sink.tableCell_();

            sink.tableCell();
            String category = RuleUtil.getCategory(event);
            if (category != null) {
                sink.text(category);
            }
            sink.tableCell_();

            sink.tableCell();
            String ruleName = RuleUtil.getName(event);
            if (ruleName != null) {
                sink.text(ruleName);
            }
            sink.tableCell_();

            sink.tableCell();
            sink.text(event.getMessage());
            sink.tableCell_();

            sink.tableCell();

            int line = event.getLine();
            String effectiveXrefLocation = getEffectiveXrefLocation(eventList);
            if (effectiveXrefLocation != null && line != 0) {
                sink.link(effectiveXrefLocation + "/" + filename.replaceAll("\\.java$", ".html") + "#L" + line);
                sink.text(String.valueOf(line));
                sink.link_();
            } else if (line != 0) {
                sink.text(String.valueOf(line));
            }
            sink.tableCell_();

            sink.tableRow_();
        }
    }

    private String getEffectiveXrefLocation(List<AuditEvent> eventList) {
        String absoluteFilename = eventList.get(0).getFileName();
        if (isTestSource(absoluteFilename)) {
            return xrefTestLocation;
        } else {
            return xrefLocation;
        }
    }

    private boolean isTestSource(final String absoluteFilename) {
        for (File testSourceDirectory : testSourceDirectories) {
            if (absoluteFilename.startsWith(testSourceDirectory.getAbsolutePath())) {
                return true;
            }
        }

        return false;
    }

    public void setTreeWalkerNames(List<String> treeWalkerNames) {
        this.treeWalkerNames = treeWalkerNames;
    }

    /**
     * Render the name of the given severity level as text, without the site skin's severity images.
     *
     * @param level one of <code>INFO</code>, <code>WARNING</code> or <code>ERROR</code> constants
     * @param textType one of <code>TEXT_SIMPLE</code>, <code>TEXT_TITLE</code> or <code>TEXT_ABBREV</code> constants
     */
    private void severityText(String level, int textType) {
        String suffix;
        switch (textType) {
            case TEXT_TITLE:
                suffix = "s";
                break;
            case TEXT_ABBREV:
                suffix = "s.abbrev";
                break;
            default:
                suffix = "";
        }
        sink.text(getI18nString(level + suffix));
    }

    /**
     * Get the effective Checkstyle version at runtime.
     *
     * @return the MANIFEST implementation version of Checkstyle API package (can be <code>null</code>)
     */
    private String getCheckstyleVersion() {
        Package checkstyleApiPackage = Configuration.class.getPackage();

        return checkstyleApiPackage == null ? null : checkstyleApiPackage.getImplementationVersion();
    }

    private List<ConfReference> sortConfiguration(CheckstyleResults results) {
        List<ConfReference> result = new ArrayList<>();

        sortConfiguration(result, checkstyleConfig, null, results);

        result.sort(null);

        return result;
    }

    private void sortConfiguration(
            List<ConfReference> result,
            Configuration config,
            ChainedItem<Configuration> parent,
            CheckstyleResults results) {
        for (Configuration childConfig : config.getChildren()) {
            String ruleName = childConfig.getName();

            if (treeWalkerNames.contains(ruleName)) {
                // special subcase: TreeWalker is the parent of multiple rules, not an effective rule
                sortConfiguration(result, childConfig, new ChainedItem<>(config, parent), results);
            } else {
                String fixedmessage = getConfigProperty(childConfig, null, "message", null);
                // Grab the severity from the rule configuration. Do not set default value here as
                // it breaks our rule aggregate section entirely.  The counts are off but this is
                // not appropriate fix location per MCHECKSTYLE-365.
                String configSeverity = getConfigProperty(childConfig, null, "severity", null);
                // the configured name may be a fully qualified class name or end with "Check", the rule name of an
                // event never does: compare both the same way
                String ruleNameToMatch = RuleUtil.getName(ruleName);

                // count rule violations
                long violations = 0;
                AuditEvent lastMatchedEvent = null;
                for (List<AuditEvent> errors : results.getFiles().values()) {
                    for (AuditEvent event : errors) {
                        if (matchRule(event, ruleNameToMatch, fixedmessage, configSeverity)) {
                            lastMatchedEvent = event;
                            violations++;
                        }
                    }
                }

                if (violations > 0) {
                    // Rule with violations: the source name of a violation is the fully qualified class name of
                    // the check, which gives the category.
                    String category = RuleUtil.getCategory(lastMatchedEvent);

                    result.add(new ConfReference(category, childConfig, parent, violations, result.size()));
                } else if (showRulesWithoutViolation) {
                    // Rule without violations, listed on request: there is no violation to take the category from,
                    // and the configured name may be a short name like "LineLength". Resolve the configured name
                    // to the class of the module, as Checkstyle does, to get the fully qualified class name.
                    Class<?> moduleClass = getModuleClass(ruleName);

                    // Filters, like SuppressWarningsFilter, are configured like rules, but they are no rules and
                    // never cause violations: leave them out. A module which cannot be resolved is listed anyway.
                    if (moduleClass == null || !isFilter(moduleClass)) {
                        // Take the category from the class name. If the module cannot be resolved, take it from the
                        // configured name: a fully qualified class name still gives the right category, a short
                        // name gives "extension".
                        String category = RuleUtil.getCategory(moduleClass == null ? ruleName : moduleClass.getName());

                        result.add(new ConfReference(category, childConfig, parent, 0, result.size()));
                    }
                }
                // else: rule without violations, not listed by default (see showRulesWithoutViolation)
            }
        }
    }

    /**
     * Resolve a configured module name, which may be a short name like <code>LineLength</code> or a fully qualified
     * class name, to the class of the module the way Checkstyle does.
     *
     * @param moduleName the configured module name
     * @return the class of the module, or <code>null</code> if it cannot be resolved
     */
    private Class<?> getModuleClass(String moduleName) {
        try {
            if (moduleFactory == null) {
                ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
                if (classLoader == null) {
                    classLoader = PackageNamesLoader.class.getClassLoader();
                }
                moduleFactory = new PackageObjectFactory(PackageNamesLoader.getPackageNames(classLoader), classLoader);
            }
            return moduleFactory.createModule(moduleName).getClass();
        } catch (CheckstyleException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    /**
     * Whether a module is a filter: filters are configured like rules, but are no rules and never cause violations.
     *
     * @param moduleClass the class of the module
     * @return <code>true</code> if the module is a filter
     */
    private static boolean isFilter(Class<?> moduleClass) {
        return Filter.class.isAssignableFrom(moduleClass)
                || TreeWalkerFilter.class.isAssignableFrom(moduleClass)
                || BeforeExecutionFileFilter.class.isAssignableFrom(moduleClass);
    }

    private static class ConfReference implements Comparable<ConfReference> {
        private final String category;
        private final Configuration configuration;
        private final ChainedItem<Configuration> parentConfiguration;
        private final long violations;
        private final int count;

        ConfReference(
                String category,
                Configuration configuration,
                ChainedItem<Configuration> parentConfiguration,
                long violations,
                int count) {
            this.category = category;
            this.configuration = configuration;
            this.parentConfiguration = parentConfiguration;
            this.violations = violations;
            this.count = count;
        }

        @Override
        public int compareTo(ConfReference o) {
            int compare = category.compareTo(o.category);
            if (compare == 0) {
                compare = configuration.getName().compareTo(o.configuration.getName());
            }
            return compare == 0 ? (o.count - count) : compare;
        }
    }

    private static class ChainedItem<T> {
        private final ChainedItem<T> parent;

        private final T value;

        ChainedItem(T value, ChainedItem<T> parent) {
            this.parent = parent;
            this.value = value;
        }
    }
}
