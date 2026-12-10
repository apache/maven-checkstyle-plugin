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
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Base64;
import java.util.Locale;
import java.util.regex.Pattern;

import org.apache.maven.settings.Proxy;
import org.apache.maven.settings.Settings;
import org.apache.maven.settings.building.SettingsProblem;
import org.apache.maven.settings.crypto.DefaultSettingsDecryptionRequest;
import org.apache.maven.settings.crypto.SettingsDecrypter;
import org.apache.maven.settings.crypto.SettingsDecryptionResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Downloads remote (http/https) configuration resources through the proxy configured in the Maven settings.
 * <p>
 * The proxy is passed to {@link URL#openConnection(java.net.Proxy)} for each download, so no JVM-wide state
 * (system properties, default {@code ProxySelector} or {@code Authenticator}) is touched.
 *
 * @since 3.7.0
 */
public final class ProxyAwareDownloader {

    private static final Logger LOGGER = LoggerFactory.getLogger(ProxyAwareDownloader.class);

    private ProxyAwareDownloader() {}

    /**
     * Tells whether a resource location is an http or https URL.
     *
     * @param location the configured location, may be {@code null}
     * @return {@code true} for locations starting with {@code http://} or {@code https://}
     */
    public static boolean isRemote(String location) {
        if (location == null) {
            return false;
        }
        String lower = location.toLowerCase(Locale.ROOT);
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    /**
     * Selects the proxy of the Maven settings that applies to the URL.
     *
     * @param settings the Maven settings, may be {@code null}
     * @param url the URL to download
     * @param decrypter used to decrypt the proxy password, may be {@code null}
     * @return the first active proxy with a matching protocol whose {@code nonProxyHosts} do not match the host
     *         (for an https URL an http proxy if there is no https one), or {@code null} if the URL must be fetched directly
     */
    public static Proxy selectProxy(Settings settings, URL url, SettingsDecrypter decrypter) {
        if (settings == null) {
            return null;
        }
        Proxy selected = findProxy(settings, url.getProtocol(), url.getHost());
        if (selected == null && "https".equalsIgnoreCase(url.getProtocol())) {
            // like Maven itself, use an http proxy for https URLs when no https proxy is defined
            selected = findProxy(settings, "http", url.getHost());
        }
        return selected == null ? null : decrypt(selected, decrypter);
    }

    private static Proxy findProxy(Settings settings, String protocol, String host) {
        for (Proxy proxy : settings.getProxies()) {
            if (proxy.isActive()
                    && proxy.getHost() != null
                    && !proxy.getHost().isEmpty()
                    && protocol.equalsIgnoreCase(proxy.getProtocol())
                    && !isNonProxyHost(proxy.getNonProxyHosts(), host)) {
                return proxy;
            }
        }
        return null;
    }

    private static Proxy decrypt(Proxy proxy, SettingsDecrypter decrypter) {
        if (decrypter == null || proxy.getPassword() == null) {
            return proxy;
        }
        SettingsDecryptionResult result = decrypter.decrypt(new DefaultSettingsDecryptionRequest(proxy));
        for (SettingsProblem problem : result.getProblems()) {
            // the message of a decryption problem does not contain the password
            LOGGER.warn("Problem decrypting the proxy password: {}", problem.getMessage());
        }
        return result.getProxy() != null ? result.getProxy() : proxy;
    }

    /**
     * Matches a host against a {@code nonProxyHosts} value, a {@code |} separated list of patterns where
     * {@code *} is a wildcard.
     */
    static boolean isNonProxyHost(String nonProxyHosts, String host) {
        if (nonProxyHosts == null || host == null) {
            return false;
        }
        for (String pattern : nonProxyHosts.split("\\|")) {
            String trimmed = pattern.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            StringBuilder regex = new StringBuilder();
            for (String part : trimmed.split("\\*", -1)) {
                if (regex.length() > 0) {
                    regex.append(".*");
                }
                regex.append(Pattern.quote(part));
            }
            if (Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE)
                    .matcher(host)
                    .matches()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Downloads the URL to the target file, through the proxy if one is given.
     *
     * @param url the URL to download
     * @param proxy the proxy to use, or {@code null} to connect directly
     * @param target the file to write, its parent directories are created
     * @throws IOException if the connection fails or the server answers with an error status
     */
    public static void download(URL url, Proxy proxy, File target) throws IOException {
        URLConnection connection;
        if (proxy == null) {
            connection = url.openConnection();
        } else {
            LOGGER.debug("Downloading {} through the proxy {}:{}", url, proxy.getHost(), proxy.getPort());
            connection = url.openConnection(new java.net.Proxy(
                    java.net.Proxy.Type.HTTP, InetSocketAddress.createUnresolved(proxy.getHost(), proxy.getPort())));
            if (proxy.getUsername() != null && !proxy.getUsername().isEmpty()) {
                String credentials =
                        proxy.getUsername() + ':' + (proxy.getPassword() == null ? "" : proxy.getPassword());
                connection.setRequestProperty(
                        "Proxy-Authorization",
                        "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8)));
            }
        }

        File parent = target.getAbsoluteFile().getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("Unable to create directory " + parent);
        }
        try (InputStream in = connection.getInputStream()) {
            Files.copy(in, target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            if (connection instanceof HttpURLConnection) {
                ((HttpURLConnection) connection).disconnect();
            }
        }
    }
}
