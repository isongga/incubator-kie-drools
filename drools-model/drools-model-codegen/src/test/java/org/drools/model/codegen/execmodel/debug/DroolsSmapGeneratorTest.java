package org.drools.model.codegen.execmodel.debug;

import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class DroolsSmapGeneratorTest {

    @Test
    public void testBasicSmapGeneration() {
        DroolsSmapGenerator generator = new DroolsSmapGenerator("TestRules.java");

        // Register a DRL file
        int fileId = generator.addInputFile("test.drl", "src/main/resources/test.drl");
        assertThat(fileId).isEqualTo(1);

        // Add line mappings
        generator.addLineMapping(10, 50, fileId);  // DRL line 10 -> Java line 50
        generator.addLineMapping(11, 51, fileId);  // DRL line 11 -> Java line 51
        generator.addLineMapping(12, 52, fileId);  // DRL line 12 -> Java line 52

        // Generate SMAP
        String smap = generator.generate();

        System.out.println("Generated SMAP:");
        System.out.println(smap);

        // Verify SMAP structure
        assertThat(smap).isNotNull();
        assertThat(smap).startsWith("SMAP");
        assertThat(smap).contains("TestRules.java");
        assertThat(smap).contains("DRL");
        assertThat(smap).contains("test.drl");
        assertThat(smap).contains("src/main/resources/test.drl");
        assertThat(smap).contains("10:50");
        assertThat(smap).contains("11:51");
        assertThat(smap).contains("12:52");
        assertThat(smap).endsWith("*E\n");
    }

    @Test
    public void testRangeMapping() {
        DroolsSmapGenerator generator = new DroolsSmapGenerator("Rules.java");

        int fileId = generator.addInputFile("order.drl", "src/main/resources/order.drl");

        // Add range mapping: DRL lines 10-12 -> Java lines 100-102
        generator.addRangeMapping(10, 100, 3, fileId);

        String smap = generator.generate();

        System.out.println("SMAP with range mapping:");
        System.out.println(smap);

        assertThat(smap).contains("10,3:100");  // 3 lines starting from DRL 10 -> Java 100
    }

    @Test
    public void testMultiFileMapping() {
        DroolsSmapGenerator generator = new DroolsSmapGenerator("AllRules.java");

        int file1 = generator.addInputFile("rule1.drl", "src/main/resources/rule1.drl");
        int file2 = generator.addInputFile("rule2.drl", "src/main/resources/rule2.drl");

        generator.addLineMapping(5, 20, file1);
        generator.addLineMapping(10, 30, file2);

        String smap = generator.generate();

        System.out.println("Multi-file SMAP:");
        System.out.println(smap);

        assertThat(smap).contains("rule1.drl");
        assertThat(smap).contains("rule2.drl");
        // Default file doesn't need explicit #N reference, non-default files use #N
        assertThat(smap).contains("#" + file2);  // Second file uses #2
    }

    @Test
    public void testSmapFormat() {
        DroolsSmapGenerator generator = new DroolsSmapGenerator("MyRules.java");
        int fileId = generator.addInputFile("customer.drl", "src/main/resources/customer.drl");

        generator.addLineMapping(6, 45, fileId);   // rule line
        generator.addLineMapping(7, 46, fileId);   // then clause
        generator.addLineMapping(8, 47, fileId);   // first statement
        generator.addLineMapping(9, 48, fileId);   // second statement

        String smap = generator.generate();

        System.out.println("Complete SMAP format:");
        System.out.println(smap);
        System.out.println("===");

        // Verify JSR-45 compliance
        String[] lines = smap.split("\n");
        assertThat(lines[0]).isEqualTo("SMAP");
        assertThat(lines[1]).isEqualTo("MyRules.java");
        assertThat(lines[2]).isEqualTo("DRL");
        assertThat(smap).contains("*S DRL");
        assertThat(smap).contains("*F");
        assertThat(smap).contains("*L");
        assertThat(smap).endsWith("*E\n");
    }
}
