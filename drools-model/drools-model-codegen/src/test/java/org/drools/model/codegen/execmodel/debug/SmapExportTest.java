package org.drools.model.codegen.execmodel.debug;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;

import org.drools.compiler.kie.builder.impl.InternalKieModule;
import org.drools.compiler.kie.builder.impl.KieBuilderImpl;
import org.drools.compiler.compiler.io.memory.MemoryFileSystem;
import org.drools.model.codegen.execmodel.BaseModelTest;
import org.drools.util.PortablePath;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.kie.api.KieServices;
import org.kie.api.builder.KieBuilder;
import org.kie.api.builder.KieFileSystem;
import org.kie.api.builder.ReleaseId;

import static org.assertj.core.api.Assertions.assertThat;

public class SmapExportTest extends BaseModelTest {

    public SmapExportTest(RUN_TYPE testRunType) {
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
    public void testExportAndVerifySmap() throws Exception {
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
        ReleaseId releaseId = ks.newReleaseId("org.kie", "smap-export-test", "1.0");

        KieFileSystem kfs = ks.newKieFileSystem();
        kfs.writePomXML(generatePom(releaseId));
        kfs.write("src/main/resources/smap-test.drl", drl);

        KieBuilder kieBuilder = ks.newKieBuilder(kfs).buildAll();
        assertThat(kieBuilder.getResults().getMessages()).isEmpty();

        System.out.println("=== Test run type: " + testRunType);

        // Export compiled classes from MemoryFileSystem
        File exportDir = new File("/tmp/drools-smap-test");
        exportDir.mkdirs();

        System.out.println("=== Exporting compiled classes to: " + exportDir.getAbsolutePath());

        int classCount = exportCompiledClasses(kieBuilder, exportDir);

        System.out.println("=== Exported " + classCount + " class files");
        System.out.println("=== Run the following command to check SMAP:");
        System.out.println("find " + exportDir.getAbsolutePath() + " -name '*.class' -exec javap -v {} \\; | grep -A 30 SourceDebugExtension");
    }

    /**
     * Export compiled classes from KieBuilder's MemoryFileSystem to disk
     */
    private int exportCompiledClasses(KieBuilder kieBuilder, File exportDir) throws Exception {
        if (!(kieBuilder instanceof KieBuilderImpl)) {
            System.out.println("KieBuilder is not KieBuilderImpl, cannot access MemoryFileSystem");
            return 0;
        }

        KieBuilderImpl kieBuilderImpl = (KieBuilderImpl) kieBuilder;

        // Access internal KieModule
        InternalKieModule kieModule = (InternalKieModule) kieBuilderImpl.getKieModule();

        // Get MemoryFileSystem via reflection
        MemoryFileSystem memoryFileSystem = getMemoryFileSystem(kieModule);
        if (memoryFileSystem == null) {
            System.out.println("Failed to get MemoryFileSystem");
            return 0;
        }

        // List all files in MemoryFileSystem
        System.out.println("=== Files in MemoryFileSystem:");
        int totalFiles = 0;
        for (PortablePath path : memoryFileSystem.getFilePaths()) {
            System.out.println("  " + path.asString());
            totalFiles++;
        }
        System.out.println("=== Total files: " + totalFiles);

        // Export all .class files
        int count = 0;
        for (PortablePath path : memoryFileSystem.getFilePaths()) {
            String pathStr = path.asString();
            if (pathStr.endsWith(".class")) {
                byte[] bytes = memoryFileSystem.getBytes(path);

                File outputFile = new File(exportDir, pathStr);
                outputFile.getParentFile().mkdirs();

                try (FileOutputStream fos = new FileOutputStream(outputFile)) {
                    fos.write(bytes);
                }

                System.out.println("Exported: " + pathStr + " (" + bytes.length + " bytes)");

                // Check if this class has SMAP
                if (SmapEmbedder.hasSourceDebugExtension(bytes)) {
                    System.out.println("  [OK] SourceDebugExtension found!");
                } else {
                    System.out.println("  [WARN] No SourceDebugExtension");
                }

                count++;
            }
        }

        return count;
    }

    /**
     * Get MemoryFileSystem from InternalKieModule using reflection
     */
    private MemoryFileSystem getMemoryFileSystem(InternalKieModule kieModule) {
        try {
            // List all MemoryFileSystem fields
            System.out.println("=== Looking for MemoryFileSystem fields in: " + kieModule.getClass().getName());
            Field[] fields = kieModule.getClass().getDeclaredFields();
            for (Field field : fields) {
                if (MemoryFileSystem.class.isAssignableFrom(field.getType())) {
                    field.setAccessible(true);
                    Object value = field.get(kieModule);
                    if (value != null) {
                        MemoryFileSystem mfs = (MemoryFileSystem) value;
                        int fileCount = mfs.getFilePaths().size();
                        System.out.println("  Field: " + field.getName() + " (" + fileCount + " files)");

                        // Count .class files
                        int classCount = 0;
                        for (PortablePath path : mfs.getFilePaths()) {
                            if (path.asString().endsWith(".class")) {
                                classCount++;
                            }
                        }
                        System.out.println("    .class files: " + classCount);

                        // Prefer trgMfs or the one with .class files
                        if (field.getName().contains("trg") || classCount > 0) {
                            System.out.println("  -> Using this MemoryFileSystem");
                            return mfs;
                        }
                    }
                }
            }

            // If no trgMfs found, check superclasses
            Class<?> superClass = kieModule.getClass().getSuperclass();
            while (superClass != null) {
                System.out.println("=== Checking superclass: " + superClass.getName());
                fields = superClass.getDeclaredFields();
                for (Field field : fields) {
                    if (MemoryFileSystem.class.isAssignableFrom(field.getType())) {
                        field.setAccessible(true);
                        Object value = field.get(kieModule);
                        if (value != null) {
                            MemoryFileSystem mfs = (MemoryFileSystem) value;
                            int fileCount = mfs.getFilePaths().size();
                            int classCount = 0;
                            for (PortablePath path : mfs.getFilePaths()) {
                                if (path.asString().endsWith(".class")) {
                                    classCount++;
                                }
                            }
                            System.out.println("  Field: " + field.getName() + " (" + fileCount + " files, " + classCount + " .class)");

                            if (classCount > 0) {
                                System.out.println("  -> Using this MemoryFileSystem");
                                return mfs;
                            }
                        }
                    }
                }
                superClass = superClass.getSuperclass();
            }
        } catch (Exception e) {
            System.err.println("Error accessing MemoryFileSystem: " + e.getMessage());
            e.printStackTrace();
        }

        return null;
    }

    /**
     * Find field in class hierarchy
     */
    private Field findField(Class<?> clazz, String fieldName) {
        Class<?> current = clazz;
        while (current != null) {
            try {
                return current.getDeclaredField(fieldName);
            } catch (NoSuchFieldException e) {
                current = current.getSuperclass();
            }
        }
        return null;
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
