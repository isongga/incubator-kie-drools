语句级Debug功能验证方案

目标:
提供最简单、最直接的方法验证DRL语句级调试功能是否工作

 ---
验证策略：增量验证

分阶段验证，每个Phase完成后立即测试，避免问题累积。

 ---
Phase 1+2 验证：规则级SMAP（最简单）

1. 创建最小测试用例

测试DRL文件: src/test/resources/debug-test.drl
package com.example.debug

rule "Simple Test Rule"
when
$customer : Customer(age > 18)
then
$customer.setStatus("ADULT");
System.out.println("Rule fired");
end

测试Java类:
src/test/java/com/example/debug/Customer.java
public class Customer {
private int age;
private String status;

     public int getAge() { return age; }
     public void setAge(int age) { this.age = age; }
     public String getStatus() { return status; }
     public void setStatus(String status) { this.status
= status; }
}

2. 编译并检查SMAP

# 编译规则
mvn clean compile -pl
drools-model/drools-model-codegen

# 找到生成的类文件
find target/generated-sources -name
"*RuleMethods*.java"

# 检查字节码中的SMAP
javap -v target/classes/com/example/debug/RulesXXXRule
Methods0.class | grep -A 30 SourceDebugExtension

期望输出:
SourceDebugExtension:
SMAP
RulesXXXRuleMethods0.java
DRL
*S DRL
*F
+ 0 debug-test.drl
  src/test/resources/debug-test.drl
  *L
  6:50    # DRL line 6 (then开始) -> Java line 50
  *E

3. IDE断点测试（最直接验证）

步骤A: 编写测试运行器

// src/test/java/com/example/debug/DebugTest.java
public class DebugTest {
@Test
public void testDebug() {
KieServices ks = KieServices.Factory.get();
KieContainer kc =
ks.getKieClasspathContainer();
KieSession session = kc.newKieSession();

         Customer customer = new Customer();
         customer.setAge(20);

         session.insert(customer);
         session.fireAllRules();  // 在这里设置断点
         session.dispose();
     }
}

步骤B: IntelliJ IDEA设置

1. 打开 debug-test.drl 文件
2. 在第7行（$customer.setStatus("ADULT");）设置断点
3. 右键点击 DebugTest.java → Debug 'testDebug()'
4. 验证点：
- ✅ 断点应该在DRL文件中触发（不是生成的Java文件）
- ✅ 调试器显示当前行为DRL源码
- ✅ 变量查看器能看到 $customer 变量

 ---
Phase 3 验证：语句级精确映射

1. 增强测试DRL

rule "Multi Statement Test"
when
$customer : Customer(age > 18)
then
$customer.setAge(19);           // Line 6
$customer.setStatus("ADULT");    // Line 7
System.out.println("Status: " +
$customer.getStatus());  // Line 8
end

2. 验证SMAP精确度

javap -v target/classes/.../RuleMethods0.class | grep
-A 30 SourceDebugExtension

期望输出 (语句级映射):
*L
6:52    # $customer.setAge(19)
7:53    # $customer.setStatus("ADULT")
8:54    # System.out.println(...)
*E

3. 单步调试验证

在IDE中：
1. 在第6、7、8行分别设置断点
2. 运行调试
3. 验证点：
- ✅ F8单步执行时，逐行高亮DRL代码（不是跳到Java）
- ✅ 每个断点都能精确触发
- ✅ 框架代码（如drools.update()）不会暂停

 ---
Phase 4 验证：Modify语句SMAP

1. Modify测试用例

rule "Modify Test"
when
$customer : Customer(age < 18)
then
modify($customer) {           // Line 6 -
不应触发断点
setAge(18),               // Line 7 - 应该触发
setStatus("ADULT")        // Line 8 - 应该触发
}                             // Line 9 -
不应触发断点
end

2. 验证SMAP

期望输出:
*L
7:55    # setAge(18)
8:56    # setStatus("ADULT")
*E
# 注意：Line 6和9不应该出现在映射中

3. 断点行为验证

- ✅ 在Line 7设置断点 → 触发
- ✅ 在Line 8设置断点 → 触发
- ❌ 在Line 6设置断点 → 不应触发（框架代码）
- ❌ 在Line 9设置断点 → 不应触发（框架代码）

 ---
最简单的快速验证脚本

一键验证脚本

#!/bin/bash
# verify-debug.sh

echo "=== Phase 1: Compile ==="
mvn clean compile -pl
drools-model/drools-model-codegen -q

echo "=== Phase 2: Check SMAP ==="
CLASS_FILE=$(find target/classes -name
"*RuleMethods0.class" | head -1)
if [ -z "$CLASS_FILE" ]; then
echo "❌ No RuleMethods class found"
exit 1
fi

echo "Checking: $CLASS_FILE"
javap -v "$CLASS_FILE" | grep -A 20
SourceDebugExtension > /tmp/smap_output.txt

if grep -q "SMAP" /tmp/smap_output.txt; then
echo "✅ SMAP found in bytecode"
cat /tmp/smap_output.txt
else
echo "❌ No SMAP in bytecode"
exit 1
fi

echo "=== Phase 3: Run Test ==="
mvn test -Dtest=DebugTest -q

echo "✅ Basic verification complete"
echo "Next: Test breakpoint in IDE manually"

 ---
故障排查清单

SMAP未生成

- 检查配置：-Ddrools.debug.enableSmap=true 是否生效
- 查看日志：PackageModelWriter.generateSmapForRules()
  是否被调用
- 验证ASM依赖：pom.xml 中是否添加了 org.ow2.asm:asm

IDE断点不触发

- 确认IDE支持JSR-45（IntelliJ IDEA 2020+）
- 检查 .drl 文件是否在classpath中
- 验证DRL源码路径与SMAP中的路径一致
- 尝试使用 -g 编译选项增强调试信息

断点位置不准确

- 检查SMAP行号映射是否正确（DRL line vs Java line）
- 验证 RuleDescr.getConsequenceLine() 返回值
- 使用JavaParser Range API确认生成代码的行号

 ---
推荐验证顺序

第一天:
1. 编译验证 - 确认SMAP生成
2. javap验证 - 确认SMAP嵌入字节码

第二天:
3. IDE断点验证 - 简单规则
4. 单步执行验证 - 多语句规则

第三天:
5. Modify语句验证
6. 多文件DRL验证

预计验证时间: 2-3天（每个Phase独立验证）

 ---
成功标志

最小成功标准（Phase 2完成）

- ✅ javap -v 能看到完整SMAP格式
- ✅ IDE能在DRL文件设置断点
- ✅ 断点触发时显示DRL源码而非Java代码

完整成功标准（Phase 3+4完成）

- ✅ 单步执行逐行高亮DRL代码
- ✅ Modify语句的setter能独立断点
- ✅ 框架代码不会意外触发断点

 ---
参考命令

# 查看生成的Java源码
find target/generated-sources -name "*.java" -exec cat
{} \;

# 查看所有class文件的SMAP
find target/classes -name "*.class" -exec sh -c 'echo
"=== {} ===" && javap -v {} | grep -A 20
SourceDebugExtension' \;

# 禁用SMAP对比测试
mvn clean compile -Ddrools.debug.enableSmap=false
mvn clean compile -Ddrools.debug.enableSmap=true
diff -u <(javap -v target1/...) <(javap -v
target2/...)

🎯 最简单的3步验证法：

1. 编译检查（30秒）
   mvn clean compile -pl drools-model/drools-model-codegen
   javap -v target/classes/.../RuleMethods0.class | grep -A 20 SourceDebugExtension
   看到SMAP格式输出 = Phase 1+2成功 ✅

2. IDE断点测试（5分钟）
- 在.drl文件的then部分设置断点
- Debug运行测试
- 断点应在DRL文件触发，而不是Java代码

3. 单步执行（2分钟）
- 按F8单步执行
- 应逐行高亮DRL代码，不跳到框架代码

📋 完整计划包含：

- ✅ 最小测试用例代码（Customer类 + DRL）
- ✅ 一键验证脚本（verify-debug.sh）
- ✅ Phase 2/3/4 分阶段验证要点
- ✅ 故障排查清单
- ✅ 成功标准定义

预计验证时间：2-3天（每个Phase独立验证）