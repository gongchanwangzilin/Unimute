package net.minecraftforge.event;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Set;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 RegisterGameTestsEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class RegisterGameTestsEvent extends Event implements IModBusEvent
{
    private final Set<Method> gameTestMethods;

    public RegisterGameTestsEvent(Set<Method> gameTestMethods)
    {
        this.gameTestMethods = gameTestMethods;
    }

    public void register(Class<?> testClass)
    {
        Arrays.stream(testClass.getDeclaredMethods()).forEach(this::register);
    }

    public void register(Method testMethod)
    {
        this.gameTestMethods.add(testMethod);
    }
}
