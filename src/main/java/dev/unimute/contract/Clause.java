package dev.unimute.contract;

import java.util.List;

/**
 * 一条契约条款。条款本身不可执行，只有 {@code enforcedBy} 指向的执行器可执行；
 * {@link ClauseCoverageTest} 负责验证这些引用都能解析成功。
 *
 * @param id         条款编号，例如 CLS-002
 * @param title      一句话标题
 * @param statement  条款正文（仅用于呈现，不作为判定依据）
 * @param enforcedBy 执行器引用：kind ∈ {TEST, RULE, SCHEMA}
 */
public record Clause(String id, String title, String statement, List<Enforcer> enforcedBy) {

    /**
     * @param kind TEST = 测试方法全限定名#方法名；RULE = 静态检查规则 ID；SCHEMA = 仓库内相对路径#JSON 指针
     * @param ref  执行器引用
     */
    public record Enforcer(String kind, String ref) {}

    public Clause {
        if (enforcedBy == null || enforcedBy.isEmpty()) {
            throw new IllegalArgumentException("契约条款必须挂接执行器，禁止纯自然语言条款: " + id);
        }
    }
}
