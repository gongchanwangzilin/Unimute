package net.minecraftforge.event;

import com.mojang.brigadier.ParseResults;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;
import net.minecraft.class_2168;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 CommandEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Cancelable
public class CommandEvent extends Event
{
    private ParseResults<class_2168> parse;
    private Throwable exception;

    public CommandEvent(ParseResults<class_2168> parse)
    {
        this.parse = parse;
    }

    public ParseResults<class_2168> getParseResults()
    {
        return this.parse;
    }

    public void setParseResults(ParseResults<class_2168> parse)
    {
        this.parse = parse;
    }

    public Throwable getException()
    {
        return this.exception;
    }

    public void setException(Throwable exception)
    {
        this.exception = exception;
    }
}
