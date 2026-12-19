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

import javax.inject.Inject;
import javax.inject.Named;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.net.MalformedURLException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import com.puppycrawl.tools.checkstyle.Checker;
import com.puppycrawl.tools.checkstyle.ConfigurationLoader;
import com.puppycrawl.tools.checkstyle.ConfigurationLoader.IgnoredModulesOptions;
import com.puppycrawl.tools.checkstyle.DefaultConfiguration;
import com.puppycrawl.tools.checkstyle.PackageNamesLoader;
import com.puppycrawl.tools.checkstyle.PropertiesExpander;
import com.puppycrawl.tools.checkstyle.XpathFileGeneratorAstFilter;
import com.puppycrawl.tools.checkstyle.XpathFileGeneratorAuditListener;
import com.puppycrawl.tools.checkstyle.api.AuditEvent;
import com.puppycrawl.tools.checkstyle.api.AuditListener;
import com.puppycrawl.tools.checkstyle.api.CheckstyleException;
import com.puppycrawl.tools.checkstyle.api.Configuration;
import com.puppycrawl.tools.checkstyle.api.Filter;
import com.puppycrawl.tools.checkstyle.api.SeverityLevel;
import com.puppycrawl.tools.checkstyle.filters.SuppressionFilter;
import org.apache.commons.lang3.StringUtils;
import org.apache.maven.artifact.Artifact;
import org.apache.maven.artifact.DependencyResolutionRequiredException;
import org.apache.maven.model.Resource;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.resource.ResourceManager;
import org.codehaus.plexus.resource.loader.FileResourceCreationException;
import org.codehaus.plexus.resource.loader.FileResourceLoader;
import org.codehaus.plexus.resource.loader.ResourceNotFoundException;
import org.codehaus.plexus.util.FileUtils;
import org.eclipse.sisu.Typed;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @author Olivier Lamy
 * @since 2.5
 */
@Named
@Typed(CheckstyleExecutor.class)
public class DefaultCheckstyleExecutor implements CheckstyleExecutor {

    private static final Logger logger = LoggerFactory.getLogger(DefaultCheckstyleExecutor.class);

    private final ResourceManager locator;

    private final ResourceManager licenseLocator;

    @Inject
    public DefaultCheckstyleExecutor(
            final @Named("default") ResourceManager locator, final @Named("license") ResourceManager licenseLocator) {
        this.locator = locator;
        this.licenseLocator = licenseLocator;
    }

    @Override
    public CheckstyleResults executeCheckstyle(CheckstyleExecutorRequest request)
            throws CheckstyleExecutorException, CheckstyleException {
        if (logger.isDebugEnabled()) {
            logger.debug("executeCheckstyle start headerLocation : " + request.getHeaderLocation());
        }

        SeverityLevel violationSeverity = parseViolationSeverity(request.getViolationSeverity());

        MavenProject project = request.getProject();

        configureResourceLocator(locator, request, null);

        configureResourceLocator(licenseLocator, request, request.getLicenseArtifacts());

        // Config is less critical than License, locator can still be used.
        // configureResourceLocator( configurationLocator, request, request.getConfigurationArtifacts() );

        List<File> files;
        try {
            files = getFilesToProcess(request);
        } catch (IOException e) {
            throw new CheckstyleExecutorException("Error getting files to process", e);
        }

        final String suppressionsFilePath = getSuppressionsFilePath(request);
        Filter suppressionFilter = createSuppressionFilter(suppressionsFilePath);

        Checker checker = new Checker();
        checker.setLocaleLanguage("");
        checker.setLocaleCountry("");

        // setup classloader, needed to avoid "Unable to get class information for ..." errors
        List<String> classPathStrings = new ArrayList<>();
        List<String> outputDirectories = new ArrayList<>();

        // stand-alone
        Collection<File> sourceDirectories = null;
        Collection<File> testSourceDirectories = request.getTestSourceDirectories();

        // aggregator
        Map<MavenProject, Collection<File>> sourceDirectoriesByProject = new HashMap<>();
        Map<MavenProject, Collection<File>> testSourceDirectoriesByProject = new HashMap<>();

        if (request.isAggregate()) {
            for (MavenProject childProject : request.getReactorProjects()) {
                sourceDirectories =
                        new ArrayList<>(childProject.getCompileSourceRoots().size());
                List<String> compileSourceRoots = childProject.getCompileSourceRoots();
                for (String compileSourceRoot : compileSourceRoots) {
                    sourceDirectories.add(new File(compileSourceRoot));
                }
                sourceDirectoriesByProject.put(childProject, sourceDirectories);

                testSourceDirectories =
                        new ArrayList<>(childProject.getTestCompileSourceRoots().size());
                List<String> testCompileSourceRoots = childProject.getTestCompileSourceRoots();
                for (String testCompileSourceRoot : testCompileSourceRoots) {
                    testSourceDirectories.add(new File(testCompileSourceRoot));
                }
                testSourceDirectoriesByProject.put(childProject, testSourceDirectories);

                prepareCheckstylePaths(
                        request,
                        childProject,
                        classPathStrings,
                        outputDirectories,
                        sourceDirectories,
                        testSourceDirectories);
            }
        } else {
            sourceDirectories = request.getSourceDirectories();
            prepareCheckstylePaths(
                    request, project, classPathStrings, outputDirectories, sourceDirectories, testSourceDirectories);
        }

        checker.setModuleClassLoader(Thread.currentThread().getContextClassLoader());

        if (suppressionFilter != null) {
            checker.addFilter(suppressionFilter);
        }
        Configuration configuration = getConfiguration(request);

        AuditListener xpathListener = null;
        if (request.getXpathSuppressionsFile() != null) {
            xpathListener = addXpathSuppressionsGeneration(configuration, request.getXpathSuppressionsFile());
        }
        checker.configure(configuration);

        if (xpathListener != null) {
            checker.addListener(xpathListener);
        }

        AuditListener listener = request.getListener();

        if (listener != null) {
            checker.addListener(listener);
        }

        if (request.isConsoleOutput()) {
            checker.addListener(request.getConsoleListener());
        }

        CheckstyleCheckerListener checkerListener = new CheckstyleCheckerListener(configuration);
        if (request.isAggregate()) {
            for (MavenProject childProject : request.getReactorProjects()) {
                sourceDirectories = sourceDirectoriesByProject.get(childProject);
                testSourceDirectories = testSourceDirectoriesByProject.get(childProject);
                addSourceDirectory(
                        checkerListener,
                        sourceDirectories,
                        testSourceDirectories,
                        BuildDirectoryFilter.filterResources(
                                childProject, childProject.getResources(), request.isExcludeGeneratedResources()),
                        request);
            }
        } else {
            addSourceDirectory(
                    checkerListener,
                    sourceDirectories,
                    testSourceDirectories,
                    BuildDirectoryFilter.filterResources(
                            request.getProject(), request.getResources(), request.isExcludeGeneratedResources()),
                    request);
        }

        checker.addListener(checkerListener);

        ViolationCounter violationCounter = new ViolationCounter(violationSeverity);
        checker.addListener(violationCounter);

        int nbErrors = checker.process(files);

        checker.destroy();

        int nbViolations = violationSeverity == SeverityLevel.ERROR ? nbErrors : violationCounter.getCount();
        if (nbViolations > 0) {
            StringBuilder message = new StringBuilder("There ");
            if (nbViolations == 1) {
                message.append("is");
            } else {
                message.append("are");
            }
            message.append(" ");
            message.append(nbViolations);
            if (violationSeverity == SeverityLevel.ERROR) {
                message.append(" error");
            } else {
                message.append(" violation");
            }
            if (nbViolations != 1) {
                message.append("s");
            }
            if (violationSeverity != SeverityLevel.ERROR) {
                message.append(" of severity ")
                        .append(violationSeverity.getName())
                        .append(" or higher");
            }
            message.append(" reported by Checkstyle");
            String version = getCheckstyleVersion();
            if (version != null) {
                message.append(" ");
                message.append(version);
            }
            message.append(" with ");
            message.append(request.getConfigLocation());
            message.append(" ruleset.");

            if (request.isFailsOnError()) {
                // TODO: should be a failure, not an error. Report is not meant to
                // throw an exception here (so site would
                // work regardless of config), but should record this information
                throw new CheckstyleExecutorException(message.toString());
            } else {
                logger.info(message.toString());
            }
        }

        return checkerListener.getResults();
    }

    /**
     * Parses the lowest severity level that is considered a violation.
     *
     * @param violationSeverity <code>error</code>, <code>warning</code> or <code>info</code>; <code>null</code> means
     *            <code>error</code>
     * @return the severity level
     * @throws CheckstyleExecutorException if the value is not a valid severity level
     */
    static SeverityLevel parseViolationSeverity(String violationSeverity) throws CheckstyleExecutorException {
        if (violationSeverity == null || violationSeverity.trim().isEmpty()) {
            return SeverityLevel.ERROR;
        }
        SeverityLevel level;
        try {
            level = SeverityLevel.getInstance(violationSeverity);
        } catch (IllegalArgumentException e) {
            level = null;
        }
        if (level == null || level == SeverityLevel.IGNORE) {
            throw new CheckstyleExecutorException("Invalid violationSeverity '" + violationSeverity
                    + "', valid values are 'error', 'warning' and 'info'.");
        }
        return level;
    }

    /**
     * Counts the audit events that reach a given severity level.
     */
    private static final class ViolationCounter implements AuditListener {
        private final SeverityLevel threshold;

        private int count;

        private ViolationCounter(SeverityLevel threshold) {
            this.threshold = threshold;
        }

        int getCount() {
            return count;
        }

        @Override
        public void addError(AuditEvent event) {
            SeverityLevel level = event.getSeverityLevel();
            if (level != SeverityLevel.IGNORE && level.compareTo(threshold) >= 0) {
                count++;
            }
        }

        @Override
        public void auditStarted(AuditEvent event) {}

        @Override
        public void auditFinished(AuditEvent event) {}

        @Override
        public void fileStarted(AuditEvent event) {}

        @Override
        public void fileFinished(AuditEvent event) {}

        @Override
        public void addException(AuditEvent event, Throwable throwable) {}
    }

    /**
     * Does what the Checkstyle command line does for <code>--generate-xpath-suppression</code>: adds the
     * {@code XpathFileGeneratorAstFilter} to the {@code TreeWalker} module and returns the
     * {@code XpathFileGeneratorAuditListener} that writes the suppressions.
     * <p>
     * The listener is created by reflection: its constructor takes {@code OutputStreamOptions} of
     * {@code AutomaticBean} in Checkstyle 9 but of {@code AbstractAutomaticBean} since Checkstyle 10, and the plugin
     * is compiled against only one of them.
     *
     * @param configuration the root module configuration, changed in place
     * @param file the file to write
     * @return the listener
     */
    private AuditListener addXpathSuppressionsGeneration(Configuration configuration, File file)
            throws CheckstyleExecutorException {
        Configuration treeWalker = null;
        for (Configuration child : configuration.getChildren()) {
            if ("TreeWalker".equals(child.getName())) {
                treeWalker = child;
                break;
            }
        }
        if (treeWalker instanceof DefaultConfiguration) {
            DefaultConfiguration filter = new DefaultConfiguration(XpathFileGeneratorAstFilter.class.getName());
            filter.addProperty("tabWidth", getTabWidth(configuration));
            ((DefaultConfiguration) treeWalker).addChild(filter);
        } else {
            logger.warn("The configuration has no TreeWalker module, so no XPath suppressions can be generated.");
        }

        File parent = file.getAbsoluteFile().getParentFile();
        try {
            Files.createDirectories(parent.toPath());
            OutputStream out = Files.newOutputStream(file.toPath());
            for (Constructor<?> constructor : XpathFileGeneratorAuditListener.class.getConstructors()) {
                Class<?>[] types = constructor.getParameterTypes();
                if (types.length == 2 && OutputStream.class.equals(types[0]) && types[1].isEnum()) {
                    return (AuditListener) constructor.newInstance(out, enumConstant(types[1], "CLOSE"));
                }
            }
            out.close();
        } catch (IOException | ReflectiveOperationException e) {
            throw new CheckstyleExecutorException("Unable to write the XPath suppressions to " + file, e);
        }
        throw new CheckstyleExecutorException("This Checkstyle version cannot generate XPath suppressions.");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object enumConstant(Class<?> type, String name) {
        return Enum.valueOf((Class<? extends Enum>) type, name);
    }

    /**
     * The tab width of the {@code Checker}, which the filter has to share with the {@code TreeWalker} for the
     * columns in the XPath queries to match; Checkstyle's default is 8.
     */
    private static String getTabWidth(Configuration configuration) {
        try {
            return configuration.getProperty("tabWidth");
        } catch (CheckstyleException e) {
            return "8";
        }
    }

    protected void addSourceDirectory(
            CheckstyleCheckerListener sinkListener,
            Collection<File> sourceDirectories,
            Collection<File> testSourceDirectories,
            List<Resource> resources,
            CheckstyleExecutorRequest request) {
        if (sourceDirectories != null) {
            for (File sourceDirectory : sourceDirectories) {
                if (sourceDirectory.exists()) {
                    sinkListener.addSourceDirectory(sourceDirectory);
                }
            }
        }

        if (request.isIncludeTestSourceDirectory() && (testSourceDirectories != null)) {
            for (File testSourceDirectory : testSourceDirectories) {
                if (testSourceDirectory.isDirectory()) {
                    sinkListener.addSourceDirectory(testSourceDirectory);
                }
            }
        }

        if (resources != null) {
            for (Resource resource : resources) {
                if (resource.getDirectory() != null) {
                    File resourcesDirectory = new File(resource.getDirectory());
                    if (resourcesDirectory.exists() && resourcesDirectory.isDirectory()) {
                        sinkListener.addSourceDirectory(resourcesDirectory);
                        logger.debug("Added '" + resourcesDirectory.getAbsolutePath() + "' as a source directory.");
                    }
                }
            }
        }
    }

    @Override
    public Configuration getConfiguration(CheckstyleExecutorRequest request) throws CheckstyleExecutorException {
        try {
            // Checkstyle will always use the context classloader in order
            // to load resources (dtds),
            // so we have to fix it
            ClassLoader checkstyleClassLoader = PackageNamesLoader.class.getClassLoader();
            Thread.currentThread().setContextClassLoader(checkstyleClassLoader);
            String configFile = getConfigFile(request);
            Properties overridingProperties = getOverridingProperties(request);
            IgnoredModulesOptions omitIgnoredModules;
            if (request.isOmitIgnoredModules()) {
                omitIgnoredModules = IgnoredModulesOptions.OMIT;
            } else {
                omitIgnoredModules = IgnoredModulesOptions.EXECUTE;
            }
            Configuration config = ConfigurationLoader.loadConfiguration(
                    configFile, new PropertiesExpander(overridingProperties), omitIgnoredModules);
            String effectiveEncoding =
                    request.getEncoding() != null && !request.getEncoding().isEmpty()
                            ? request.getEncoding()
                            : System.getProperty("file.encoding", "UTF-8");

            if (request.getEncoding() == null || request.getEncoding().isEmpty()) {
                logger.warn("File encoding has not been set, using platform encoding " + effectiveEncoding
                        + ", i.e. build is platform dependent!");
            }

            if ("Checker".equals(config.getName())
                    || "com.puppycrawl.tools.checkstyle.Checker".equals(config.getName())) {
                if (config instanceof DefaultConfiguration) {
                    // MCHECKSTYLE-173 Only add the "charset" attribute if it has not been set
                    addAttributeIfNotExists((DefaultConfiguration) config, "charset", effectiveEncoding);
                    addAttributeIfNotExists((DefaultConfiguration) config, "cacheFile", request.getCacheFile());
                } else {
                    logger.warn("Failed to configure file encoding on module " + config);
                }
            }
            return config;
        } catch (CheckstyleException e) {
            throw new CheckstyleExecutorException("Failed during checkstyle configuration", e);
        }
    }

    private void addAttributeIfNotExists(DefaultConfiguration config, String name, String value) {
        try {
            // MCHECKSTYLE-132 DefaultConfiguration addAttribute has changed in checkstyle 5.3
            if (config.getProperty(name) == null) {
                config.addProperty(name, value);
            }
        } catch (CheckstyleException ex) {
            // MCHECKSTYLE-159 Checkstyle 5.4+ throws an exception when trying to access an attribute that doesn't exist
            config.addProperty(name, value);
        }
    }

    private void prepareCheckstylePaths(
            CheckstyleExecutorRequest request,
            MavenProject project,
            List<String> classPathStrings,
            List<String> outputDirectories,
            Collection<File> sourceDirectories,
            Collection<File> testSourceDirectories)
            throws CheckstyleExecutorException {
        try {
            outputDirectories.add(project.getBuild().getOutputDirectory());

            if (request.isIncludeTestSourceDirectory()
                    && (testSourceDirectories != null)
                    && anyDirectoryExists(testSourceDirectories)) {
                classPathStrings.addAll(project.getTestClasspathElements());
                outputDirectories.add(project.getBuild().getTestOutputDirectory());
            } else {
                classPathStrings.addAll(project.getCompileClasspathElements());
            }
        } catch (DependencyResolutionRequiredException e) {
            throw new CheckstyleExecutorException(e.getMessage(), e);
        }
    }

    private boolean anyDirectoryExists(Collection<File> files) {
        for (File file : files) {
            if (file.isDirectory()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Get the effective Checkstyle version at runtime.
     *
     * @return the MANIFEST implementation version of Checkstyle API package (can be <code>null</code>)
     * @todo Copied from CheckstyleReportGenerator - move to a utility class
     */
    private String getCheckstyleVersion() {
        Package checkstyleApiPackage = Configuration.class.getPackage();

        return checkstyleApiPackage == null ? null : checkstyleApiPackage.getImplementationVersion();
    }

    Properties getOverridingProperties(CheckstyleExecutorRequest request) throws CheckstyleExecutorException {
        Properties p = new Properties();
        // Defaults first, so that propertiesLocation and propertyExpansion can override them.
        addDefaultProperties(p, request);
        try {
            if (request.getPropertiesLocation() != null) {
                if (logger.isDebugEnabled()) {
                    logger.debug("request.getPropertiesLocation() " + request.getPropertiesLocation());
                }

                File propertiesFile =
                        locator.getResourceAsFile(request.getPropertiesLocation(), "checkstyle-checker.properties");

                if (propertiesFile != null) {
                    try (InputStream in = new FileInputStream(propertiesFile)) {
                        p.load(in);
                    }
                }
            }

            if (request.getPropertyExpansion() != null
                    && !request.getPropertyExpansion().isEmpty()) {
                String propertyExpansion = request.getPropertyExpansion();
                // Convert \ to \\, so that p.load will convert it back properly
                propertyExpansion = propertyExpansion.replace("\\", "\\\\");
                p.load(new ByteArrayInputStream(propertyExpansion.getBytes()));
            }

            // Workaround for MCHECKSTYLE-48
            // Make sure that "config/maven-header.txt" is the default value
            // for headerLocation, if configLocation="config/maven_checks.xml"
            String headerLocation = request.getHeaderLocation();
            if ("config/maven_checks.xml".equals(request.getConfigLocation())) {

                if ("LICENSE.txt".equals(request.getHeaderLocation())) {
                    headerLocation = "config/maven-header.txt";
                }
            }
            if (logger.isDebugEnabled()) {
                logger.debug("headerLocation " + headerLocation);
            }

            if (headerLocation != null && !headerLocation.isEmpty()) {
                try {
                    File headerFile = licenseLocator.getResourceAsFile(headerLocation, "checkstyle-header.txt");

                    if (headerFile != null) {
                        p.setProperty("checkstyle.header.file", headerFile.getAbsolutePath());
                    }
                } catch (FileResourceCreationException | ResourceNotFoundException e) {
                    logger.debug("Unable to process header location: " + headerLocation);
                    logger.debug("Checkstyle will throw exception if ${checkstyle.header.file} is used");
                }
            }

            if (request.getCacheFile() != null) {
                p.setProperty("checkstyle.cache.file", request.getCacheFile());
            }
        } catch (IOException | ResourceNotFoundException | FileResourceCreationException e) {
            throw new CheckstyleExecutorException("Failed to get overriding properties", e);
        }
        if (request.getSuppressionsFileExpression() != null) {
            String suppressionsFilePath = getSuppressionsFilePath(request);

            if (suppressionsFilePath != null) {
                p.setProperty(request.getSuppressionsFileExpression(), suppressionsFilePath);
            }
        }

        return p;
    }

    /**
     * Adds the built-in properties known from the Eclipse Checkstyle plugin: <code>basedir</code> and
     * <code>project_loc</code> (the project base directory), and <code>config_loc</code> and <code>samedir</code>
     * (the directory of the configuration file, only if that file is a local file).
     */
    private void addDefaultProperties(Properties p, CheckstyleExecutorRequest request) {
        MavenProject project = request.getProject();
        File basedir = project == null ? null : project.getBasedir();
        if (basedir != null) {
            p.setProperty("basedir", basedir.getAbsolutePath());
            p.setProperty("project_loc", basedir.getAbsolutePath());
        }

        File configDirectory = getLocalConfigDirectory(request.getConfigLocation(), basedir);
        if (configDirectory != null) {
            p.setProperty("config_loc", configDirectory.getAbsolutePath());
            p.setProperty("samedir", configDirectory.getAbsolutePath());
        }
    }

    /**
     * Returns the directory of the configuration file, or <code>null</code> if the configuration location does not
     * denote an existing local file (for example a classpath resource, an URL or a file inside a dependency).
     */
    private File getLocalConfigDirectory(String configLocation, File basedir) {
        if (configLocation == null || configLocation.isEmpty()) {
            return null;
        }
        try {
            Path configPath = Paths.get(configLocation);
            if (!configPath.isAbsolute() && basedir != null) {
                configPath = basedir.toPath().resolve(configPath);
            }
            if (!Files.isRegularFile(configPath)) {
                return null;
            }
            Path parent = configPath.toAbsolutePath().normalize().getParent();
            return parent == null ? null : parent.toFile();
        } catch (InvalidPathException e) {
            // not a file path, e.g. an URL on Windows
            return null;
        }
    }

    List<File> getFilesToProcess(CheckstyleExecutorRequest request) throws IOException {
        StringBuilder excludesStr = new StringBuilder();

        if (request.getExcludes() != null && !request.getExcludes().isEmpty()) {
            excludesStr.append(request.getExcludes());
        }

        String[] defaultExcludes = FileUtils.getDefaultExcludes();
        for (String defaultExclude : defaultExcludes) {
            if (excludesStr.length() > 0) {
                excludesStr.append(",");
            }

            excludesStr.append(defaultExclude);
        }
        String excludes = excludesStr.toString();

        Set<File> files = new LinkedHashSet<>();
        if (request.isAggregate()) {
            for (MavenProject project : request.getReactorProjects()) {
                Set<File> sourceDirectories = new LinkedHashSet<>();

                // CompileSourceRoots are absolute paths
                List<String> compileSourceRoots = project.getCompileSourceRoots();
                for (String compileSourceRoot : compileSourceRoots) {
                    sourceDirectories.add(new File(compileSourceRoot));
                }

                Set<File> testSourceDirectories = new LinkedHashSet<>();
                // CompileSourceRoots are absolute paths
                List<String> testCompileSourceRoots = project.getTestCompileSourceRoots();
                for (String testCompileSourceRoot : testCompileSourceRoots) {
                    testSourceDirectories.add(new File(testCompileSourceRoot));
                }

                addFilesToProcess(
                        request,
                        sourceDirectories,
                        BuildDirectoryFilter.filterResources(
                                project, project.getResources(), request.isExcludeGeneratedResources()),
                        BuildDirectoryFilter.filterResources(
                                project, project.getTestResources(), request.isExcludeGeneratedResources()),
                        files,
                        testSourceDirectories,
                        excludes);
            }
        } else {
            Collection<File> sourceDirectories = request.getSourceDirectories();
            addFilesToProcess(
                    request,
                    sourceDirectories,
                    BuildDirectoryFilter.filterResources(
                            request.getProject(), request.getResources(), request.isExcludeGeneratedResources()),
                    BuildDirectoryFilter.filterResources(
                            request.getProject(), request.getTestResources(), request.isExcludeGeneratedResources()),
                    files,
                    request.getTestSourceDirectories(),
                    excludes);
        }

        logger.debug("Added " + files.size() + " files to process.");

        // The scanner returns files in directory listing order, which differs between file systems. Sort by path,
        // as a plain string compare, so the order of the <file> elements in the result is the same on every OS
        // (File.compareTo is case-insensitive on Windows). MCHECKSTYLE-369
        List<File> sortedFiles = new ArrayList<>(files);
        sortedFiles.sort(Comparator.comparing(File::getPath));
        return sortedFiles;
    }

    private void addFilesToProcess(
            CheckstyleExecutorRequest request,
            Collection<File> sourceDirectories,
            List<Resource> resources,
            List<Resource> testResources,
            Collection<File> files,
            Collection<File> testSourceDirectories,
            String excludes)
            throws IOException {
        if (sourceDirectories != null) {
            for (File sourceDirectory : sourceDirectories) {
                if (sourceDirectory.isDirectory()) {
                    final List<File> sourceFiles = FileUtils.getFiles(sourceDirectory, request.getIncludes(), excludes);
                    files.addAll(sourceFiles);
                    logger.debug("Added " + sourceFiles.size() + " source files found in '"
                            + sourceDirectory.getAbsolutePath() + "'.");
                }
            }
        }

        if (request.isIncludeTestSourceDirectory() && testSourceDirectories != null) {
            for (File testSourceDirectory : testSourceDirectories) {
                if (testSourceDirectory.isDirectory()) {
                    final List<File> testSourceFiles =
                            FileUtils.getFiles(testSourceDirectory, request.getIncludes(), excludes);

                    files.addAll(testSourceFiles);
                    logger.debug("Added " + testSourceFiles.size() + " test source files found in '"
                            + testSourceDirectory.getAbsolutePath() + "'.");
                }
            }
        }

        if (resources != null && request.isIncludeResources()) {
            addResourceFilesToProcess(request, resources, files);
        } else {
            logger.debug("No resources found in this project.");
        }

        if (testResources != null && request.isIncludeTestResources()) {
            addResourceFilesToProcess(request, testResources, files);
        } else {
            logger.debug("No test resources found in this project.");
        }
    }

    private void addResourceFilesToProcess(
            CheckstyleExecutorRequest request, List<Resource> resources, Collection<File> files) throws IOException {
        for (Resource resource : resources) {
            if (resource.getDirectory() != null) {
                File resourcesDirectory = new File(resource.getDirectory());
                if (resourcesDirectory.isDirectory()) {
                    String includes = request.getResourceIncludes();
                    String excludes = request.getResourceExcludes();

                    // MCHECKSTYLE-214: Only with project-root respect in/excludes, otherwise you'll get every file
                    if (resourcesDirectory.equals(request.getProject().getBasedir())) {
                        String resourceIncludes =
                                StringUtils.join(resource.getIncludes().iterator(), ",");
                        if (includes == null || includes.isEmpty()) {
                            includes = resourceIncludes;
                        } else {
                            includes += "," + resourceIncludes;
                        }

                        String resourceExcludes =
                                StringUtils.join(resource.getExcludes().iterator(), ",");
                        if (excludes == null || excludes.isEmpty()) {
                            excludes = resourceExcludes;
                        } else {
                            excludes += "," + resourceExcludes;
                        }
                    }

                    List<File> resourceFiles = FileUtils.getFiles(resourcesDirectory, includes, excludes);
                    files.addAll(resourceFiles);
                    logger.debug("Added " + resourceFiles.size() + " resource files found in '"
                            + resourcesDirectory.getAbsolutePath() + "'.");
                } else {
                    logger.debug("The resources directory '" + resourcesDirectory.getAbsolutePath()
                            + "' does not exist or is not a directory.");
                }
            }
        }
    }

    /**
     * Builds a {@code SuppressionFilter} module configured with the given suppressions file, the same way
     * Checkstyle builds one when it is declared as a module in the checker configuration.
     * <p>
     * This matters for the cache file (MCHECKSTYLE-372): Checkstyle invalidates its cache for an external
     * resource only when the module holding it implements {@code ExternalResourceHolder}, which
     * {@code SuppressionFilter} does but a pre-parsed {@code FilterSet} does not. Loading the suppressions
     * ourselves and adding the result as a plain {@code FilterSet} - as this method used to - left Checkstyle
     * with no way to notice the suppressions file had changed, so edits to it were silently ignored as long
     * as the cache file was still considered up to date for everything else.
     *
     * @param suppressionsFilePath absolute path to the suppressions file, or {@code null} if none configured
     * @return the configured filter, or {@code null} if {@code suppressionsFilePath} is {@code null}
     * @throws CheckstyleExecutorException if the suppressions file cannot be loaded
     */
    private Filter createSuppressionFilter(final String suppressionsFilePath) throws CheckstyleExecutorException {
        if (suppressionsFilePath == null) {
            return null;
        }

        SuppressionFilter suppressionFilter = new SuppressionFilter();
        DefaultConfiguration suppressionFilterConfig = new DefaultConfiguration("SuppressionFilter");
        suppressionFilterConfig.addProperty("file", suppressionsFilePath);

        try {
            suppressionFilter.configure(suppressionFilterConfig);
        } catch (CheckstyleException ce) {
            throw new CheckstyleExecutorException("Failed to load suppressions file from: " + suppressionsFilePath, ce);
        }

        return suppressionFilter;
    }

    private String getSuppressionsFilePath(final CheckstyleExecutorRequest request) throws CheckstyleExecutorException {
        final String suppressionsLocation = request.getSuppressionsLocation();
        if (suppressionsLocation == null || suppressionsLocation.isEmpty()) {
            return null;
        }

        try {
            File suppressionsFile = locator.getResourceAsFile(suppressionsLocation, "checkstyle-suppressions.xml");
            return suppressionsFile == null ? null : suppressionsFile.getAbsolutePath();
        } catch (ResourceNotFoundException e) {
            throw new CheckstyleExecutorException(
                    "Unable to find suppressions file at location: " + suppressionsLocation, e);
        } catch (FileResourceCreationException e) {
            throw new CheckstyleExecutorException(
                    "Unable to process suppressions file location: " + suppressionsLocation, e);
        }
    }

    private String getConfigFile(CheckstyleExecutorRequest request) throws CheckstyleExecutorException {
        try {
            if (logger.isDebugEnabled()) {
                logger.debug("request.getConfigLocation() " + request.getConfigLocation());
            }

            File configFile = locator.getResourceAsFile(request.getConfigLocation(), "checkstyle-checker.xml");
            if (configFile == null) {
                throw new CheckstyleExecutorException(
                        "Unable to process config location: " + request.getConfigLocation());
            }
            return configFile.getAbsolutePath();
        } catch (ResourceNotFoundException e) {
            throw new CheckstyleExecutorException(
                    "Unable to find configuration file at location: " + request.getConfigLocation(), e);
        } catch (FileResourceCreationException e) {
            throw new CheckstyleExecutorException(
                    "Unable to process configuration file at location: " + request.getConfigLocation(), e);
        }
    }

    /**
     * Configures search paths in the resource locator.
     * This method should only be called once per execution.
     *
     * @param request executor request data
     */
    private void configureResourceLocator(
            final ResourceManager resourceManager,
            final CheckstyleExecutorRequest request,
            final List<Artifact> additionalArtifacts) {
        final MavenProject project = request.getProject();
        resourceManager.setOutputDirectory(new File(project.getBuild().getDirectory()));

        // Recurse up the parent hierarchy and add project directories to the search roots
        MavenProject parent = project;
        while (parent != null && parent.getFile() != null) {
            // MCHECKSTYLE-131 ( olamy ) I don't like this hack.
            // (dkulp) Me either.   It really pollutes the location stuff
            // by allowing searches of stuff outside the current module.
            File dir = parent.getFile().getParentFile();
            resourceManager.addSearchPath(FileResourceLoader.ID, dir.getAbsolutePath());
            parent = parent.getParent();
        }
        resourceManager.addSearchPath("url", "");

        // MCHECKSTYLE-225: load licenses from additional artifacts, not from classpath
        if (additionalArtifacts != null) {
            for (Artifact licenseArtifact : additionalArtifacts) {
                try {
                    resourceManager.addSearchPath(
                            "jar", "jar:" + licenseArtifact.getFile().toURI().toURL());
                } catch (MalformedURLException e) {
                    // noop
                }
            }
        }
    }
}
