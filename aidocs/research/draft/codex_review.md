Medium: 字符串扫描 pretty-print 源码
取行号（方案 2.4）在动态加载场景风险更
高——不同 JVM/配置下 pretty printer 格
式或方法签名变化会导致行号错配。建议改
为：对生成源码再用 JavaParser 解析一次
拿 MethodDeclaration.getBegin().line，
或直接从编译后 .class 用 ASM 读取
LineNumberTable 回填。
- Medium: 反向索引用
  IdentityHashMap<MethodDeclaration,
  Integer> 假设同一实例贯穿。动态加
  载/并行编译中若有 clone/重建 AST，
  reverseIndex.get(ruleMethod) 可能
  null，导致映射缺失或 NPE。至少加 null
  保护，或基于规则名+序号的匹配，而非实
  例身份。
- Medium: 表达式级映射需要覆盖所
  有 CreatedClass 构造点（RHS/LHS/
  accumulate/helper lambda）。动态加载时
  这些代码路径可能依数据驱动触发，遗漏就
  会出现“部分规则无法跳行”的隐性缺口。需
  要枚举所有 new CreatedClass 调用并统一
  传入 exprId，或在生成后校验完整性。
- Low: ruleDescr.getResource() 可能
  为空（字符串规则/远端源）；当前写
  <unknown> 会让动态规则无法反查源。应
  强制传入可追踪的 sourceId（如上传时的
  URI 或内存标识），避免命中规则却不能
  回跳。
- 并发/动态生命周期：规则动态加载/卸载
  时，映射需要与 KieContainer/KieBase 生
  命周期绑定并支持更新/清理，否则 JDI 或
  插件可能持有过期 mapping。建议在规则加
  载完成后即时导出/缓存 mapping，并在卸
  载或重载时同步移除。