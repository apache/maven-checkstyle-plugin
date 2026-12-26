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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginManagement;
import org.apache.maven.plugin.descriptor.PluginDescriptor;
import org.apache.maven.project.MavenProject;

/**
 * Collects the dependencies which a project adds to this plugin.
 */
final class PluginDependencies {

    private PluginDependencies() {}

    /**
     * Returns the artifacts of the dependencies configured for the plugin, first those of the plugin management, then
     * those of the build plugins.
     *
     * @param project the project which configures the plugin
     * @param plugin the descriptor of the plugin
     * @return the artifacts, never <code>null</code>
     */
    static List<Artifact> collectArtifacts(MavenProject project, PluginDescriptor plugin) {
        List<Artifact> artifacts = new ArrayList<>();

        PluginManagement pluginManagement = project.getBuild().getPluginManagement();
        if (pluginManagement != null) {
            artifacts.addAll(collectArtifacts(pluginManagement.getPluginsAsMap(), plugin));
        }

        artifacts.addAll(collectArtifacts(project.getBuild().getPluginsAsMap(), plugin));

        return artifacts;
    }

    private static List<Artifact> collectArtifacts(Map<String, Plugin> plugins, PluginDescriptor plugin) {
        List<Artifact> artifacts = new ArrayList<>();

        Plugin checkstylePlugin = plugins.get(plugin.getGroupId() + ":" + plugin.getArtifactId());
        if (checkstylePlugin != null) {
            for (Dependency dep : checkstylePlugin.getDependencies()) {
                String depKey = dep.getGroupId() + ":" + dep.getArtifactId();
                artifacts.add(plugin.getArtifactMap().get(depKey));
            }
        }
        return artifacts;
    }
}
