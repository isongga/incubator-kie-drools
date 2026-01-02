PredicateInformation 就是用 于存储规则 when 条件（LHS 约束）的信息。

PredicateInformation 详解

原始用途

从类的注释（第27-28行）可以看出：

/**
* Used to generate a better error message when constraints fail              
  */

主要功能：当约束条件失败时，生成有意义的错误提示。

示例场景

假设有这样一条规则：

rule "Adult Check"
when
$person: Person(age > 18)    // ← 这就是一个 Predicate（约束）
then
// ...
end

当 age > 18 这个约束失败时，Drools 需 要告诉用户：
- 哪个约束失败了："age > 18"
- 在哪个规则里："Adult Check"
- 在哪个文件里："person.drl"

这些信息都存储在 PredicateInformation 中：

PredicateInformation predInfo = new PredicateInformation(
"age > 18",         // stringConstraint                                   
"Adult Check",      // ruleName
"person.drl"        // ruleFileName                                       
);

我的修改：添加行号支持

看第 38-76 行，我添加了 JSR-45 调试支 持：

// JSR-45 debugging support: LHS constraint line number                       
private int drlLineNumber = -1;

// 新增构造函数
public PredicateInformation(String stringConstraint, String ruleName,         
String ruleFileName, int drlLineNumber) {         
this(stringConstraint, ruleName, ruleFileName);
this.drlLineNumber = drlLineNumber;  // ← 存储约束所在的行号
}

// Getter/Setter
public int getDrlLineNumber() {
return drlLineNumber;
}

public void setDrlLineNumber(int drlLineNumber) {                             
this.drlLineNumber = drlLineNumber;
}

为什么需要行号？

调试时，当用户在 when 条件上设置断点：

rule "Adult Check"
when
$person: Person(age > 18)    // ← 用户在这一行设置断点（比如第5行）
then
// ...
end

生成的 SMAP 需要知道：
- age > 18 这个约束对应 DRL 第 5 行
- 才能正确映射到生成的 Java 代码

LHS vs RHS：两种不同的存储机制

LHS（when 条件）

- 使用：PredicateInformation
- 粒度：每个约束一个对象
- 示例：
  when
  $person: Person(age > 18)      // ← PredicateInformation 1
  $order: Order(status == "OK")  // ← PredicateInformation 2

RHS（then 动作）

- 使用：RHSLineInfo（我新增的类）
- 粒度：每个规则一个对象（存储整个 RHS 块的行号范围）
- 示例：
  then                               // ← RHSLineInfo.rhsStartLine
  System.out.println("Hello");
  $order.setStatus("DONE");
  end                                // ← RHSLineInfo.rhsEndLine

为什么分开存储？

原因 1：数据结构不同
- LHS 约束可以跨行、嵌套、共享（多个规则用同一个约束）
- RHS 是线性的语句序列，属于单一规则

原因 2：生成时机不同
- LHS 约束在 Canonical Model 阶段就需 要优化和共享
- RHS 代码在 Code Generation 阶段才展 开

原因 3：映射复杂度不同
- LHS 约束通常 1:1 映射（一个约束 → 一个 Predicate 方法）
- RHS 语句经常 1:N 映射（一个 modify → 多个 setter + update）

Review 时的关注点

Review PredicateInformation.java 时， 您只需要检查：

1. ✅ 字段添加是否合理（第39行）
   private int drlLineNumber = -1;  // -1 表示未设置
2. ✅ 构造函数重载是否正确（第53-56行）
   public PredicateInformation(String stringConstraint, String ruleName,         
   String ruleFileName, int drlLineNumber) {         
   this(stringConstraint, ruleName, ruleFileName);
   this.drlLineNumber = drlLineNumber;
   }
3. ✅ Getter/Setter 是否完整（第66-76行）
4. ✅ Javadoc 注释是否清晰（第63-65行）

这是整个改动中最简单的一个文件，只是扩展了一个字段，用于未来的 LHS 调试支持。

  ---
总结：
- ✅ PredicateInformation = when 条件的约束信息
- ✅ RHSLineInfo = then 动作的行号信息
- ✅ 两者配合，实现完整的规则调试支持