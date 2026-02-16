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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Generates JSR-45 compliant SMAP (Source Map) for DRL to Java line mapping.
 *
 * <p>SMAP enables source-level debugging of DRL rules in IDEs like IntelliJ IDEA and Eclipse.
 * Each DroolsSmapGenerator instance represents ONE output .class file and can map to multiple input DRL files.
 *
 * <h2>JSR-45 Key Concepts:</h2>
 * <ul>
 *   <li><b>SMAP Line 2</b>: Output Java file name (e.g., "RulesXXXRuleMethods0.java")</li>
 *   <li><b>*F Section</b>: Lists INPUT DRL files with InputFileID (1-based per JSR-45 spec)</li>
 *   <li><b>*L Section</b>: Line mappings (InputLine#InputFileID:OutputLine[,LineCount])</li>
 *   <li><b>One SMAP = One Output Class</b>: Each generated Java class has its own SMAP instance</li>
 * </ul>
 *
 * <h2>Example Usage:</h2>
 * <pre>
 * DroolsSmapGenerator smapGen = new DroolsSmapGenerator("RulesXXX.java");
 * int fileId = smapGen.addInputFile("order.drl", "src/main/resources/order.drl");
 * smapGen.addLineMapping(10, 50, fileId);  // DRL line 10 -> Java line 50
 * String smap = smapGen.generate();
 * </pre>
 *
 * @see <a href="https://jcp.org/en/jsr/detail?id=45">JSR-45 Specification</a>
 */
public class DroolsSmapGenerator {

    private static final Logger logger = LoggerFactory.getLogger(DroolsSmapGenerator.class);

    private static final String DEFAULT_STRATUM_NAME = "DRL";
    private static final int MAX_SMAP_SIZE = 60000;  // Java class attribute max = 65535, leave buffer
    private static final int WARN_SMAP_SIZE = 50000;

    private final String outputFileName;      // Output Java class name (SMAP line 2)
    private final String stratumName;         // Language stratum (default: "DRL")

    // Support multiple input DRL files
    private final Map<String, Integer> inputFileMap = new LinkedHashMap<>();  // DRL path -> InputFileID
    private final List<LineMapping> lineMappings = new ArrayList<>();

    private int nextInputFileId = 1;          // Input FileID starts from 1 per JSR-45 spec
    private String defaultInputFile;          // First registered DRL file
    private int estimatedSmapSize = 0;        // Size monitoring

    /**
     * Create SMAP generator for an output Java class.
     *
     * @param outputFileName Output Java file name (e.g., "RulesXXXRuleMethods0.java")
     */
    public DroolsSmapGenerator(String outputFileName) {
        this(outputFileName, DEFAULT_STRATUM_NAME);
    }

    /**
     * Create SMAP generator with custom stratum name.
     *
     * @param outputFileName Output Java file name
     * @param stratumName Language stratum name (default: "DRL")
     */
    public DroolsSmapGenerator(String outputFileName, String stratumName) {
        if (outputFileName == null || outputFileName.isEmpty()) {
            throw new IllegalArgumentException("Output Java file name is required");
        }
        this.outputFileName = outputFileName;
        this.stratumName = stratumName != null ? stratumName : DEFAULT_STRATUM_NAME;
        logger.debug("Created DroolsSmapGenerator for output file: {}", outputFileName);
    }

    /**
     * Register an input DRL file and assign InputFileID.
     * First registered file becomes default (InputFileID=0).
     *
     * @param fileName DRL file name (e.g., "order.drl")
     * @param filePath Full path to DRL file (e.g., "src/main/resources/order.drl")
     * @return InputFileID (1-based per JSR-45 spec)
     */
    public int addInputFile(String fileName, String filePath) {
        if (fileName == null || fileName.isEmpty()) {
            throw new IllegalArgumentException("Input file name is required");
        }

        // Use filePath as key to avoid duplicates
        String key = filePath != null ? filePath : fileName;

        if (!inputFileMap.containsKey(key)) {
            int fileId = nextInputFileId++;
            inputFileMap.put(key, fileId);

            // First file = default
            if (defaultInputFile == null) {
                defaultInputFile = key;
            }

            logger.debug("Registered input DRL file: {} (path: {}) -> InputFileID={}",
                         fileName, filePath, fileId);
        }

        return inputFileMap.get(key);
    }

    /**
     * Add a single line mapping from DRL to Java.
     *
     * @param drlLine DRL source line number (1-based)
     * @param javaLine Java output line number (1-based)
     * @param inputFileId Input DRL file ID (from addInputFile)
     */
    public void addLineMapping(int drlLine, int javaLine, int inputFileId) {
        addRangeMapping(drlLine, javaLine, 1, inputFileId);
    }

    /**
     * Add a single line mapping using default input file.
     *
     * @param drlLine DRL source line number (1-based)
     * @param javaLine Java output line number (1-based)
     */
    public void addLineMapping(int drlLine, int javaLine) {
        if (defaultInputFile == null) {
            throw new IllegalStateException("No input DRL file registered");
        }
        int inputFileId = inputFileMap.get(defaultInputFile);
        addLineMapping(drlLine, javaLine, inputFileId);
    }

    /**
     * Add a range mapping for multiple consecutive lines.
     *
     * @param drlStartLine DRL start line number (1-based)
     * @param javaStartLine Java start line number (1-based)
     * @param lineCount Number of consecutive lines to map
     * @param inputFileId Input DRL file ID
     */
    public void addRangeMapping(int drlStartLine, int javaStartLine, int lineCount, int inputFileId) {
        if (lineCount < 1) {
            throw new IllegalArgumentException("Line count must be >= 1");
        }

        lineMappings.add(new LineMapping(inputFileId, drlStartLine, javaStartLine, lineCount));

        // Size monitoring
        estimatedSmapSize += 20;  // Each mapping ~20 bytes
        if (estimatedSmapSize > MAX_SMAP_SIZE) {
            logger.error("SMAP size exceeds {} bytes. Use rule-level granularity or split package.",
                        MAX_SMAP_SIZE);
            throw new SmapSizeExceededException(
                "SMAP size exceeds " + MAX_SMAP_SIZE + " bytes. " +
                "Consider using rule-level granularity or splitting the package."
            );
        } else if (estimatedSmapSize > WARN_SMAP_SIZE) {
            logger.warn("SMAP size approaching limit: {} bytes (max {})",
                       estimatedSmapSize, MAX_SMAP_SIZE);
        }

        logger.trace("Added mapping: DRL[InputFileID={}] line {} -> Java line {} (+{})",
                    inputFileId, drlStartLine, javaStartLine, lineCount);
    }

    /**
     * Generate the complete SMAP string.
     *
     * @return JSR-45 compliant SMAP string, or null if no mappings
     */
    public String generate() {
        if (defaultInputFile == null) {
            logger.warn("No input DRL file registered, cannot generate SMAP");
            return null;
        }

        if (lineMappings.isEmpty()) {
            logger.debug("No line mappings, skipping SMAP generation");
            return null;
        }

        StringBuilder smap = new StringBuilder();

        // Header
        smap.append("SMAP\n");
        smap.append(outputFileName).append("\n");
        smap.append(stratumName).append("\n");

        // Stratum section
        smap.append("*S ").append(stratumName).append("\n");

        // File section (*F) - Lists INPUT DRL files
        smap.append("*F\n");
        for (Map.Entry<String, Integer> entry : inputFileMap.entrySet()) {
            String filePath = entry.getKey();
            int fileId = entry.getValue();

            // Extract file name from path
            String fileName = extractFileName(filePath);

            smap.append("+ ").append(fileId)
                .append(" ").append(fileName).append("\n")
                .append(filePath).append("\n");
        }

        // Line section (*L) - MUST be sorted by output line number
        smap.append("*L\n");
        lineMappings.sort(Comparator.comparingInt(lm -> lm.outputLine));

        int defaultFileId = inputFileMap.get(defaultInputFile);

        for (LineMapping lm : lineMappings) {
            // Format: InputLine[#InputFileID][,LineCount]:OutputLine
            smap.append(lm.inputLine);

            // Add InputFileID if not default (FileID 0)
            if (lm.inputFileId != defaultFileId) {
                smap.append("#").append(lm.inputFileId);
            }

            // Add line count if > 1
            if (lm.lineCount > 1) {
                smap.append(",").append(lm.lineCount);
            }

            smap.append(":").append(lm.outputLine).append("\n");
        }

        // End marker
        smap.append("*E\n");

        String result = smap.toString();

        // Final size check
        int actualSize = result.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        if (actualSize > MAX_SMAP_SIZE) {
            logger.error("Generated SMAP exceeds size limit: {} bytes (max {})",
                        actualSize, MAX_SMAP_SIZE);
            throw new SmapSizeExceededException(
                "Generated SMAP is " + actualSize + " bytes, exceeds limit " + MAX_SMAP_SIZE
            );
        }

        logger.info("Generated SMAP for {}: {} bytes, {} mappings, {} input DRL files",
                   outputFileName, actualSize, lineMappings.size(), inputFileMap.size());

        return result;
    }

    /**
     * Extract file name from file path.
     */
    private String extractFileName(String filePath) {
        if (filePath == null) {
            return "unknown.drl";
        }
        int lastSlash = Math.max(filePath.lastIndexOf('/'), filePath.lastIndexOf('\\'));
        return lastSlash >= 0 ? filePath.substring(lastSlash + 1) : filePath;
    }

    /**
     * Internal class to represent a line mapping.
     * Format: InputLine#InputFileID:OutputLine[,LineCount]
     */
    private static class LineMapping {
        final int inputFileId;    // Input DRL file ID (from *F section, 1-based)
        final int inputLine;      // DRL line number (1-based)
        final int outputLine;     // Java line number in output file (1-based)
        final int lineCount;      // Number of consecutive lines

        LineMapping(int inputFileId, int inputLine, int outputLine, int lineCount) {
            this.inputFileId = inputFileId;
            this.inputLine = inputLine;
            this.outputLine = outputLine;
            this.lineCount = lineCount;
        }
    }

    /**
     * Exception thrown when SMAP size exceeds class attribute limit.
     */
    public static class SmapSizeExceededException extends RuntimeException {
        public SmapSizeExceededException(String message) {
            super(message);
        }
    }
}
