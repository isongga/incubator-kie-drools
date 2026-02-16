package org.drools.model.codegen.execmodel.debug;

import java.io.IOException;
import java.net.URL;
import java.util.Enumeration;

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

public class SmapSimpleTest extends BaseModelTest {

    public SmapSimpleTest(RUN_TYPE testRunType) {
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
    public void testListGeneratedClasses() throws Exception {
        String drl =
                "package org.drools.test.smap\n" +
                "import org.drools.model.codegen.execmodel.debug.Customer\n" +
                "\n" +
                "rule \"Test SMAP Rule\"\n" +
                "when\n" +
                "    $customer : Customer(age > 18)\n" +
                "then\n" +
                "    $customer.setStatus(\"ADULT\");\n" +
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

        // Run the rule
        Customer customer = new Customer(20);
        kSession.insert(customer);
        int rulesFired = kSession.fireAllRules();
        assertThat(rulesFired).isEqualTo(1);

        // List all classes in the package
        System.out.println("=== Listing all classes in org.drools.test.smap ===");
        ClassLoader classLoader = kContainer.getClassLoader();

        // Try to find all classes
        try {
            Enumeration<URL> resources = classLoader.getResources("org/drools/test/smap");
            while (resources.hasMoreElements()) {
                URL url = resources.nextElement();
                System.out.println("Resource URL: " + url);
            }
        } catch (IOException e) {
            e.printStackTrace();
        }

        // Try common patterns
        String[] patterns = {
            "org.drools.test.smap.Rules",
            "org.drools.test.smap.RulesORGDROOLSTESTSMAP",
            "org.drools.test.smap.P52",
            "org.drools.test.smap.Rules52",
            "org.drools.test.smap.RulesORGDROOLSTESTSMAPRuleMethods0"
        };

        for (String className : patterns) {
            try {
                Class<?> cls = classLoader.loadClass(className);
                System.out.println("Found class: " + cls.getName());
            } catch (ClassNotFoundException e) {
                // Not found, continue
            }
        }

        kSession.dispose();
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
