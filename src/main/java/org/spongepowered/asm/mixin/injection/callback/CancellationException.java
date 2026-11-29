package org.spongepowered.asm.mixin.injection.callback;

/**
 * 在不可取消的注入回调上调用 {@code cancel()} 时抛出的异常。
 *
 * <p>上游把它定义成 {@link IllegalStateException} 的子类，这里照做——**继承关系必须一致**：
 * 模组可能 catch 父类 {@code IllegalStateException}，也可能 catch 这个具体类型；
 * 换成兄弟分支（直接抛 {@code IllegalStateException}）会让前一种 catch 抓不到，模组行为因此改变。
 */
public class CancellationException extends IllegalStateException {

    private static final long serialVersionUID = 1L;

    public CancellationException(String message) {
        super(message);
    }
}
