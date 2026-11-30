package net.minecraftforge.event.entity.player;

import com.google.common.base.Preconditions;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event.Result;
import net.minecraftforge.fml.LogicalSide;
import net.minecraft.class_1268;
import net.minecraft.class_1269;
import net.minecraft.class_1297;
import net.minecraft.class_1657;
import net.minecraft.class_1799;
import net.minecraft.class_1937;
import net.minecraft.class_2338;
import net.minecraft.class_2350;
import net.minecraft.class_243;
import net.minecraft.class_2846;
import net.minecraft.class_3965;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 PlayerInteractEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class PlayerInteractEvent extends PlayerEvent
{
    private final class_1268 hand;
    private final class_2338 pos;
    private final class_2350 face;
    private class_1269 cancellationResult = class_1269.field_5811;

    private PlayerInteractEvent(class_1657 player, class_1268 hand, class_2338 pos, class_2350 face)
    {
        super(Preconditions.checkNotNull(player, "Null player in PlayerInteractEvent!"));
        this.hand = Preconditions.checkNotNull(hand, "Null hand in PlayerInteractEvent!");
        this.pos = Preconditions.checkNotNull(pos, "Null position in PlayerInteractEvent!");
        this.face = face;
    }

    @Cancelable
    public static class EntityInteractSpecific extends PlayerInteractEvent
    {
        private final class_243 localPos;
        private final class_1297 target;

        public EntityInteractSpecific(class_1657 player, class_1268 hand, class_1297 target, class_243 localPos)
        {
            super(player, hand, target.method_24515(), null);
            this.localPos = localPos;
            this.target = target;
        }

        public class_243 getLocalPos()
        {
            return localPos;
        }

        public class_1297 getTarget()
        {
            return target;
        }
    }

    @Cancelable
    public static class EntityInteract extends PlayerInteractEvent
    {
        private final class_1297 target;

        public EntityInteract(class_1657 player, class_1268 hand, class_1297 target)
        {
            super(player, hand, target.method_24515(), null);
            this.target = target;
        }

        public class_1297 getTarget()
        {
            return target;
        }
    }

    @Cancelable
    public static class RightClickBlock extends PlayerInteractEvent
    {
        private Result useBlock = Result.DEFAULT;
        private Result useItem = Result.DEFAULT;
        private class_3965 hitVec;

        public RightClickBlock(class_1657 player, class_1268 hand, class_2338 pos, class_3965 hitVec) {
            super(player, hand, pos, hitVec.method_17780());
            this.hitVec = hitVec;
        }

        public Result getUseBlock()
        {
            return useBlock;
        }

        public Result getUseItem()
        {
            return useItem;
        }

        public class_3965 getHitVec()
        {
            return hitVec;
        }

        public void setUseBlock(Result triggerBlock)
        {
            this.useBlock = triggerBlock;
        }

        public void setUseItem(Result triggerItem)
        {
            this.useItem = triggerItem;
        }

        @Override
        public void setCanceled(boolean canceled)
        {
            super.setCanceled(canceled);
            if (canceled)
            {
                useBlock = Result.DENY;
                useItem = Result.DENY;
            }
        }
    }

    @Cancelable
    public static class RightClickItem extends PlayerInteractEvent
    {
        public RightClickItem(class_1657 player, class_1268 hand)
        {
            super(player, hand, player.method_24515(), null);
        }
    }

    public static class RightClickEmpty extends PlayerInteractEvent
    {
        public RightClickEmpty(class_1657 player, class_1268 hand)
        {
            super(player, hand, player.method_24515(), null);
        }
    }

    @Cancelable
    public static class LeftClickBlock extends PlayerInteractEvent
    {
        private Result useBlock = Result.DEFAULT;
        private Result useItem = Result.DEFAULT;
        private final Action action;

        @Deprecated(since = "1.20.1", forRemoval = true)
        public LeftClickBlock(class_1657 player, class_2338 pos, class_2350 face)
        {
            this(player, pos, face, Action.START);
        }

        public LeftClickBlock(class_1657 player, class_2338 pos, class_2350 face, Action action)
        {
            super(player, class_1268.field_5808, pos, face);
            this.action = action;
        }

        public Result getUseBlock()
        {
            return useBlock;
        }

        public Result getUseItem()
        {
            return useItem;
        }

        public Action getAction() {
            return this.action;
        }

        public void setUseBlock(Result triggerBlock)
        {
            this.useBlock = triggerBlock;
        }

        public void setUseItem(Result triggerItem)
        {
            this.useItem = triggerItem;
        }

        @Override
        public void setCanceled(boolean canceled)
        {
            super.setCanceled(canceled);
            if (canceled)
            {
                useBlock = Result.DENY;
                useItem = Result.DENY;
            }
        }

        public static enum Action {

            START,

            STOP,

            ABORT,

            CLIENT_HOLD;

            public static Action convert(class_2846.class_2847 action) {
                return switch (action) {
                default -> START;
                case field_12968 -> START;
                case field_12973 -> STOP;
                case field_12971 -> ABORT;
                };
            }
        }
    }

    public static class LeftClickEmpty extends PlayerInteractEvent
    {
        public LeftClickEmpty(class_1657 player)
        {
            super(player, class_1268.field_5808, player.method_24515(), null);
        }
    }

    public class_1268 getHand()
    {
        return hand;
    }

    public class_1799 getItemStack()
    {
        return getEntity().method_5998(hand);
    }

    public class_2338 getPos()
    {
        return pos;
    }

    public class_2350 getFace()
    {
        return face;
    }

    public class_1937 getLevel()
    {
        return getEntity().method_37908();
    }

    public LogicalSide getSide()
    {
        return getLevel().field_9236 ? LogicalSide.CLIENT : LogicalSide.SERVER;
    }

    public class_1269 getCancellationResult()
    {
        return cancellationResult;
    }

    public void setCancellationResult(class_1269 result)
    {
        this.cancellationResult = result;
    }

}
