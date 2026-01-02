核心实现位置（第241-265行）

这段代码在 processRule 方法中，负责从 DRL 的 AST（抽象语法树）中提取行号信息：

// JSR-45 调试支持：提取并注册 RHS 行 信息                                    
int consequenceLine = ruleDescr.getConsequenceLine();  // 获取 "then" 关键字所在行                                    
int ruleEndLine = ruleDescr.getEndLine();              // 获取 "end" 关键字所 在行                                    
org.kie.api.io.Resource resource = ruleDescr.getResource();  // 获取 DRL 文件 信息

if (resource != null && consequenceLine > 0) {
String drlFilePath = resource.getSourcePath();
if (drlFilePath != null) {
// 从完整路径中提取文件名（处 理 / 和 \ 两种分隔符）                  
String drlFileName = drlFilePath.substring(
Math.max(drlFilePath.lastIndexOf('/'), drlFilePath.lastIndexOf('\\')) + 1                                 
);

          // 创建并注册 RHS 行信息
          RHSLineInfo lineInfo = new RHSLineInfo(
              ruleDescr.getName(),   // 规则名                                  
              drlFileName,           // 文件名（如 "order.drl"）                
              drlFilePath,           // 完整路径                                
              consequenceLine,       // "then" 行号                             
              ruleEndLine           // "end" 行号                               
          );
          packageModel.registerRHSLineInfo(ruleMethodName, lineInfo);
      }
}

审查结果

✅ 正确的地方

1. 时机正确：代码放在第239行，在LHS处 理之后（第234行），在生成Java方法之前（ 第267行），时机恰当
2. Key生成正确：使用 ruleMethodName = "rule_" + toId(ruleDescr.getName()) 作为注册key，这和后面PackageModelWriter取数 据时用的key是一致的
3. API使用正确：
   - getConsequenceLine() 确实返回 "then" 关键字所在的行号
   - getEndLine() 返回 "end" 关键字所在的行号
4. 语义正确：我查看了解析器代码，确认 getConsequenceLine() 确实是在解析到 "then" 关键字时设置的，不是第一条语句的行号

⚠️ 可以改进的地方

1. 文件名提取方式不够优雅（第250-252行）

当前代码：
String drlFileName = drlFilePath.substring(
Math.max(drlFilePath.lastIndexOf('/'), drlFilePath.lastIndexOf('\\')) + 1
);

问题：手动处理路径分隔符，代码不够清晰

建议改为：
String drlFileName = java.nio.file.Paths.get(drlFilePath).getFileName().toString();

这样更简洁，也不用考虑 / 和 \ 的问题。

2. 缺少行号范围验证

当前代码没有检查 consequenceLine 和 ruleEndLine 的合法性。理论上应该满足：    
consequenceLine ≤ ruleEndLine

建议添加：
if (consequenceLine > ruleEndLine) {
// 记录警告：行号范围不合法
logger.warn("Invalid line range for rule {}: then={}, end={}",            
ruleDescr.getName(), consequenceLine, ruleEndLine);
continue; // 跳过SMAP注册
}

3. 失败时没有日志

当前代码在以下情况会静默失败（不生成SMAP）：
- resource == null（没有文件信息）
- consequenceLine <= 0（没有行号）

建议添加调试日志：
if (resource == null) {
logger.debug("Rule {} has no resource info, SMAP disabled", ruleDescr.getName());
} else if (consequenceLine <= 0) {
logger.debug("Rule {} has no consequence line, SMAP disabled", ruleDescr.getName());
}

4. 缺少 ruleEndLine 的验证

当前只检查了 consequenceLine > 0，但没有检查 ruleEndLine > 0

建议：
if (resource != null && consequenceLine > 0 && ruleEndLine > 0) {
// ... 现有代码
}

总体评价

✅ 核心功能正确：代码能够正确提取DRL行 号并注册到PackageModel

⚠️ 小问题：上述4个改进点都是可选的优化，不影响核心功能

数据流程验证

我验证了整个数据流：

RuleDescr（解析器生成）
↓ getConsequenceLine() → "then" 行号
↓ getEndLine() → "end" 行号
↓ getResource().getSourcePath() → DRL文件路径
RHSLineInfo对象
↓ packageModel.registerRHSLineInfo(ruleMethodName, lineInfo)
PackageModel.rhsLineInfoMap（存储）
↓ （后续在 PackageModelWriter 中使用）
生成SMAP

✅ 流程正确：注册时的key（ruleMethodName）和PackageModelWriter.java第166行取数 据时的key（methodName）是一致的。

  ---
你想继续review下一个文件吗？按照编译流程，下一步应该review JavaParserCompiler （负责实际的Java代码编译和SMAP嵌入）。
