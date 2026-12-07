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
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.maven.model.Resource;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.FileUtils;

/**
 * Helper for filtering directories and resource definitions located inside a project's build directory.
 *
 * @since 3.6.1
 */
public final class BuildDirectoryFilter {

    private BuildDirectoryFilter() {
        // utility class
    }

    /**
     * Filters out directories located under the project's build directory when exclusion is enabled.
     *
     * @param project the Maven project
     * @param directories the source or test source directories
     * @param excludeGenerated whether directories under the build directory should be excluded
     * @return the filtered directory list, or the original list when exclusion is disabled
     */
    public static List<String> filterDirectories(
            MavenProject project, List<String> directories, boolean excludeGenerated) {
        if (!excludeGenerated || directories == null || directories.isEmpty()) {
            return directories;
        }
        Path buildTarget = resolveBuildDirectory(project);
        if (buildTarget == null) {
            return directories;
        }

        List<String> filtered = new ArrayList<>(directories.size());
        File basedir = project.getBasedir();
        for (String directory : directories) {
            if (directory != null && !resolvePath(basedir, directory).startsWith(buildTarget)) {
                filtered.add(directory);
            }
        }
        return filtered;
    }

    /**
     * Filters out resources whose directory is located under the project's build directory when exclusion is enabled.
     *
     * @param project the Maven project
     * @param resources the main or test resources
     * @param excludeGenerated whether resources under the build directory should be excluded
     * @return the filtered resource list, or the original list when exclusion is disabled
     */
    public static List<Resource> filterResources(
            MavenProject project, List<Resource> resources, boolean excludeGenerated) {
        if (!excludeGenerated || resources == null || resources.isEmpty()) {
            return resources;
        }
        Path buildTarget = resolveBuildDirectory(project);
        if (buildTarget == null) {
            return resources;
        }

        List<Resource> filtered = new ArrayList<>(resources.size());
        File basedir = project.getBasedir();
        for (Resource resource : resources) {
            if (resource != null) {
                String directory = resource.getDirectory();
                if (directory == null || !resolvePath(basedir, directory).startsWith(buildTarget)) {
                    filtered.add(resource);
                }
            }
        }
        return filtered;
    }

    private static Path resolveBuildDirectory(MavenProject project) {
        if (project == null || project.getBuild() == null || project.getBuild().getDirectory() == null) {
            return null;
        }
        return resolvePath(project.getBasedir(), project.getBuild().getDirectory());
    }

    private static Path resolvePath(File basedir, String path) {
        File resolved = basedir != null ? FileUtils.resolveFile(basedir, path) : new File(path);
        return resolved.toPath().normalize();
    }
}
