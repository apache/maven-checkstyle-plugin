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
package org.apache.maven.plugins.checkstyle.resource;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpServer;
import org.apache.maven.settings.Proxy;
import org.apache.maven.settings.Settings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProxyAwareDownloaderTest {

    private static final String BODY = "<module name=\"Checker\"/>";

    @TempDir
    File tempDir;

    private HttpServer server;

    private final List<String> requestUris = new CopyOnWriteArrayList<>();

    private final List<String> proxyAuthorizations = new CopyOnWriteArrayList<>();

    /** Stands in for both the proxy and, when addressed directly, the origin server. */
    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            requestUris.add(exchange.getRequestURI().toString());
            String auth = exchange.getRequestHeaders().getFirst("Proxy-Authorization");
            if (auth != null) {
                proxyAuthorizations.add(auth);
            }
            byte[] bytes = BODY.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private Proxy proxy(String nonProxyHosts) {
        Proxy proxy = new Proxy();
        proxy.setActive(true);
        proxy.setProtocol("http");
        proxy.setHost("localhost");
        proxy.setPort(server.getAddress().getPort());
        proxy.setNonProxyHosts(nonProxyHosts);
        return proxy;
    }

    private Settings settings(Proxy proxy) {
        Settings settings = new Settings();
        settings.addProxy(proxy);
        return settings;
    }

    @Test
    void requestForUnresolvableHostArrivesAtTheProxy() throws Exception {
        URL url = new URL("http://config.invalid/checkstyle.xml");
        Proxy selected = ProxyAwareDownloader.selectProxy(settings(proxy(null)), url, null);
        assertNotNull(selected);

        File target = new File(tempDir, "target/checkstyle-checker.xml");
        ProxyAwareDownloader.download(url, selected, target);

        assertEquals(BODY, new String(Files.readAllBytes(target.toPath()), StandardCharsets.UTF_8));
        assertEquals(1, requestUris.size());
        assertEquals("http://config.invalid/checkstyle.xml", requestUris.get(0));
        assertTrue(proxyAuthorizations.isEmpty(), "no credentials, so no Proxy-Authorization header");
    }

    @Test
    void credentialsAreSentAsBasicAuthorization() throws Exception {
        Proxy withCredentials = proxy(null);
        withCredentials.setUsername("user");
        withCredentials.setPassword("secret");
        URL url = new URL("http://config.invalid/checkstyle.xml");

        ProxyAwareDownloader.download(url, withCredentials, new File(tempDir, "out.xml"));

        String expected = "Basic " + Base64.getEncoder().encodeToString("user:secret".getBytes(StandardCharsets.UTF_8));
        assertEquals(Collections.singletonList(expected), proxyAuthorizations);
    }

    @Test
    void nonProxyHostsBypassTheProxy() throws Exception {
        URL url = new URL("http://config.invalid/checkstyle.xml");

        assertNull(ProxyAwareDownloader.selectProxy(settings(proxy("localhost|*.invalid")), url, null));

        // the bypassed host is fetched directly, which cannot resolve; the proxy never sees a request
        assertThrows(
                IOException.class,
                () -> ProxyAwareDownloader.download(
                        url,
                        ProxyAwareDownloader.selectProxy(settings(proxy("localhost|*.invalid")), url, null),
                        new File(tempDir, "out.xml")));
        assertTrue(requestUris.isEmpty(), "the proxy must not be contacted: " + requestUris);
    }

    @Test
    void bypassedHostIsDownloadedDirectly() throws Exception {
        URL url = new URL("http://localhost:" + server.getAddress().getPort() + "/direct.xml");
        // the origin and the proxy are the same server here, so a direct fetch has the origin-form request URI
        // while a proxied one would carry the absolute URI
        assertNull(ProxyAwareDownloader.selectProxy(settings(proxy("localhost")), url, null));
        ProxyAwareDownloader.download(url, null, new File(tempDir, "out.xml"));

        assertEquals(Collections.singletonList("/direct.xml"), requestUris);
    }

    @Test
    void noProxyAndNoSettingsMeanDirectConnection() throws Exception {
        URL url = new URL("http://config.invalid/checkstyle.xml");

        assertNull(ProxyAwareDownloader.selectProxy(null, url, null));
        assertNull(ProxyAwareDownloader.selectProxy(new Settings(), url, null));
    }

    @Test
    void inactiveAndOtherProtocolProxiesAreIgnored() throws Exception {
        Proxy inactive = proxy(null);
        inactive.setActive(false);
        Proxy httpsOnly = proxy(null);
        httpsOnly.setProtocol("https");

        Settings settings = new Settings();
        settings.addProxy(inactive);
        settings.addProxy(httpsOnly);

        assertNull(ProxyAwareDownloader.selectProxy(settings, new URL("http://config.invalid/a.xml"), null));
        assertNotNull(ProxyAwareDownloader.selectProxy(settings, new URL("https://config.invalid/a.xml"), null));
    }

    @Test
    void httpsUrlFallsBackToTheHttpProxy() throws Exception {
        Proxy http = proxy(null);
        Settings settings = settings(http);

        assertSame(http, ProxyAwareDownloader.selectProxy(settings, new URL("https://config.invalid/a.xml"), null));

        Proxy https = proxy(null);
        https.setProtocol("https");
        settings.addProxy(https);

        assertSame(https, ProxyAwareDownloader.selectProxy(settings, new URL("https://config.invalid/a.xml"), null));
    }

    @Test
    void nonProxyHostPatterns() {
        assertTrue(ProxyAwareDownloader.isNonProxyHost("localhost|*.example.com", "www.example.com"));
        assertTrue(ProxyAwareDownloader.isNonProxyHost("localhost|*.example.com", "LOCALHOST"));
        assertTrue(ProxyAwareDownloader.isNonProxyHost("10.0.*", "10.0.3.4"));
        assertFalse(ProxyAwareDownloader.isNonProxyHost("localhost|*.example.com", "example.org"));
        assertFalse(ProxyAwareDownloader.isNonProxyHost("*.example.com", "example.com.evil.org"));
        assertFalse(ProxyAwareDownloader.isNonProxyHost("a.b", "axb"));
        assertFalse(ProxyAwareDownloader.isNonProxyHost(null, "localhost"));
    }

    @Test
    void remoteLocationDetection() {
        assertTrue(ProxyAwareDownloader.isRemote("http://host/a.xml"));
        assertTrue(ProxyAwareDownloader.isRemote("HTTPS://host/a.xml"));
        assertFalse(ProxyAwareDownloader.isRemote("file:///a.xml"));
        assertFalse(ProxyAwareDownloader.isRemote("config/a.xml"));
        assertFalse(ProxyAwareDownloader.isRemote("jar:http://host/a.jar!/a.xml"));
        assertFalse(ProxyAwareDownloader.isRemote(null));
    }
}
