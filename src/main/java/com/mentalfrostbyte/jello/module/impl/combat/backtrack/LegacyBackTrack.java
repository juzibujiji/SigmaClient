package com.mentalfrostbyte.jello.module.impl.combat.backtrack;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.event.impl.game.network.EventGlobalReceivePacket;
import com.mentalfrostbyte.jello.event.impl.game.network.EventReceivePacket;
import com.mentalfrostbyte.jello.event.impl.game.render.EventRender3D;
import com.mentalfrostbyte.jello.event.impl.game.world.EventLoadWorld;
import com.mentalfrostbyte.jello.event.impl.player.movement.EventMovePacketAfter;
import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.data.ModuleCategory;
import com.mentalfrostbyte.jello.module.impl.combat.KillAura;
import com.mentalfrostbyte.jello.module.impl.combat.Teams;
import com.mentalfrostbyte.jello.module.settings.impl.BooleanSetting;
import com.mentalfrostbyte.jello.module.settings.impl.ColorSetting;
import com.mentalfrostbyte.jello.module.settings.impl.NumberSetting;
import com.mentalfrostbyte.jello.util.game.MinecraftUtil;
import com.mentalfrostbyte.jello.util.game.player.combat.CombatUtil;
import com.mentalfrostbyte.jello.util.game.render.RenderUtil;
import com.mentalfrostbyte.jello.util.game.world.BoundingBox;
import net.minecraft.client.entity.player.RemoteClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.network.IPacket;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.client.CChatMessagePacket;
import net.minecraft.network.play.server.*;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.vector.Vector3d;
import team.sdhq.eventBus.EventBus;
import team.sdhq.eventBus.annotations.EventTarget;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingDeque;

/**
 * 经典（原始）BackTrack 实现：取消并缓存服务端下发的位置/击退等包，
 * 在满足距离/时间条件时再回放，从而让被追踪实体停留在真实位置上以扩大打击窗口。
 * 该模式只适合在 GrimAC 使用，其它 AC 不保证。
 */
public class LegacyBackTrack extends Module {
    public final LinkedBlockingDeque<IPacket<?>> packets = new LinkedBlockingDeque<>();
    private final Map<Integer, Vector3d> realEntityPositions = new ConcurrentHashMap<>();
    /**
     * 上一 tick 的真实位置快照，仅用于 ESP 帧间插值。
     * 注意：本 fork 的 Entity.lastTickPosX 对普通实体从不逐 tick 推进（只在 forceSetPosition /
     * 首帧 / 本地玩家 PosLook 时赋值），因此不能复用原版字段，必须自行维护。
     */
    private final Map<Integer, Vector3d> prevRealEntityPositions = new ConcurrentHashMap<>();

    private Vector3d targetpos = null;

    public LegacyBackTrack() {
        super(ModuleCategory.COMBAT, "Legacy", "Cancel and replay server packets to keep the target on its real position");

        //reach
        this.registerSetting(new BooleanSetting("UseMaxReach", "Use BackTrack End Max Reach", true));
        this.registerSetting(new NumberSetting<>("MaxReach", "BackTrack End Max Reach", 6.0f, 3.0f, 8.0f, 0.1f));
        this.registerSetting(new BooleanSetting("MaxReachSlowRelease", "BackTrack Max Reach SlowRelease", true));

        this.registerSetting(new BooleanSetting("FollowTarget SlowRelease", "ReleasePacket If ", false));
        this.registerSetting(new NumberSetting<>("FollowStartRealReach", "To Target Real Reach Start ReleasePacket", 5.0f, 1.0f, 8.0f, 0.1f));
        this.registerSetting(new NumberSetting<>("FollowKeepAttackReach", "To Target BackTracking Reach.", 2.8f, 1.0f, 6.0f, 0.1f));

        this.registerSetting(new BooleanSetting("UseMinReach", "Use BackTrack Start Min Reach", false));
        this.registerSetting(new NumberSetting<>("MinReachValue", "BackTrack Start Min Reach", 0.5f, 0.0f, 3.0f, 0.1f));

        //delay setting
        this.registerSetting(new NumberSetting<>("Max PingTick", "BackTrack Max Tick", 50, 10, 500, 10));
        this.registerSetting(new BooleanSetting("Slow Release", "Max Tick SlowRelease", false));
        this.registerSetting(new BooleanSetting("Delay EntityMetadataPacket", "Delay EntityMetadataPacket And EntityPropertiesPacket,This packet can ed PlayerMove", false));

        //render
        this.registerSetting(new BooleanSetting("ESP", "Render Player Real Pos", true));
        this.registerSetting(new NumberSetting<>("BoxExpand", "ESP Box Expand", 0.05f, 0.00f, 1.00f, 0.05f));
        this.registerSetting(new NumberSetting<>("ESPWidth", "ESP Width", 2.0f, 1.0f, 3.0f, 0.5f));
        this.registerSetting(new BooleanSetting("RenderTargetESP", "Render Target ESP", true));
        this.registerSetting(new BooleanSetting("RenderFriendESP", "Render Friend ESP", true));
        this.registerSetting(new BooleanSetting("RenderOtherESP", "Render Other ESP", true));
        this.registerSetting(new ColorSetting("TargetColor", "Target ESP Color", 0xFFFF0000));
        this.registerSetting(new ColorSetting("OtherColor", "Other ESP Color", 0xffffff00));

        //debug
        this.registerSetting(new BooleanSetting("Debug", "Debug TargetReach", false));
    }

    // ---- setting shortcuts ----
    private boolean bool(String name) {
        return this.getBooleanValueFromSettingName(name);
    }

    private float num(String name) {
        return this.getNumberValueBySettingName(name);
    }

    private int numInt(String name) {
        return Math.round(this.getNumberValueBySettingName(name));
    }

    private int color(String name) {
        return (Integer) this.getSettingValueBySettingName(name);
    }

    @Override
    public void onEnable() {
        this.dropAllState();
    }

    @Override
    public void onDisable() {
        if (this.canReplayPackets()) {
            this.releaseAllSPacket();
        } else {
            this.dropAllState();
        }
    }

    @EventTarget
    public void onWorldLoad(EventLoadWorld event) {
        if (!this.isEnabled()) return;
        // Delayed packets refer to the previous ClientWorld and must never be replayed into the new one.
        this.dropAllState();
    }

    @EventTarget
    public void onGlobalReceivePacket(EventGlobalReceivePacket event) {
        if (!this.isEnabled()) return;

        IPacket<?> packet = event.packet;
        if (KillAura.targetEntity != null || !packets.isEmpty()) {
            //小于min距离不开始
            if (KillAura.targetEntity != null && getbacktrackDistance(KillAura.targetEntity) < num("MinReachValue") && bool("UseMinReach") && packets.isEmpty()) {
                return;
            }
            //超过max距离不开始
            if (KillAura.targetEntity != null && getbacktrackDistance(KillAura.targetEntity) > num("MaxReach") && bool("UseMaxReach") && packets.isEmpty()) {
                return;
            }
            if (packet instanceof SPlayerPositionLookPacket) {
                if (!packets.isEmpty()) {
                    event.cancelled = true;
                    packets.add(packet);
                    // 先排空既有队列（主线程串行，release* 的 this 锁保证与入队互斥）
                    releaseAllSPacket();
                }
                // 不 cancel、不缓存：让原版在本次 channelRead0 后正常处理 PosLook，
                // 其处理会被 PacketThreadUtil 入队到主线程，排在上面的排空任务之后。
                return;
            }
            if (NeedCancelSPacket(packet)) {
                //延迟了玩家的元数据包 这里包括了生命值 搞个fake
                if (packet instanceof SEntityMetadataPacket && bool("Delay EntityMetadataPacket")) {
                    RemoteClientPlayerEntity entity = new RemoteClientPlayerEntity(mc.world, mc.player.getGameProfile());
                    entity.setHealth(mc.player.getHealth());
                    entity.getDataManager().setEntryValues(((SEntityMetadataPacket) packet).getDataManagerEntries());
                    mc.player.setHealth(entity.getHealth());
                }

                event.cancelled = true;
                packets.add(packet);

                // 真实位置表同时是 getbacktrackDistance 的唯一数据来源，必须无条件维护；
                // ESP 开关只决定 onRender3D 是否绘制，不能影响距离判定。
                if (realEntityPositions.isEmpty()) {
                    if (mc.world != null) {
                        for (Entity entity : mc.world.getAllEntities()) {
                            if (entity == mc.player) {
                                continue;
                            }
                            realEntityPositions.put(entity.getEntityId(), lastPacketPosition(entity));
                        }
                    }
                }
                recordRealPosition(packet);
            }
        }
    }

    @EventTarget
    public void onUpdate(EventMovePacketAfter event) {
        if (!this.isEnabled()) return;

        // 每 tick 把当前真实位置存为"上一 tick"，渲染时在本 tick 与上一 tick 之间插值，
        // 与原版 lerp(partialTicks, lastTickPos, pos) 同口径。必须在释放判断之前推进。
        this.prevRealEntityPositions.clear();
        this.prevRealEntityPositions.putAll(this.realEntityPositions);

        if (bool("Slow Release")) {
            packets.add(new CChatMessagePacket("BackTrack Slow Release Tick"));
        }

        if (!Client.getInstance().moduleManager.getModuleByClass(KillAura.class).isEnabled() || KillAura.targetEntity == null) {
            releaseAllSPacket();
            return;
        }

        //启用最大距离
        if (bool("UseMaxReach")) {
            //启用最大距离且没启用最小距离
            if (!bool("UseMinReach")) {
                //目标超过最大距离释放包
                if (getbacktrackDistance(KillAura.targetEntity) > num("MaxReach")) {
                    if (bool("MaxReachSlowRelease")) {
                        releaseTickSPacket();
                    } else {
                        releaseAllSPacket();
                    }
                }
            } else {
                //启用了最大距离和最小距离
                //目标超过最大距离释放包
                if (getbacktrackDistance(KillAura.targetEntity) > num("MaxReach")) {
                    if (bool("MaxReachSlowRelease")) {
                        releaseTickSPacket();
                    } else {
                        releaseAllSPacket();
                    }
                }
                //目标小于最小距离释放包
                if (getbacktrackDistance(KillAura.targetEntity) < num("MinReachValue")) {
                    releaseAllSPacket();
                }
            }
        }

        //开启最小距离没开启最大距离情况
        if (!bool("UseMaxReach") && bool("UseMinReach")) {
            if (getbacktrackDistance(KillAura.targetEntity) < num("MinReachValue")) {
                releaseAllSPacket();
            }
        }

        if (bool("FollowTarget SlowRelease")) {
            releasefollowSPacket();
        }

        if (packets.stream().filter(p -> p instanceof CChatMessagePacket).count() >= numInt("Max PingTick")) {
            if (bool("Slow Release")) {
                releaseTickSPacket();
            } else {
                releaseAllSPacket();
            }
        }

        if (bool("Debug")) {
            MinecraftUtil.addChatMessage(Client.getInstance().commandManager.getPrefix() + getbacktrackDistance(KillAura.targetEntity) + "Reach");
        }
    }

    @EventTarget
    public void onRender3D(EventRender3D event) {
        if (!this.isEnabled()) return;

        Entity trackedTarget = KillAura.targetEntity;
        // 不再用 packets.isEmpty() 作门槛：分批释放时队列会短暂为空，导致 ESP 整帧消失再出现（闪烁）。
        // 位置表非空即代表仍有未追平的真实位置，值得绘制。
        if (!bool("ESP") || mc.world == null || realEntityPositions.isEmpty() || trackedTarget == null) {
            return;
        }

        // 与原版实体渲染一致的帧间插值系数。
        float partialTicks = mc.getRenderPartialTicks();

        for (Map.Entry<Integer, Vector3d> entry : realEntityPositions.entrySet()) {
            int entityId = entry.getKey();
            Vector3d realPos = entry.getValue();
            Entity entity = mc.world.getEntityByID(entityId);
            if (entity == null) {
                continue;
            }

            // 真实位置只在包到达时更新（~20Hz），相机每帧平滑；
            // 不插值会让框相对世界呈阶梯跳动。这里在上一 tick 与当前真实位置之间插值。
            Vector3d prevPos = this.prevRealEntityPositions.getOrDefault(entityId, realPos);
            double smoothX = MathHelper.lerp((double) partialTicks, prevPos.x, realPos.x);
            double smoothY = MathHelper.lerp((double) partialTicks, prevPos.y, realPos.y);
            double smoothZ = MathHelper.lerp((double) partialTicks, prevPos.z, realPos.z);

            //真实位置 - 视角投影位置
            double renderX = smoothX - mc.getRenderManager().info.getProjectedView().x;
            double renderY = smoothY - mc.getRenderManager().info.getProjectedView().y;
            double renderZ = smoothZ - mc.getRenderManager().info.getProjectedView().z;

            BoundingBox realBox = new BoundingBox(
                    renderX - entity.getWidth() / 2,
                    renderY,
                    renderZ - entity.getWidth() / 2,
                    renderX + entity.getWidth() / 2,
                    renderY + entity.getHeight(),
                    renderZ + entity.getWidth() / 2
            ).expand(num("BoxExpand"));

            if (entity == trackedTarget) {
                if (bool("RenderTargetESP")) {
                    int targetFillColor = (color("TargetColor") & 0x00FFFFFF) | 0x33000000;
                    RenderUtil.render3DColoredBox(realBox, targetFillColor);
                    RenderUtil.renderWireframeBox(realBox, num("ESPWidth"), color("TargetColor"));
                }
            } else {
                if (entity instanceof PlayerEntity && Client.getInstance().moduleManager.getModuleByClass(Teams.class).isEnabled() && CombatUtil.arePlayersOnSameTeam((PlayerEntity) entity) || entity instanceof PlayerEntity && Client.getInstance().friendManager.isFriend(Objects.requireNonNull(entity))) {
                    if (bool("RenderFriendESP")) {
                        RenderUtil.render3DColoredBox(realBox, 0x3300ff00);
                        RenderUtil.renderWireframeBox(realBox, num("ESPWidth"), 0xff00ff00);
                    }
                } else {
                    if (bool("RenderOtherESP")) {
                        int autoFillColor = (color("OtherColor") & 0x00FFFFFF) | 0x33000000;
                        RenderUtil.render3DColoredBox(realBox, autoFillColor);
                        RenderUtil.renderWireframeBox(realBox, num("ESPWidth"), color("OtherColor"));
                    }
                }
            }
        }
    }

    private boolean canReplayPackets() {
        return mc.world != null && mc.player != null && mc.getConnection() != null;
    }

    private void dropAllState() {
        packets.clear();
        this.realEntityPositions.clear();
        this.prevRealEntityPositions.clear();
        this.targetpos = null;
    }

    private void releaseAllSPacket() {
        if (!this.canReplayPackets()) {
            packets.clear();
            this.realEntityPositions.clear();
            this.prevRealEntityPositions.clear();
            return;
        }

        IPacket<?> packet;
        while ((packet = packets.pollFirst()) != null) {
            if (packet instanceof CChatMessagePacket && ((CChatMessagePacket) packet).message.equals("BackTrack Slow Release Tick")) {
                continue;//跳过这个包
            }
            EventReceivePacket event = new EventReceivePacket(packet);
            EventBus.call(event);
            if (!event.cancelled) {
                //已经设置血量过了不设置了
                if (event.packet instanceof SEntityMetadataPacket && bool("Delay EntityMetadataPacket")) {
                    RemoteClientPlayerEntity entity = new RemoteClientPlayerEntity(mc.world, mc.player.getGameProfile());
                    entity.setHealth(mc.player.getHealth());
                    NetworkManager.processPacket(event.packet, Objects.requireNonNull(mc.getConnection()).getNetworkManager().packetListener);
                    mc.player.setHealth(entity.getHealth());
                } else {
                    NetworkManager.processPacket(event.packet, Objects.requireNonNull(mc.getConnection()).getNetworkManager().packetListener);
                }
            }
        }
        realEntityPositions.clear();
        this.prevRealEntityPositions.clear();
    }

    private void releasefollowSPacket() {
        Entity target = KillAura.targetEntity;
        if (target == null) return;

        // 模拟"已释放到的最终位置"。基线必须取服务端权威坐标 func_242274_V()：
        // LivingEntity.setPositionAndRotationDirect 只写 interpTarget，实体坐标要 3 tick 才逼近，
        // 因此 getPosX()/getDistance() 拿到的是插值中途值，连续回放时几乎不更新，
        // 会让 FollowKeepAttackReach 形同虚设。func_242274_V() 才是上一个已释放包指定的最终位置。
        this.targetpos = lastPacketPosition(target);

        while (!packets.isEmpty()
                // 条件1：真实位置超过设定距离才开始跟随释放
                && getbacktrackDistance(target) > num("FollowStartRealReach")) {

            // 先peek：如果是tick标记，直接跳过，不打断循环
            if (packets.peek() instanceof CChatMessagePacket chat
                    && chat.message.equals("BackTrack Slow Release Tick")) {
                packets.poll(); // 移除标记
                continue;
            }

            // 推演"释放队首包之后"的最终位置，与真实位置表使用同一套原版量化换算。
            Vector3d next = this.targetpos;
            if (packets.peek() instanceof SEntityPacket entityPacket) {
                if (entityPacket.func_229745_h_() && entityPacket.getEntity(mc.world) == target) {
                    next = entityPacket.func_244300_a(this.targetpos);
                }
            } else if (packets.peek() instanceof SEntityTeleportPacket teleportPacket) {
                if (teleportPacket.getEntityId() == target.getEntityId()) {
                    next = new Vector3d(teleportPacket.getX(), teleportPacket.getY(), teleportPacket.getZ());
                }
            }

            // 条件2（原 mc.player.getDistance 判断）：以释放后的最终位置衡量是否仍在攻击范围内。
            // 与条件1 同基准（眼睛 → 碰撞箱最近点），两个阈值这才可比。
            // 超出即停止释放，使目标始终被保持在攻击范围内。
            if (distanceToBoxAt(next, target) > num("FollowKeepAttackReach")) {
                this.targetpos = null;
                break;
            }
            this.targetpos = next;

            // 取出并处理包
            IPacket<?> packet = packets.pollFirst();
            if (packet == null) {
                break;
            }

            EventReceivePacket event = new EventReceivePacket(packet);
            EventBus.call(event);
            if (!event.cancelled) {
                if (event.packet instanceof SEntityMetadataPacket && bool("Delay EntityMetadataPacket")) {
                    RemoteClientPlayerEntity entity = new RemoteClientPlayerEntity(mc.world, mc.player.getGameProfile());
                    entity.setHealth(mc.player.getHealth());
                    NetworkManager.processPacket(event.packet, Objects.requireNonNull(mc.getConnection()).getNetworkManager().packetListener);
                    mc.player.setHealth(entity.getHealth());
                } else {
                    NetworkManager.processPacket(event.packet, Objects.requireNonNull(mc.getConnection()).getNetworkManager().packetListener);
                }
            }
        }
    }

    private void releaseTickSPacket() {
        while (!packets.isEmpty()) {
            IPacket<?> packet = packets.pollFirst();
            if (packet == null) {
                break;
            }
            if (packet instanceof CChatMessagePacket && ((CChatMessagePacket) packet).message.equals("BackTrack Slow Release Tick")) {
                break;//停止
            }
            EventReceivePacket event = new EventReceivePacket(packet);
            EventBus.call(event);
            if (!event.cancelled) {
                //已经设置血量过了不设置了
                if (event.packet instanceof SEntityMetadataPacket && bool("Delay EntityMetadataPacket")) {
                    RemoteClientPlayerEntity entity = new RemoteClientPlayerEntity(mc.world, mc.player.getGameProfile());
                    entity.setHealth(mc.player.getHealth());
                    NetworkManager.processPacket(event.packet, Objects.requireNonNull(mc.getConnection()).getNetworkManager().packetListener);
                    mc.player.setHealth(entity.getHealth());
                } else {
                    NetworkManager.processPacket(event.packet, Objects.requireNonNull(mc.getConnection()).getNetworkManager().packetListener);
                }
            }
        }
    }

    private float getbacktrackDistance(Entity getentity) {
        Vector3d realPos = realEntityPositions.get(getentity.getEntityId());
        if (realPos != null) {
            // 实体可能已卸载但位置表仍有残留条目，直接用传入实体取尺寸，避免 getEntityByID 返回 null 后 NPE。
            return distanceToBoxAt(realPos, getentity);
        }
        return mc.player.getDistanceToEntityBox(getentity);
    }

    /**
     * 取服务端权威坐标作为推演基线，与原版 handleEntityMovement 的
     * func_244300_a(entity.func_242274_V()) 完全一致。
     * 不能用 getPositionVec()：那是 3 tick 插值中途的渲染坐标，
     * 实体正在插值时与最终位置不等，会把偏差带进后续所有增量累加。
     */
    private Vector3d lastPacketPosition(Entity entity) {
        Vector3d serverPos = entity.func_242274_V();
        return serverPos != null ? serverPos : entity.getPositionVec();
    }

    /**
     * 以指定位置为碰撞箱底心测距，口径与 getbacktrackDistance 一致（眼睛 → 箱最近点）。
     * 供真实位置测距与 follow 释放的"最终位置"预判共用，保证两个阈值可比。
     */
    private float distanceToBoxAt(Vector3d pos, Entity entity) {
        return mc.player.getDistanceToEntityBox(new BoundingBox(
                pos.x - entity.getWidth() / 2,
                pos.y,
                pos.z - entity.getWidth() / 2,
                pos.x + entity.getWidth() / 2,
                pos.y + entity.getHeight(),
                pos.z + entity.getWidth() / 2
        ));
    }

    private boolean NeedCancelSPacket(IPacket<?> packet) {
        return packet instanceof SExplosionPacket //爆炸与击退
                || packet instanceof SEntityVelocityPacket //击退s12
                || packet instanceof SConfirmTransactionPacket //通信包c0f
                // SPlayerPositionLookPacket 不再进入缓存：它已在 onGlobalReceivePacket 里作为
                // “硬同步点”单独处理（先排空既有队列，再让原版正常处理位置包并回 CConfirmTeleport）。
                || packet instanceof SEntityPacket //实体位置包s14
                || packet instanceof SEntityTeleportPacket //实体tp包
                || packet instanceof SPlayerLookPacket //头
                || packet instanceof SMultiBlockChangePacket //方块
                || packet instanceof SChangeBlockPacket //方块
                || packet instanceof SCooldownPacket //冷却条?
                || packet instanceof SPlayEntityEffectPacket //效果
                || packet instanceof SRemoveEntityEffectPacket //效果
                || packet instanceof SEntityStatusPacket && ((SEntityStatusPacket) packet).getOpCode() != 2//实体状态 2为受伤
                || bool("Delay EntityMetadataPacket") && packet instanceof SEntityMetadataPacket && ((SEntityMetadataPacket) packet).getEntityId() == Objects.requireNonNull(mc.player).getEntityId() //玩家数据包 不延迟可能报模拟
                || bool("Delay EntityMetadataPacket") && packet instanceof SEntityPropertiesPacket && ((SEntityPropertiesPacket) packet).getEntityId() == Objects.requireNonNull(mc.player).getEntityId() //玩家属性包 不延迟可能报模拟
                ;
    }

    private void recordRealPosition(IPacket<?> packet) {
        if (mc.world == null) return;

        if (packet instanceof SEntityPacket entityPacket) {
            // LookPacket 的 isMovePacket=false 且 posXYZ 恒为 0，不携带位移，跳过。
            if (!entityPacket.func_229745_h_()) return;
            Entity entity = entityPacket.getEntity(mc.world);
            if (entity == null) return;
            // 必须走原版换算：(lfloor(base*4096)+delta)/4096。
            // 手工 base + delta/4096.0 缺少 lfloor 量化，误差单向累积，会与服务端真实坐标脱节。
            Vector3d base = realEntityPositions.getOrDefault(entity.getEntityId(), lastPacketPosition(entity));
            realEntityPositions.put(entity.getEntityId(), entityPacket.func_244300_a(base));
        } else if (packet instanceof SEntityTeleportPacket teleportPacket) {
            Entity entity = mc.world.getEntityByID(teleportPacket.getEntityId());
            // 实体可能已卸载，此时不能 requireNonNull（会在网络线程抛异常）。
            if (entity == null) return;
            realEntityPositions.put(entity.getEntityId(),
                    new Vector3d(teleportPacket.getX(), teleportPacket.getY(), teleportPacket.getZ()));
        }
    }
}