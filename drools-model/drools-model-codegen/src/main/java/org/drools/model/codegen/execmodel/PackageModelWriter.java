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

package org.drools.model.codegen.execmodel;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import org.drools.model.codegen.execmodel.debug.DroolsSmapGenerator;
import org.drools.model.codegen.execmodel.debug.RHSLineInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.regex.Pattern;

import static org.drools.model.codegen.execmodel.PackageModel.DOMAIN_CLASSESS_METADATA_FILE_NAME;

public class PackageModelWriter {

    private static final Logger logger = LoggerFactory.getLogger(PackageModelWriter.class);

    /** Precompiled pattern to detect framework-generated variables with __ prefix. */
    private static final Pattern FRAMEWORK_VAR_PATTERN = Pattern.compile("\\b__\\w+");

    private final PackageModel packageModel;
    private final List<DeclaredTypeWriter> declaredTypes;
    private final List<AccumulateClassWriter> accumulateClasses;
    private final List<RuleUnitWriter> ruleUnitWriters;
    private final RuleWriter ruleWriter;
    private final DomainClassesMetadata domainClassesMetadata;

    public PackageModelWriter(PackageModel packageModel) {
        this.packageModel = packageModel;
        this.declaredTypes = toDeclaredTypeWriters(packageModel);
        this.accumulateClasses = toAccumulateClassWriters(packageModel);
        PackageModel.RuleSourceResult ruleSourceResult = packageModel.getRulesSource();
        this.ruleWriter = new RuleWriter(packageModel.getRulesFileName(), ruleSourceResult, packageModel);
        this.ruleUnitWriters = toRuleUnitWriters(packageModel, ruleSourceResult);
        this.domainClassesMetadata = new DomainClassesMetadata(packageModel);
    }

    public List<DeclaredTypeWriter> getDeclaredTypes() {
        return declaredTypes;
    }

    public List<AccumulateClassWriter> getAccumulateClasses() {
        return accumulateClasses;
    }

    public List<RuleUnitWriter> getRuleUnitWriters() {
        return ruleUnitWriters;
    }

    public RuleWriter getRules() {
        return ruleWriter;
    }

    public DomainClassesMetadata getDomainClassesMetadata() {
        return domainClassesMetadata;
    }

    private List<AccumulateClassWriter> toAccumulateClassWriters(PackageModel packageModel) {
        return packageModel.getGeneratedAccumulateClasses().stream().map(pojo -> new AccumulateClassWriter(pojo, packageModel)).collect(Collectors.toList());
    }

    private List<RuleUnitWriter> toRuleUnitWriters(PackageModel packageModel, PackageModel.RuleSourceResult ruleSourceResult) {
        return packageModel.getRuleUnits().stream().map(ruleUnitDescr -> new RuleUnitWriter(packageModel, ruleSourceResult, ruleUnitDescr)).collect(Collectors.toList());
    }

    private static List<DeclaredTypeWriter> toDeclaredTypeWriters(PackageModel packageModel) {
        return packageModel.getGeneratedPOJOsSource().stream().map(pojo -> new DeclaredTypeWriter(pojo, packageModel)).collect(Collectors.toList());
    }

    public PackageModel getPackageModel() {
        return packageModel;
    }

    /**
     * Generate SMAP (Source Map) for all rule classes (JSR-45 debugging support).
     *
     * <p>This method generates JSR-45 compliant SMAP content for each generated rule class,
     * mapping Java bytecode lines back to DRL source lines. The SMAP is later embedded into
     * the .class file's SourceDebugExtension attribute by {@link org.drools.model.codegen.execmodel.debug.SmapEmbedder}.
     *
     * @return Map of fully qualified class name -> SMAP content
     */
    public Map<String, String> generateSmapForRules() {
        logger.debug("generateSmapForRules() called for package: {}", packageModel.getName());

        // Check if SMAP generation is enabled
        if (!packageModel.getConfiguration().isSmapEnabled()) {
            logger.debug("SMAP generation is disabled in configuration");
            return Collections.emptyMap();
        }
        logger.debug("SMAP generation is enabled");

        Map<String, String> smapMap = new HashMap<>();

        // Get all CompilationUnits (main + additional rule classes)
        PackageModel.RuleSourceResult ruleSourceResult = packageModel.getRulesSource();
        Collection<CompilationUnit> allUnits = new ArrayList<>();
        allUnits.add(ruleSourceResult.getMainRuleClass());
        allUnits.addAll(ruleSourceResult.getModelClasses());

        // Generate SMAP for each CompilationUnit
        logger.debug("Processing {} CompilationUnits", allUnits.size());
        for (CompilationUnit cu : allUnits) {
            String smap = generateSmapForCompilationUnit(cu);
            if (smap != null) {
                // Extract fully qualified class name
                String fullClassName = extractFullClassName(cu);
                if (fullClassName != null) {
                    logger.debug("Generated SMAP for class: {}", fullClassName);
                    smapMap.put(fullClassName, smap);
                }
            }
        }

        logger.debug("Total SMAP entries generated: {}", smapMap.size());
        return smapMap;
    }

    /**
     * Generate SMAP for a single CompilationUnit.
     */
    private String generateSmapForCompilationUnit(CompilationUnit cu) {
        // CRITICAL: Programmatically-created CompilationUnits don't have Range info.
        // We must parse the generated source to calculate ranges for SMAP generation.
        try {
            String sourceCode = cu.toString();
            cu = com.github.javaparser.StaticJavaParser.parse(sourceCode);
            logger.debug("Re-parsed CompilationUnit to calculate ranges");
        } catch (Exception e) {
            logger.warn("Failed to re-parse CompilationUnit: {}", e.getMessage());
            // Continue with original CU (won't have ranges, but we tried)
        }

        // Extract class info
        Optional<ClassOrInterfaceDeclaration> classOpt = cu.findFirst(ClassOrInterfaceDeclaration.class);
        if (!classOpt.isPresent()) {
            return null;
        }

        String simpleClassName = classOpt.get().getNameAsString();
        String outputFileName = simpleClassName + ".java";

        // Create SMAP generator
        DroolsSmapGenerator smapGen = new DroolsSmapGenerator(outputFileName);

        // Register all DRL files and build fileId map
        Map<String, Integer> fileIdMap = new HashMap<>();
        Map<String, RHSLineInfo> allLineInfo = packageModel.getAllRHSLineInfo();

        for (RHSLineInfo lineInfo : allLineInfo.values()) {
            String drlFilePath = lineInfo.getDrlFilePath();
            if (!fileIdMap.containsKey(drlFilePath)) {
                int fileId = smapGen.addInputFile(lineInfo.getDrlFileName(), drlFilePath);
                fileIdMap.put(drlFilePath, fileId);
            }
        }

        // If no DRL files registered, skip SMAP generation
        if (fileIdMap.isEmpty()) {
            logger.debug("No DRL files found for class: {}", simpleClassName);
            return null;
        }
        logger.debug("Class {} has {} DRL file(s)", simpleClassName, fileIdMap.size());

        // Phase 3: Statement-level precise mapping
        boolean hasMappings = false;
        List<MethodDeclaration> allMethods = cu.findAll(MethodDeclaration.class);
        logger.debug("Class {} has {} methods", simpleClassName, allMethods.size());

        int methodsWithLineInfo = 0;
        for (MethodDeclaration method : allMethods) {
            String methodName = method.getNameAsString();
            RHSLineInfo lineInfo = packageModel.getRHSLineInfo(methodName);

            if (lineInfo != null) {
                methodsWithLineInfo++;
                logger.debug("Method '{}' has RHSLineInfo: DRL lines {}-{}", methodName,
                    lineInfo.getDrlStartLine(), lineInfo.getDrlEndLine());
            }

            if (lineInfo != null && method.getBody().isPresent()) {
                Integer fileId = fileIdMap.get(lineInfo.getDrlFilePath());
                if (fileId != null) {
                    boolean generated = generateStatementLevelMappings(method, lineInfo, fileId, smapGen);
                    logger.debug("Method '{}' generated mappings: {}", methodName, generated);
                    hasMappings |= generated;
                } else {
                    logger.debug("Method '{}' skipped - fileId is null for path: {}", methodName, lineInfo.getDrlFilePath());
                }
            } else {
                if (lineInfo != null) {
                    logger.debug("Method '{}' skipped - body present: {}", methodName, method.getBody().isPresent());
                }
            }
        }

        logger.debug("Class {}: {} methods with RHSLineInfo, hasMappings={}", simpleClassName, methodsWithLineInfo, hasMappings);

        // Generate SMAP only if we have mappings
        return hasMappings ? smapGen.generate() : null;
    }

    /**
     * Generate statement-level SMAP mappings for a rule method (Phase 3).
     *
     * <p>This method analyzes the generated method body and creates precise mappings
     * from Java statements to DRL source lines, filtering out framework-injected code.
     *
     * @param method Rule method declaration
     * @param lineInfo DRL line information for this rule
     * @param fileId SMAP file ID for the DRL source
     * @param smapGen SMAP generator
     * @return true if any mappings were created
     */
    private boolean generateStatementLevelMappings(MethodDeclaration method, RHSLineInfo lineInfo,
                                                    int fileId, DroolsSmapGenerator smapGen) {
        com.github.javaparser.ast.stmt.BlockStmt body = method.getBody().get();

        // Collect all user code statements (filter out framework code)
        List<com.github.javaparser.ast.stmt.Statement> userStatements = new ArrayList<>();
        int totalStatements = body.getStatements().size();
        for (com.github.javaparser.ast.stmt.Statement stmt : body.getStatements()) {
            if (isUserCodeStatement(stmt)) {
                userStatements.add(stmt);
            }
        }

        logger.debug("Method body has {} total statements, {} user statements", totalStatements, userStatements.size());

        if (userStatements.isEmpty()) {
            logger.debug("No user statements found - all filtered as framework code");
            return false;
        }

        // Calculate DRL line range for this RHS
        int drlStartLine = lineInfo.getDrlStartLine();
        int drlEndLine = lineInfo.getDrlEndLine();
        int drlLineCount = Math.max(1, drlEndLine - drlStartLine + 1);

        // Distribute user statements across DRL line range
        int statementCount = userStatements.size();
        boolean hasMappings = false;

        int mappedCount = 0;  // Track actually mapped statements
        int statementsWithoutRange = 0;
        for (int i = 0; i < statementCount; i++) {
            com.github.javaparser.ast.stmt.Statement stmt = userStatements.get(i);
            if (!stmt.getRange().isPresent()) {
                statementsWithoutRange++;
                continue;
            }

            int javaLine = stmt.getRange().get().begin.line;

            // Map statement to proportional DRL line
            // Formula: drlLine = drlStartLine + (mappedCount * drlLineCount / statementCount)
            int relativeDrlLine = (mappedCount * drlLineCount) / statementCount;
            int drlLine = drlStartLine + relativeDrlLine;

            // Ensure drlLine doesn't exceed drlEndLine
            drlLine = Math.min(drlLine, drlEndLine);

            smapGen.addLineMapping(drlLine, javaLine, fileId);
            mappedCount++;  // Increment only when actually mapped
            hasMappings = true;
        }

        if (statementsWithoutRange > 0) {
            logger.warn("{} statements had no range info", statementsWithoutRange);
        }
        logger.debug("Created {} line mappings", mappedCount);

        return hasMappings;
    }

    /**
     * Check if a statement is user code (not framework-injected code).
     *
     * <p>Framework code includes:
     * <ul>
     *   <li>Variable declarations for BitMask, InternalFactHandle</li>
     *   <li>Calls to drools.update(), drools.insert(), drools.delete()</li>
     *   <li>Temporary variables with __ prefix</li>
     * </ul>
     *
     * @param stmt Statement to check
     * @return true if this is user code, false if framework code
     */
    private boolean isUserCodeStatement(com.github.javaparser.ast.stmt.Statement stmt) {
        String stmtStr = stmt.toString();

        // Framework code patterns
        if (stmtStr.contains("BitMask") ||
            stmtStr.contains("InternalFactHandle") ||
            stmtStr.contains("AllSetButLastBitMask")) {
            return false;
        }

        // drools.update/insert/delete are framework calls (user code uses modify{})
        if (stmtStr.contains("drools.update(") ||
            stmtStr.contains("drools.insert(") ||
            stmtStr.contains("drools.delete(")) {
            return false;
        }

        // Variables with __ prefix are framework-generated
        if (FRAMEWORK_VAR_PATTERN.matcher(stmtStr).find()) {
            return false;
        }

        // Assume everything else is user code
        return true;
    }

    /**
     * Extract fully qualified class name from CompilationUnit.
     */
    private String extractFullClassName(CompilationUnit cu) {
        Optional<ClassOrInterfaceDeclaration> classOpt = cu.findFirst(ClassOrInterfaceDeclaration.class);
        if (!classOpt.isPresent()) {
            return null;
        }

        String simpleClassName = classOpt.get().getNameAsString();
        String packageName = cu.getPackageDeclaration()
                .map(pd -> pd.getNameAsString())
                .orElse("");

        return packageName.isEmpty() ? simpleClassName : packageName + "." + simpleClassName;
    }

    public static class DomainClassesMetadata {

        private final String name, source;

        DomainClassesMetadata(PackageModel packageModel) {
            this(packageModel.getPathName() + "/" + DOMAIN_CLASSESS_METADATA_FILE_NAME + packageModel.getPackageUUID() + ".java",
                    packageModel.getDomainClassesMetadataSource());
        }

        DomainClassesMetadata(String name, String source) {
            this.name = name;
            this.source = source;
        }

        public String getName() {
            return name;
        }

        public String getSource() {
            return source;
        }
    }
}
