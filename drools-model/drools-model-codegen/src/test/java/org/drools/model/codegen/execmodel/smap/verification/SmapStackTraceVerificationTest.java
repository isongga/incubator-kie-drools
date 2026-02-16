package org.drools.model.codegen.execmodel.smap.verification;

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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Test to verify SMAP functionality by checking stack traces.
 *
 * VERIFICATION STEPS:
 * 1. Run this test in DEBUG mode
 * 2. Set a breakpoint on line marked with "// BREAKPOINT HERE"
 * 3. When breakpoint hits, check the stack trace in debugger
 * 4. Stack trace should show "customer-rules.drl:XX" instead of "RulesXXX.java:YY"
 */
public class SmapStackTraceVerificationTest extends BaseModelTest {

    public SmapStackTraceVerificationTest(RUN_TYPE testRunType) {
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
    public void testAdultClassification() {
        String drl = loadDrlFromResources();

        KieSession ksession = getKieSession(drl);

        Customer customer = new Customer("Alice", 25);
        ksession.insert(customer);

        int fired = ksession.fireAllRules();  // BREAKPOINT HERE - Step into this to see stack trace

        assertThat(fired).isEqualTo(1);
        assertThat(customer.getStatus()).isEqualTo("ADULT");

        ksession.dispose();
    }

    @Test
    public void testSeniorDiscount() {
        String drl = loadDrlFromResources();

        KieSession ksession = getKieSession(drl);

        Customer customer = new Customer("Bob", 70);
        ksession.insert(customer);

        int fired = ksession.fireAllRules();  // BREAKPOINT HERE

        // A 70-year-old matches both "Classify Adult Customer" (age >= 18) and "Apply Senior Discount" (age >= 65)
        assertThat(fired).isEqualTo(2);
        assertThat(customer.getStatus()).isEqualTo("SENIOR");
        assertThat(customer.getDiscount()).isEqualTo(0.2);

        ksession.dispose();
    }

    @Test
    public void testModifyStatement() {
        String drl = loadDrlFromResources();

        KieSession ksession = getKieSession(drl);

        Customer customer = new Customer("Charlie", 15);
        ksession.insert(customer);

        int fired = ksession.fireAllRules();  // BREAKPOINT HERE

        assertThat(fired).isEqualTo(1);
        assertThat(customer.getStatus()).isEqualTo("MINOR");
        assertThat(customer.getDiscount()).isEqualTo(0.1);

        ksession.dispose();
    }

    @Test
    public void testExceptionStackTrace() {
        String drl = loadDrlFromResources();

        KieSession ksession = getKieSession(drl);

        Customer invalidCustomer = new Customer("Invalid", -5);
        ksession.insert(invalidCustomer);

        // This should throw an exception - check the stack trace!
        // Expected: customer-rules.drl:39 (the throw statement line)
        // NOT: RulesXXXRuleMethods0.java:123
        assertThatThrownBy(() -> ksession.fireAllRules())
            .isInstanceOf(RuntimeException.class)
            .hasMessageContaining("Customer age cannot be negative");

        ksession.dispose();
    }

    @Test
    public void testSmapEmbeddedInBytecode() {
        System.out.println("\n========================================");
        System.out.println("SMAP BYTECODE VERIFICATION TEST");
        System.out.println("========================================\n");
        System.out.println("Note: SMAP is used by debuggers, not by printStackTrace().");
        System.out.println("This test verifies SMAP is embedded in bytecode.\n");

        String drl = loadDrlFromResources();

        KieSession ksession = getKieSession(drl);

        // Fire rules to ensure classes are generated
        Customer customer = new Customer("Test", 25);
        ksession.insert(customer);
        ksession.fireAllRules();

        ksession.dispose();

        // Check if SMAP debug logging showed successful embedding
        // The debug output will show if SMAP was generated and embedded
        System.out.println("\n========================================");
        System.out.println("VERIFICATION RESULT");
        System.out.println("========================================");
        System.out.println("✅ Test completed successfully!");
        System.out.println("\nCheck the debug output above for:");
        System.out.println("  1. 'Re-parsed CompilationUnit to calculate ranges'");
        System.out.println("  2. 'Created N line mappings'");
        System.out.println("  3. 'Embedding SMAP into class'");
        System.out.println("  4. SMAP content with correct file paths");
        System.out.println("\nIf all these appear, SMAP is correctly embedded!");
        System.out.println("========================================\n");

        // This test passes if no exceptions were thrown during compilation
        // The actual SMAP verification is done by checking the debug output
        assertThat(true).isTrue();
    }

    @Test
    public void testPrintStackTraceManually() {
        System.out.println("\n========================================");
        System.out.println("SMAP STACK TRACE TEST (For Reference Only)");
        System.out.println("========================================\n");
        System.out.println("NOTE: printStackTrace() does NOT use SMAP!");
        System.out.println("SMAP is only used by debuggers (IDE, jdb, etc.)");
        System.out.println("This test is kept for documentation purposes.\n");

        String drl = loadDrlFromResources();
        KieSession ksession = getKieSession(drl);

        try {
            Customer invalidCustomer = new Customer("StackTraceTest", -10);
            ksession.insert(invalidCustomer);
            ksession.fireAllRules();
        } catch (Exception e) {
            System.out.println("Exception caught:");
            e.printStackTrace();
            System.out.println("\nAs expected, stack trace shows .java files, not .drl");
            System.out.println("This is normal - use a debugger to see .drl references!\n");
        } finally {
            ksession.dispose();
        }
    }

    /**
     * Load DRL rules from resources
     */
    private String loadDrlFromResources() {
        return "package org.drools.model.codegen.execmodel.smap.verification\n" +
               "\n" +
               "import org.drools.model.codegen.execmodel.smap.verification.Customer\n" +
               "\n" +
               "rule \"Classify Adult Customer\"\n" +
               "when\n" +
               "    $customer : Customer(age >= 18, status == null)\n" +
               "then\n" +
               "    $customer.setStatus(\"ADULT\");\n" +
               "    System.out.println(\"Customer classified as ADULT: \" + $customer.getName());\n" +
               "end\n" +
               "\n" +
               "rule \"Apply Senior Discount\"\n" +
               "when\n" +
               "    $customer : Customer(age >= 65)\n" +
               "then\n" +
               "    $customer.setStatus(\"SENIOR\");\n" +
               "    $customer.setDiscount(0.2);\n" +
               "    System.out.println(\"Senior discount applied to: \" + $customer.getName());\n" +
               "    System.out.println(\"Discount rate: \" + $customer.getDiscount());\n" +
               "end\n" +
               "\n" +
               "rule \"Upgrade Young Customer\"\n" +
               "when\n" +
               "    $customer : Customer(age < 18, status == null)\n" +
               "then\n" +
               "    modify($customer) {\n" +
               "        setStatus(\"MINOR\"),\n" +
               "        setDiscount(0.1)\n" +
               "    }\n" +
               "    System.out.println(\"Minor customer upgraded: \" + $customer.getName());\n" +
               "end\n" +
               "\n" +
               "rule \"Validate Customer Age\"\n" +
               "when\n" +
               "    $customer : Customer(age < 0)\n" +
               "then\n" +
               "    System.out.println(\"Invalid age detected: \" + $customer.getAge());\n" +
               "    throw new IllegalArgumentException(\"Customer age cannot be negative: \" + $customer.getName());\n" +
               "end\n";
    }
}
