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
package org.apache.maven.plugins.checkstyle.custom;

import java.io.File;

import com.puppycrawl.tools.checkstyle.api.AbstractFileSetCheck;
import com.puppycrawl.tools.checkstyle.api.FileText;

/**
 * A custom check, outside of the Checkstyle packages, for the report tests: reports every line that contains a word.
 */
public class ForbiddenWordCheck extends AbstractFileSetCheck {

    private String word = "FORBIDDEN";

    /**
     * Set the word to look for.
     *
     * @param word the word
     */
    public void setWord(String word) {
        this.word = word;
    }

    @Override
    protected void processFiltered(File file, FileText fileText) {
        for (int i = 0; i < fileText.size(); i++) {
            if (fileText.get(i).contains(word)) {
                log(i + 1, "Line contains the forbidden word ''{0}''.", word);
            }
        }
    }
}
