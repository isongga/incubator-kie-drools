package org.drools.model.codegen.execmodel.debug;

import java.io.File;
import java.io.FileOutputStream;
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

import static org.assertj.core.api.Assertions.assertThat;

public class SmapClassLoaderTest extends BaseModelTest {

    public SmapClassLoaderTest(RUN_TYPE testRunType) {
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
    public void testExtractAndVerifySmapFromClassLoader() throws Exception {
        // Skip for STANDARD_FROM_DRL as it doesn't use executable model
        if (testRunType == RUN_TYPE.STANDARD_FROM_DRL) {
            System.out.println("=== Skipping test for STANDARD_FROM_DRL mode");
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
        ReleaseId releaseId = ks.newReleaseId("org.kie", "smap-classloader-test", "1.0");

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

        System.out.println("=== Test run type: " + testRunType);
        System.out.println("=== Searching for generated rule classes...");

        // Export directory
        File exportDir = new File("/tmp/drools-smap-classloader-test");
        exportDir.mkdirs();

        // Try to find and export generated classes
        ClassLoader classLoader = kContainer.getClassLoader();

        // List all loaded classes in the package
        System.out.println("=== Attempting to enumerate loaded classes...");
        try {
            java.lang.reflect.Field f = ClassLoader.class.getDeclaredField("classes");
            f.setAccessible(true);
            @SuppressWarnings("unchecked")
            java.util.Vector<Class<?>> classes = (java.util.Vector<Class<?>>) f.get(classLoader);

            System.out.println("=== Classes loaded in this ClassLoader:");
            for (Class<?> cls : classes) {
                String className = cls.getName();
                if (className.startsWith("org.drools")) {
                    System.out.println("  " + className);
                }
            }
        } catch (Exception e) {
            System.out.println("Cannot enumerate classes: " + e.getMessage());
        }

        // Common patterns for generated class names
        String[] packagePrefixes = {"org.drools.test.smap", "org/drools/test/smap"};
        String[] classNamePatterns = {
            "Rules%s",
            "Rules%sRuleMethods0",
            "P%s",
            "P%sRuleMethods0",
            "RulesORGDROOLSTESTSMAP",
            "RulesORGDROOLSTESTSMAPRuleMethods0",
            "PORGDROOLSTESTSMAP"
        };

        int exportCount = 0;
        boolean smapFound = false;

        for (String pkgPrefix : packagePrefixes) {
            for (String pattern : classNamePatterns) {
                String simpleClassName = String.format(pattern, "");
                String fullClassName = pkgPrefix.replace('/', '.') + "." + simpleClassName;
                String resourcePath = pkgPrefix.replace('.', '/') + "/" + simpleClassName + ".class";

                try {
                    InputStream is = classLoader.getResourceAsStream(resourcePath);
                    if (is != null) {
                        byte[] bytecode = readAllBytes(is);
                        is.close();

                        System.out.println("Found class: " + fullClassName + " (" + bytecode.length + " bytes)");

                        // Export to file
                        File outputFile = new File(exportDir, resourcePath);
                        outputFile.getParentFile().mkdirs();
                        try (FileOutputStream fos = new FileOutputStream(outputFile)) {
                            fos.write(bytecode);
                        }
                        System.out.println("  Exported to: " + outputFile.getAbsolutePath());

                        // Check for SMAP
                        if (SmapEmbedder.hasSourceDebugExtension(bytecode)) {
                            System.out.println("  [OK] SourceDebugExtension FOUND!");
                            smapFound = true;
                        } else {
                            System.out.println("  [WARN] No SourceDebugExtension");
                        }

                        exportCount++;
                    }
                } catch (Exception e) {
                    // Class not found, continue
                }
            }
        }

        System.out.println("=== Exported " + exportCount + " class files");

        if (exportCount > 0) {
            System.out.println("=== Run the following command to check SMAP:");
            System.out.println("find " + exportDir.getAbsolutePath() + " -name '*.class' -exec javap -v {} \\; | grep -A 30 SourceDebugExtension");
        }

        // Assert that we found at least one class and SMAP
        assertThat(exportCount).as("Should find at least one generated class").isGreaterThan(0);
        assertThat(smapFound).as("SMAP should be embedded in at least one class").isTrue();

        kSession.dispose();
    }

    private byte[] readAllBytes(InputStream is) throws Exception {
        byte[] buffer = new byte[8192];
        int bytesRead;
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();

        while ((bytesRead = is.read(buffer)) != -1) {
            baos.write(buffer, 0, bytesRead);
        }

        return baos.toByteArray();
    }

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
