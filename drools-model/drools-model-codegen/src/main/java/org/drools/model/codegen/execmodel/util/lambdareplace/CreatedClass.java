/*
 * Copyright 2019 Red Hat, Inc. and/or its affiliates.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 *
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.drools.model.codegen.execmodel.util.lambdareplace;

import java.util.Objects;

public class CreatedClass {

    private final String contents;
    private final String className;
    private final String packageName;
    private final String canonicalName;
    private final String sourcePath;
    private final String smapContent;  // JSR-45 SMAP for this lambda class (null if not applicable)

    public CreatedClass(String contents, String className, String packageName) {
        this(contents, className, packageName, null);
    }

    public CreatedClass(String contents, String className, String packageName, String smapContent) {
        this.className = className;
        this.packageName = packageName;
        this.contents = contents;
        this.smapContent = smapContent;
        this.canonicalName = packageName + "." + className;
        this.sourcePath = this.canonicalName.replace('.', '/') + ".java";
    }

    public String getClassNameWithPackage() {
        return canonicalName;
    }

    public String getClassNamePath() {
        return sourcePath;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        CreatedClass that = (CreatedClass) o;
        return contents.equals(that.contents) &&
                className.equals(that.className) &&
                packageName.equals(that.packageName);
    }

    @Override
    public int hashCode() {
        return Objects.hash(contents, className, packageName);
    }

    public String getContents() {
        return contents;
    }

    /**
     * Get SMAP content for this lambda class (JSR-45 debugging support).
     * @return SMAP string, or null if not applicable
     */
    public String getSmapContent() {
        return smapContent;
    }

    public String getCanonicalName() {
        return canonicalName;
    }
}
