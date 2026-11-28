package dev.unimute.inject;

import java.util.Set;

/**
 * {@code @ModifyVariable}：改写目标方法里的一个局部变量。
 *
 * <p><b>部分支持</b>，边界写在这里：v1 只解释 {@code method} 与 {@code at}，支持的 at 种类是
 * {@code HEAD / STORE / LOAD / RETURN}。{@code index}（局部变量槽位）、{@code name}（调试名）、
 * {@code ordinal}（同类型局部变量的第几个）、{@code print}、{@code argsOnly} 都会改变"改的是哪个变量"，
 * 计划里没有对应字段，因此一律拒绝为 {@link InjectionRejectionCode#ELEMENT_UNSUPPORTED}，
 * 而不是选一个默认槽位继续跑。
 */
final class ModifyVariableParser extends SelectorParser {

    private static final String DESCRIPTOR = "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;";

    ModifyVariableParser() {
        super(
                DESCRIPTOR,
                InjectionKind.MODIFY_VARIABLE,
                Set.of("method", "at"),
                Set.of(AtKind.HEAD, AtKind.STORE, AtKind.LOAD, AtKind.RETURN));
    }
}
