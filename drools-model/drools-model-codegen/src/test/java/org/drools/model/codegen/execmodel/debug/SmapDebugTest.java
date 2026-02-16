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

import org.drools.model.codegen.execmodel.BaseModelTest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.kie.api.runtime.KieSession;

import static org.assertj.core.api.Assertions.assertThat;

public class SmapDebugTest extends BaseModelTest {

    public SmapDebugTest(RUN_TYPE testRunType) {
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
    public void testSimpleRule() {
        String str =
                "package org.drools.model.codegen.execmodel.debug\n" +
                "import org.drools.model.codegen.execmodel.debug.Customer\n" +
                "\n" +
                "rule \"Simple Test Rule\"\n" +
                "when\n" +
                "    $customer : Customer(age > 18)\n" +
                "then\n" +
                "    $customer.setStatus(\"ADULT\");\n" +
                "    System.out.println(\"Rule fired for: \" + $customer);\n" +
                "end\n";

        KieSession ksession = getKieSession(str);

        Customer customer = new Customer(20);
        ksession.insert(customer);
        int rulesFired = ksession.fireAllRules();

        assertThat(rulesFired).isEqualTo(1);
        assertThat(customer.getStatus()).isEqualTo("ADULT");

        ksession.dispose();
    }

    @Test
    public void testMultiStatementRule() {
        String str =
                "package org.drools.model.codegen.execmodel.debug\n" +
                "import org.drools.model.codegen.execmodel.debug.Customer\n" +
                "\n" +
                "rule \"Multi Statement Test\"\n" +
                "when\n" +
                "    $customer : Customer(age > 18, status == null)\n" +
                "then\n" +
                "    $customer.setAge(19);\n" +
                "    $customer.setStatus(\"ADULT\");\n" +
                "    System.out.println(\"Status: \" + $customer.getStatus());\n" +
                "end\n";

        KieSession ksession = getKieSession(str);

        Customer customer = new Customer(20);
        ksession.insert(customer);
        int rulesFired = ksession.fireAllRules();

        assertThat(rulesFired).isEqualTo(1);
        assertThat(customer.getAge()).isEqualTo(19);
        assertThat(customer.getStatus()).isEqualTo("ADULT");

        ksession.dispose();
    }

    @Test
    public void testModifyStatement() {
        String str =
                "package org.drools.model.codegen.execmodel.debug\n" +
                "import org.drools.model.codegen.execmodel.debug.Customer\n" +
                "\n" +
                "rule \"Modify Test\"\n" +
                "when\n" +
                "    $customer : Customer(age < 18)\n" +
                "then\n" +
                "    modify($customer) {\n" +
                "        setAge(18),\n" +
                "        setStatus(\"ADULT\")\n" +
                "    }\n" +
                "    System.out.println(\"Modified: \" + $customer);\n" +
                "end\n";

        KieSession ksession = getKieSession(str);

        Customer customer = new Customer(16);
        ksession.insert(customer);
        int rulesFired = ksession.fireAllRules();

        assertThat(rulesFired).isEqualTo(1);
        assertThat(customer.getAge()).isEqualTo(18);
        assertThat(customer.getStatus()).isEqualTo("ADULT");

        ksession.dispose();
    }
}
