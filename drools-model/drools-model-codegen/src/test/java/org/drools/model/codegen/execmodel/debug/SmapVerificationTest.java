/*
 * Copyright 2005 JBoss Inc
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.drools.model.codegen.execmodel.debug;

import java.io.IOException;
import java.io.InputStream;

import org.drools.model.codegen.execmodel.BaseModelTest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.kie.api.KieServices;
import org.kie.api.builder.KieBuilder;
import org.kie.api.builder.KieFileSystem;
import org.kie.api.builder.ReleaseId;
import org.kie.api.runtime.KieContainer;
import org.kie.api.runtime.KieSession;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Opcodes;

import static org.assertj.core.api.Assertions.assertThat;

public class SmapVerificationTest extends BaseModelTest {

    public SmapVerificationTest(RUN_TYPE testRunType) {
        super(testRunType);
    }

    @Before
    public void enableSmap() {
        System.setProperty("drools.debug.enableSmap", "true");
    }

    @After
    public void disableSmap() {
        System.clearProperty("drools.debug.enableSmap");
    }

    @Test
    public void testSmapEmbeddedInGeneratedRuleClass() throws Exception {
        // SMAP only works with executable model
        if (testRunType == RUN_TYPE.STANDARD_FROM_DRL) {
            return;
        }

        String drl =
                "package org.drools.test.smap\n" +
                "import org.drools.model.codegen.execmodel.debug.Customer\n" +
                "\n" +
                "rule \"Test SMAP Rule\"\n" +
                "when\n" +
                "    $customer : Customer(age > 18)\n" +
                "then\n" +
                "    $customer.setStatus(\"ADULT\");\n" +
                "    System.out.println(\"Rule fired\");\n" +
                "end\n";

        KieServices ks = KieServices.get();
        ReleaseId releaseId = ks.newReleaseId("org.kie", "smap-test", "1.0");

        KieFileSystem kfs = ks.newKieFileSystem();
        kfs.writePomXML(generatePom(releaseId));
        kfs.write("src/main/resources/smap-test.drl", drl);

        KieBuilder kieBuilder = ks.newKieBuilder(kfs).buildAll();
        assertThat(kieBuilder.getResults().getMessages()).isEmpty();

        KieContainer kContainer = ks.newKieContainer(releaseId);
        KieSession kSession = kContainer.newKieSession();

        // Run the rule to ensure it works
        Customer customer = new Customer(20);
        kSession.insert(customer);
        int rulesFired = kSession.fireAllRules();
        assertThat(rulesFired).isEqualTo(1);
        assertThat(customer.getStatus()).isEqualTo("ADULT");

        // Verify SMAP in generated rule class
        boolean smapFound = verifySmapInClassLoader(kContainer.getClassLoader(), "org.drools.test.smap");

        assertThat(smapFound)
            .as("SMAP should be embedded in generated rule classes")
            .isTrue();

        kSession.dispose();
    }

    @Test
    public void testSmapWithModifyStatement() throws Exception {
        // SMAP only works with executable model
        if (testRunType == RUN_TYPE.STANDARD_FROM_DRL) {
            return;
        }

        String drl =
                "package org.drools.test.smap.modify\n" +
                "import org.drools.model.codegen.execmodel.debug.Customer\n" +
                "\n" +
                "rule \"Modify SMAP Test\"\n" +
                "when\n" +
                "    $customer : Customer(age < 18)\n" +
                "then\n" +
                "    modify($customer) {\n" +
                "        setAge(18),\n" +
                "        setStatus(\"ADULT\")\n" +
                "    }\n" +
                "end\n";

        KieServices ks = KieServices.get();
        ReleaseId releaseId = ks.newReleaseId("org.kie", "smap-modify-test", "1.0");

        KieFileSystem kfs = ks.newKieFileSystem();
        kfs.writePomXML(generatePom(releaseId));
        kfs.write("src/main/resources/smap-modify-test.drl", drl);

        KieBuilder kieBuilder = ks.newKieBuilder(kfs).buildAll();
        assertThat(kieBuilder.getResults().getMessages()).isEmpty();

        KieContainer kContainer = ks.newKieContainer(releaseId);
        KieSession kSession = kContainer.newKieSession();

        // Run the rule
        Customer customer = new Customer(16);
        kSession.insert(customer);
        int rulesFired = kSession.fireAllRules();
        assertThat(rulesFired).isEqualTo(1);
        assertThat(customer.getAge()).isEqualTo(18);

        // Verify SMAP
        boolean smapFound = verifySmapInClassLoader(kContainer.getClassLoader(),
                                                     "org.drools.test.smap.modify");

        assertThat(smapFound)
            .as("SMAP should be embedded even with modify statements")
            .isTrue();

        kSession.dispose();
    }

    /**
     * Verify SMAP in generated classes by scanning class loader.
     */
    private boolean verifySmapInClassLoader(ClassLoader classLoader, String packageName)
            throws IOException {

        // Try common generated class name patterns
        String[] classPatterns = {
            "Rules%sRuleMethods0",
            "Rules%sRuleMethods1",
            "P%sRuleMethods0",
            "Rules%s"
        };

        String packagePath = packageName.replace('.', '/');
        String packageId = packageName.replace(".", "").toUpperCase();

        for (String pattern : classPatterns) {
            String className = String.format(pattern, packageId);
            String resourcePath = packagePath + "/" + className + ".class";

            InputStream is = classLoader.getResourceAsStream(resourcePath);
            if (is != null) {
                try {
                    byte[] bytecode = readAllBytes(is);

                    // Check for SMAP
                    if (SmapEmbedder.hasSourceDebugExtension(bytecode)) {
                        System.out.println("Found SMAP in class: " + className);

                        // Extract and print SMAP content for debugging
                        String smapContent = extractSmap(bytecode);
                        if (smapContent != null) {
                            System.out.println("SMAP Content:");
                            System.out.println(smapContent);
                        }

                        return true;
                    }
                } finally {
                    is.close();
                }
            }
        }

        System.out.println("No SMAP found in package: " + packageName);
        return false;
    }

    /**
     * Extract SMAP content from bytecode.
     */
    private String extractSmap(byte[] bytecode) {
        ClassReader cr = new ClassReader(bytecode);
        String[] smapContent = {null};

        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visitSource(String source, String debug) {
                smapContent[0] = debug;
            }
        };

        cr.accept(cv, 0);
        return smapContent[0];
    }

    /**
     * Read all bytes from InputStream.
     */
    private byte[] readAllBytes(InputStream is) throws IOException {
        byte[] buffer = new byte[8192];
        int bytesRead;
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();

        while ((bytesRead = is.read(buffer)) != -1) {
            baos.write(buffer, 0, bytesRead);
        }

        return baos.toByteArray();
    }

    /**
     * Generate Maven POM content.
     */
    private String generatePom(ReleaseId releaseId) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
               "<project xmlns=\"http://maven.apache.org/POM/4.0.0\">\n" +
               "  <modelVersion>4.0.0</modelVersion>\n" +
               "  <groupId>" + releaseId.getGroupId() + "</groupId>\n" +
               "  <artifactId>" + releaseId.getArtifactId() + "</artifactId>\n" +
               "  <version>" + releaseId.getVersion() + "</version>\n" +
               "</project>";
    }
}
