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

import java.util.Map;

import org.drools.compiler.compiler.io.memory.MemoryFileSystem;
import org.drools.util.PortablePath;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Embeds SMAP (Source Map) content into compiled Java bytecode using ASM.
 * Modifies the SourceDebugExtension attribute to enable JSR-45 debugging.
 *
 * <h2>Usage:</h2>
 * <pre>
 * // After Java compilation, before class loading:
 * Map&lt;String, String&gt; smapMap = ...;  // className -> SMAP content
 * SmapEmbedder.embedSmap(memoryFileSystem, smapMap);
 * </pre>
 *
 * <p>The SMAP content is embedded as the SourceDebugExtension attribute in the class file,
 * which is automatically read by Java debuggers (IntelliJ IDEA, Eclipse, JDB) to map
 * Java bytecode lines back to DRL source lines.
 *
 * @see <a href="https://jcp.org/en/jsr/detail?id=45">JSR-45 Specification</a>
 */
public class SmapEmbedder {

    private static final Logger logger = LoggerFactory.getLogger(SmapEmbedder.class);

    /**
     * Embed SMAP into all classes in the MemoryFileSystem.
     *
     * @param trgMfs MemoryFileSystem containing compiled .class files
     * @param smapMap Map of className (fully qualified) -> SMAP content
     */
    public static void embedSmap(MemoryFileSystem trgMfs, Map<String, String> smapMap) {
        if (trgMfs == null || smapMap == null || smapMap.isEmpty()) {
            logger.debug("No SMAP to embed (trgMfs or smapMap is null/empty)");
            return;
        }

        logger.info("Embedding SMAP into {} classes", smapMap.size());

        for (Map.Entry<String, String> entry : smapMap.entrySet()) {
            String className = entry.getKey();
            String smapContent = entry.getValue();

            if (smapContent == null || smapContent.isEmpty()) {
                logger.debug("Skipping empty SMAP for class: {}", className);
                continue;
            }

            try {
                embedSmapIntoClass(trgMfs, className, smapContent);
            } catch (Exception e) {
                logger.error("Failed to embed SMAP into class: {}", className, e);
                // Continue with other classes (non-fatal)
            }
        }
    }

    /**
     * Embed SMAP into a single class in the MemoryFileSystem.
     *
     * @param trgMfs MemoryFileSystem containing the .class file
     * @param className Fully qualified class name (e.g., "pkg.RulesXXX")
     * @param smapContent SMAP text content
     */
    private static void embedSmapIntoClass(MemoryFileSystem trgMfs,
                                           String className,
                                           String smapContent) {
        PortablePath classPath = PortablePath.of(className.replace('.', '/') + ".class");

        byte[] originalBytecode = trgMfs.getMap().get(classPath);
        if (originalBytecode == null) {
            logger.warn("Class file not found for SMAP embedding: {}", className);
            return;
        }

        logger.debug("Embedding SMAP into class: {} ({} bytes)", className, originalBytecode.length);
        System.out.println("[SMAP DEBUG] Embedding SMAP into class: " + className);
        System.out.println("[SMAP DEBUG] SMAP content (" + smapContent.length() + " chars):");
        System.out.println(smapContent);
        System.out.println("[SMAP DEBUG] --- End of SMAP for " + className + " ---");

        byte[] modifiedBytecode = embedSmapIntoClass(originalBytecode, smapContent, className);

        // Replace bytecode in MemoryFileSystem
        trgMfs.write(classPath, modifiedBytecode);

        logger.debug("Successfully embedded SMAP into class: {} (new size: {} bytes)",
                    className, modifiedBytecode.length);
    }

    /**
     * Embed SMAP into a single class bytecode.
     *
     * @param originalBytecode Original .class bytes
     * @param smapContent SMAP text content
     * @param className Class name for logging
     * @return Modified bytecode with SMAP embedded
     */
    private static byte[] embedSmapIntoClass(byte[] originalBytecode,
                                             String smapContent,
                                             String className) {
        ClassReader cr = new ClassReader(originalBytecode);
        ClassWriter cw = new ClassWriter(cr, 0);

        ClassVisitor cv = new SmapInjectingClassVisitor(cw, smapContent, className);

        cr.accept(cv, 0);
        return cw.toByteArray();
    }

    /**
     * Verify if bytecode contains SourceDebugExtension.
     * Useful for testing.
     *
     * @param bytecode Class bytecode
     * @return true if SourceDebugExtension is present
     */
    public static boolean hasSourceDebugExtension(byte[] bytecode) {
        if (bytecode == null || bytecode.length == 0) {
            return false;
        }

        ClassReader cr = new ClassReader(bytecode);
        boolean[] found = {false};

        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visitSource(String source, String debug) {
                if (debug != null && debug.startsWith("SMAP")) {
                    found[0] = true;
                }
            }
        };

        cr.accept(cv, 0);
        return found[0];
    }

    /**
     * ClassVisitor that injects SMAP into the SourceDebugExtension attribute.
     */
    private static class SmapInjectingClassVisitor extends ClassVisitor {

        private final String smapContent;
        private final String className;
        private String sourceFile;
        private boolean sourceVisited = false;

        SmapInjectingClassVisitor(ClassWriter cw, String smapContent, String className) {
            super(Opcodes.ASM9, cw);
            this.smapContent = smapContent;
            this.className = className;
        }

        @Override
        public void visitSource(String source, String debug) {
            this.sourceFile = source;
            this.sourceVisited = true;

            // Replace debug extension with our SMAP
            logger.trace("Injecting SMAP into source for class: {} (source file: {})",
                        className, source);
            super.visitSource(source, smapContent);
        }

        @Override
        public void visitEnd() {
            // If visitSource was never called, add it now
            if (!sourceVisited) {
                // Extract simple name from class name
                String simpleClassName = extractSimpleClassName(className);
                String sourceFileName = simpleClassName + ".java";

                logger.debug("No source attribute found, adding with SMAP for class: {}",
                           className);
                super.visitSource(sourceFileName, smapContent);
            }
            super.visitEnd();
        }

        private String extractSimpleClassName(String fullClassName) {
            int lastDot = fullClassName.lastIndexOf('.');
            String simpleClass = lastDot >= 0 ? fullClassName.substring(lastDot + 1) : fullClassName;

            // Remove inner class markers
            int dollarIndex = simpleClass.indexOf('$');
            return dollarIndex >= 0 ? simpleClass.substring(0, dollarIndex) : simpleClass;
        }
    }
}
