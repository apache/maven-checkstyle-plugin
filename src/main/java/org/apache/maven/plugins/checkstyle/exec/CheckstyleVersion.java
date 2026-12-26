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

import com.puppycrawl.tools.checkstyle.api.Configuration;

/**
 * Provides the version of Checkstyle that is used at runtime.
 *
 * @since 3.7.0
 */
public final class CheckstyleVersion {

    private CheckstyleVersion() {
        // utility class
    }

    /**
     * Get the effective Checkstyle version at runtime.
     *
     * @return the MANIFEST implementation version of Checkstyle API package (can be <code>null</code>)
     */
    public static String get() {
        Package checkstyleApiPackage = Configuration.class.getPackage();

        return checkstyleApiPackage == null ? null : checkstyleApiPackage.getImplementationVersion();
    }
}
