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
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpServer;
import org.apache.maven.model.Build;
import org.apache.maven.project.MavenProject;
import org.apache.maven.settings.Proxy;
import org.apache.maven.settings.Settings;
import org.codehaus.plexus.resource.ResourceManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests that remote locations are downloaded through the proxy of the Maven settings and that every other
 * location is still handed to the resource manager.
 */
class DefaultCheckstyleExecutorProxyTest {

    @TempDir
    File tempDir;

    private CheckstyleExecutorRequest request(Settings settings) {
        MavenProject project = mock(MavenProject.class);
        Build build = new Build();
        build.setDirectory(new File(tempDir, "target").getAbsolutePath());
        when(project.getBuild()).thenReturn(build);
        return new CheckstyleExecutorRequest().setProject(project).setSettings(settings);
    }

    @Test
    void remoteLocationIsDownloadedThroughTheProxy() throws Exception {
        List<String> uris = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            uris.add(exchange.getRequestURI().toString());
            byte[] bytes = "<module name=\"Checker\"/>".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            Proxy proxy = new Proxy();
            proxy.setProtocol("http");
            proxy.setHost("localhost");
            proxy.setPort(server.getAddress().getPort());
            Settings settings = new Settings();
            settings.addProxy(proxy);

            ResourceManager resourceManager = mock(ResourceManager.class);
            DefaultCheckstyleExecutor executor = new DefaultCheckstyleExecutor(resourceManager, resourceManager, null);

            File file = executor.getResourceAsFile(
                    resourceManager,
                    request(settings),
                    "http://config.invalid/checkstyle.xml",
                    "checkstyle-checker.xml");

            assertEquals(
                    "<module name=\"Checker\"/>",
                    new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            assertEquals(Collections.singletonList("http://config.invalid/checkstyle.xml"), uris);
            verify(resourceManager, never()).getResourceAsFile(anyString(), anyString());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void failedDownloadThroughTheProxyIsReportedAsMissingResource() throws IOException {
        Proxy proxy = new Proxy();
        proxy.setProtocol("http");
        proxy.setHost("localhost");
        proxy.setPort(1); // nothing listens here
        Settings settings = new Settings();
        settings.addProxy(proxy);

        ResourceManager resourceManager = mock(ResourceManager.class);
        DefaultCheckstyleExecutor executor = new DefaultCheckstyleExecutor(resourceManager, resourceManager, null);

        assertThrows(
                org.codehaus.plexus.resource.loader.ResourceNotFoundException.class,
                () -> executor.getResourceAsFile(
                        resourceManager, request(settings), "http://config.invalid/a.xml", "a.xml"));
    }

    @Test
    void withoutProxyEveryLocationGoesToTheResourceManager() throws Exception {
        ResourceManager resourceManager = mock(ResourceManager.class);
        File expected = new File(tempDir, "found.xml");
        when(resourceManager.getResourceAsFile(anyString(), anyString())).thenReturn(expected);
        DefaultCheckstyleExecutor executor = new DefaultCheckstyleExecutor(resourceManager, resourceManager, null);

        for (String location :
                new String[] {"http://config.invalid/a.xml", "config/a.xml", "file:///a.xml", "jar:file:/a.jar!/a.xml"
                }) {
            assertSame(expected, executor.getResourceAsFile(resourceManager, request(null), location, "a.xml"));
            verify(resourceManager).getResourceAsFile(location, "a.xml");
        }
    }
}
