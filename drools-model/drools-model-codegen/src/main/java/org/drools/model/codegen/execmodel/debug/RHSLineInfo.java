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
package org.drools.model.codegen.execmodel.debug;

import java.io.Serializable;

/**
 * Stores line number information for RHS (consequence) code in a DRL rule.
 * Used to generate SMAP mappings during code generation.
 *
 * <p>This class captures metadata from {@link org.drools.drl.ast.descr.RuleDescr}
 * during model generation and makes it available during code generation for SMAP creation.
 *
 * <h2>Example:</h2>
 * <pre>
 * RHSLineInfo lineInfo = new RHSLineInfo(
 *     "OrderRule",                    // Rule name
 *     "order.drl",                    // DRL file name
 *     "src/main/resources/order.drl", // Full DRL file path
 *     10,                             // RHS starts at line 10 (then keyword)
 *     15                              // RHS ends at line 15 (end keyword)
 * );
 * packageModel.registerRHSLineInfo("rule_OrderRule", lineInfo);
 * </pre>
 */
public class RHSLineInfo implements Serializable {

    private static final long serialVersionUID = 1L;

    private final String ruleName;
    private final String drlFileName;      // e.g., "order.drl"
    private final String drlFilePath;      // e.g., "src/main/resources/order.drl"
    private final int drlStartLine;        // RHS start line in DRL (1-based)
    private final int drlEndLine;          // RHS end line in DRL (1-based)
    private final int javaStartLine;       // Generated method start line (tracked during code gen)

    /**
     * Create RHS line info without Java line number (set during code generation).
     *
     * @param ruleName Rule name
     * @param drlFileName DRL file name
     * @param drlFilePath Full path to DRL file
     * @param drlStartLine RHS start line (line where "then" keyword appears)
     * @param drlEndLine RHS end line (line where "end" keyword appears)
     */
    public RHSLineInfo(String ruleName, String drlFileName, String drlFilePath,
                       int drlStartLine, int drlEndLine) {
        this(ruleName, drlFileName, drlFilePath, drlStartLine, drlEndLine, -1);
    }

    /**
     * Create RHS line info with Java line number.
     *
     * @param ruleName Rule name
     * @param drlFileName DRL file name
     * @param drlFilePath Full path to DRL file
     * @param drlStartLine RHS start line in DRL
     * @param drlEndLine RHS end line in DRL
     * @param javaStartLine Generated Java method start line
     */
    public RHSLineInfo(String ruleName, String drlFileName, String drlFilePath,
                       int drlStartLine, int drlEndLine, int javaStartLine) {
        this.ruleName = ruleName;
        this.drlFileName = drlFileName;
        this.drlFilePath = drlFilePath;
        this.drlStartLine = drlStartLine;
        this.drlEndLine = drlEndLine;
        this.javaStartLine = javaStartLine;
    }

    /**
     * Get rule name.
     */
    public String getRuleName() {
        return ruleName;
    }

    /**
     * Get DRL file name (simple name, e.g., "order.drl").
     */
    public String getDrlFileName() {
        return drlFileName;
    }

    /**
     * Get DRL file path (full path, e.g., "src/main/resources/order.drl").
     */
    public String getDrlFilePath() {
        return drlFilePath;
    }

    /**
     * Get DRL start line (line where "then" keyword appears).
     */
    public int getDrlStartLine() {
        return drlStartLine;
    }

    /**
     * Get DRL end line (line where "end" keyword appears).
     */
    public int getDrlEndLine() {
        return drlEndLine;
    }

    /**
     * Get Java start line (generated method start line, or -1 if not set).
     */
    public int getJavaStartLine() {
        return javaStartLine;
    }

    /**
     * Create a copy with updated Java start line.
     *
     * @param javaStartLine Generated Java method start line
     * @return New RHSLineInfo instance with updated Java line
     */
    public RHSLineInfo withJavaStartLine(int javaStartLine) {
        return new RHSLineInfo(ruleName, drlFileName, drlFilePath,
                               drlStartLine, drlEndLine, javaStartLine);
    }

    /**
     * Convert relative line number (within RHS block) to absolute DRL line.
     *
     * @param relativeLine Line number relative to RHS start (0-based)
     * @return Absolute line number in DRL file (1-based)
     */
    public int toAbsoluteLine(int relativeLine) {
        return drlStartLine + relativeLine;
    }

    @Override
    public String toString() {
        return String.format(
            "RHSLineInfo[rule=%s, file=%s, drlLines=%d-%d, javaLine=%d]",
            ruleName, drlFileName, drlStartLine, drlEndLine, javaStartLine
        );
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;

        RHSLineInfo that = (RHSLineInfo) o;

        if (drlStartLine != that.drlStartLine) return false;
        if (drlEndLine != that.drlEndLine) return false;
        if (javaStartLine != that.javaStartLine) return false;
        if (ruleName != null ? !ruleName.equals(that.ruleName) : that.ruleName != null)
            return false;
        if (drlFileName != null ? !drlFileName.equals(that.drlFileName) : that.drlFileName != null)
            return false;
        return drlFilePath != null ? drlFilePath.equals(that.drlFilePath) : that.drlFilePath == null;
    }

    @Override
    public int hashCode() {
        int result = ruleName != null ? ruleName.hashCode() : 0;
        result = 31 * result + (drlFileName != null ? drlFileName.hashCode() : 0);
        result = 31 * result + (drlFilePath != null ? drlFilePath.hashCode() : 0);
        result = 31 * result + drlStartLine;
        result = 31 * result + drlEndLine;
        result = 31 * result + javaStartLine;
        return result;
    }
}
