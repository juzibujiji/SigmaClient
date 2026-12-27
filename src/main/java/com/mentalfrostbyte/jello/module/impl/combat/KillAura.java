package com.mentalfrostbyte.jello.module.impl.combat;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.event.impl.game.network.EventReceivePacket;
import com.mentalfrostbyte.jello.event.impl.game.render.EventRender2DOffset;
import com.mentalfrostbyte.jello.event.impl.game.render.EventRender3D;
import com.mentalfrostbyte.jello.event.impl.game.world.EventLoadWorld;
import com.mentalfrostbyte.jello.event.impl.player.EventUpdate;
import com.mentalfrostbyte.jello.event.impl.player.EventRunTicks;
import com.mentalfrostbyte.jello.event.impl.player.action.EventPlace;
import com.mentalfrostbyte.jello.event.impl.player.action.EventStopUseItem;
import com.mentalfrostbyte.jello.event.impl.player.action.EventUseItem;
import com.mentalfrostbyte.jello.event.impl.player.movement.EventMotion;
import com.mentalfrostbyte.jello.gui.base.animations.Animation;
import com.mentalfrostbyte.jello.managers.util.notifs.Notification;
import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.data.ModuleCategory;
import com.mentalfrostbyte.jello.module.impl.combat.killaura.*;
import com.mentalfrostbyte.jello.module.impl.combat.criticals.LegitCriticals;
import com.mentalfrostbyte.jello.module.impl.movement.BlockFly;
import com.mentalfrostbyte.jello.module.impl.player.Blink;
import com.mentalfrostbyte.jello.module.settings.impl.BooleanSetting;
import com.mentalfrostbyte.jello.module.settings.impl.ColorSetting;
import com.mentalfrostbyte.jello.module.settings.impl.ModeSetting;
import com.mentalfrostbyte.jello.module.settings.impl.NumberSetting;
import com.mentalfrostbyte.jello.util.client.render.theme.ClientColors;
import com.mentalfrostbyte.jello.util.game.player.combat.CombatUtil;
import com.mentalfrostbyte.jello.util.game.player.rotation.JelloAI;
import com.mentalfrostbyte.jello.util.game.player.rotation.RotationCore;
import com.mentalfrostbyte.jello.managers.RotationManager;
import com.mentalfrostbyte.jello.util.game.player.rotation.util.RotationUtils;
import com.mentalfrostbyte.jello.util.game.player.MovementUtil;
import com.mentalfrostbyte.jello.util.game.player.constructor.Rotation;
import com.mentalfrostbyte.jello.util.game.world.blocks.BlockUtil;
import com.mentalfrostbyte.jello.util.system.math.counter.TimerUtils;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import de.florianmichael.vialoadingbase.ViaLoadingBase;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.ProjectileHelper;
import net.minecraft.item.SwordItem;
import net.minecraft.network.play.client.CAnimateHandPacket;
import net.minecraft.network.play.client.CHeldItemChangePacket;
import net.minecraft.network.play.client.CPlayerPacket;
import net.minecraft.network.play.server.SEntityStatusPacket;
import net.minecraft.network.play.server.SAnimateHandPacket;
import net.minecraft.util.Hand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.EntityRayTraceResult;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.vector.Vector3d;
import team.sdhq.eventBus.annotations.EventTarget;
import team.sdhq.eventBus.annotations.priority.HighestPriority;
import team.sdhq.eventBus.annotations.priority.LowerPriority;
import team.sdhq.eventBus.annotations.priority.LowestPriority;

import java.util.*;
import java.util.Map.Entry;

@SuppressWarnings({ "unused", "cast", "static-access" })
public class KillAura extends Module {
    public static boolean isActive = false;
    public static Entity targetEntity;
    public static TimedEntity targetData;
    private Rotation rotation = new Rotation(0.0F, 0.0F);
    public static int attackCooldown;
    private final ModeSetting rotationMode;
    private final NumberSetting<Float> rotationSpeed;
    private final BooleanSetting useRotationSpeed;
    private final BooleanSetting hitEvent;
    private final BooleanSetting attackOnlyRotate;
    private final BooleanSetting grimkeepsprinttest;
    private final ModeSetting grimksm;
    private final ModeSetting noSwingMode;
    public HashMap<Entity, Animation> entityAnimation = new HashMap<>();
    public static InteractAutoBlock autoBlock;
    private PredictionAutoBlock predictionAutoBlock;
    private AuraESP auraESP;
    private int attackTimer;
    private int animationTimer;
    private float eventUpdateYaw, eventUpdatePitch;
    private int attackDelay;
    private int blockDelay;
    private int animationProgress;
    private int currentSlot;
    private int blockCooldown;

    private List<TimedEntity> targets;

    private Rotation currentRotation;
    private Rotation lastRotation;

    private double yawDifference;
    private float targetYaw;
    private float targetPitch;
    private float smoothYaw;

    private boolean isBlocking;
    private boolean attackRotationActive;
    private boolean pendingAttackAfterRotate;
    private float preAttackYaw;
    private float preAttackPitch;

    // Fields for JelloAI hit tracking
    private Entity lastAttackEntity = null;
    private long lastAttackTime = 0;
    private boolean lastAttackWasMoving = false;

    private final TimerUtils perfectHitTimer = new TimerUtils();

    public KillAura() {
        super(ModuleCategory.COMBAT, "KillAura", "Automatically attacks entities");
        this.registerSetting(new ModeSetting("Mode", "Mode", 0, "Single", "Switch", "Multi", "Multi2"));
        this.registerSetting(new ModeSetting("Autoblock Mode", "Autoblock Mode", 0, "None", "Fake", "NCP", "Basic1",
                "Basic2", "Basic3", "Vanilla", "Prediction"));
        this.registerSetting(
                new NumberSetting<>("Unblock Rate", "Unlock Ticks for Vanilla AutoBlock mode.", 0, 0, 2, 1) {
                    @Override
                    public boolean isHidden() {
                        return !getStringSettingValueByName("Autoblock Mode").equals("Vanilla");
                    }
                });
        this.registerSetting(
                new ModeSetting("Sort Mode", "Sort Mode", 0, "Range", "Health", "Angle", "Armor", "Prev Range"));
        this.registerSetting(this.rotationMode = new ModeSetting("Rotation Mode",
                "The way you will look at entities",
                0,
                "NCP",
                "AAC", "Smooth",
                "LockView", "Test",
                "Test2", "JelloAI", "Grim1.17", "None"));
        this.registerSetting(this.useRotationSpeed = new BooleanSetting("Use Rotation Speed",
                "Max rotation change per tick.", true));
        this.registerSetting(this.rotationSpeed = new NumberSetting<>("Rotation Speed", "Max rotation change per tick.",
                6.0F, 6.0F, 360, 6F));
        this.registerSetting(new NumberSetting<>("Range", "Range value", 4.0F, 2.8F, 8.0F, 0.01F));
        this.registerSetting(
                new NumberSetting<>("Min CPS", "Min CPS value", 8.0F, 1.0F, 20.0F, 1.0F)
                        .addObserver(var1 -> autoBlock.initializeCpsTimings()));
        this.registerSetting(
                new NumberSetting<>("Max CPS", "Max CPS value", 8.0F, 1.0F, 20.0F, 1.0F)
                        .addObserver(var1 -> autoBlock.initializeCpsTimings()));
        this.registerSetting(new BooleanSetting("Interact autoblock", "Send interact packet when blocking", true));
        this.registerSetting(this.hitEvent = new BooleanSetting("HitEvent", "Change the hit event (vanilla autoblock?legit)", true));
        this.registerSetting(new BooleanSetting("Perfect Hit", "Hit entities at the perfect moment", false));
        this.registerSetting(this.grimkeepsprinttest = new BooleanSetting("1.9+GrimKeepSprint","Grim Cooldown KS",false));
        this.registerSetting(this.grimksm = new ModeSetting("GrimKeepSprintMode","mode", "Swing","Swing","HandChange"));
        this.registerSetting(new BooleanSetting("Players", "Hit players", true));
        this.registerSetting(new BooleanSetting("Animals", "Hit animals", false));
        this.registerSetting(new BooleanSetting("Monsters", "Hit monsters", false));
        this.registerSetting(new BooleanSetting("Invisible", "Hit invisible entites", true));
        this.registerSetting(new BooleanSetting("Raytrace", "Helps the aura become more legit", true));
        this.registerSetting(new BooleanSetting("RaytraceMultiAttack", "Attack All in Raytrace", true){
            @Override
            public boolean isHidden() {
                return !getBooleanValueFromSettingName("Raytrace");
            }
        });
        this.registerSetting(new BooleanSetting("Cooldown", "Use attack cooldown (1.9+)", false));
        this.registerSetting(new NumberSetting<>("Cooldown Delay", "Delay value", 1f, 0f, 1f, 0.05f));
        this.registerSetting(this.attackOnlyRotate = new BooleanSetting("Attack Only Rotate",
                "Only rotate when attacking and rotate back afterwards", false));
        this.registerSetting(this.noSwingMode = new ModeSetting("No swing",
                "None = vanilla, Spoof = hidden from you only, Grim = no swing at all",
                0, "None", "Spoof", "Grim"));
        this.registerSetting(new BooleanSetting("Disable on death", "Disable on death", true));
        this.registerSetting(new BooleanSetting("Disable on use", "Disable on use", true));
        this.registerSetting(new BooleanSetting("Through walls", "Target entities through walls", true));
        this.registerSetting(new BooleanSetting("Silent", "Silent rotations", true));
        this.registerSetting(new BooleanSetting("ESP", "ESP on targets", true));
        this.registerSetting(
                new ColorSetting("ESP Color", "The render color", ClientColors.LIGHT_GREYISH_BLUE.getColor()) {
                    @Override
                    public boolean isHidden() {
                        return !getBooleanValueFromSettingName("ESP");
                    }
                });
        //这里修过了根据killauraOG修的原本的alpha有问题 OG的没问题 现在的这个ESP的Alpha拉1为原版sigma正常esp ring
        this.registerSetting(
                new NumberSetting<>("ESP Alpha", "Opacity multiplier for the target ESP", 1.0F, 0.05F, 1.0F, 0.05F) {
                    @Override
                    public boolean isHidden() {
                        return !getBooleanValueFromSettingName("ESP");
                    }
                });
    }

    public static Rotation getCurrentRotation(KillAura var0) {
        return var0.currentRotation;
    }

    public static List<TimedEntity> getTargets(KillAura var0) {
        return var0.targets;
    }

    public static int getAttackDelay(KillAura var0) {
        return var0.attackDelay;
    }

    public static void setAttackDelya(KillAura var0, int var1) {
        var0.attackDelay = var1;
    }

    @Override
    public void initialize() {
        this.targets = new ArrayList<TimedEntity>();
        autoBlock = new InteractAutoBlock(this);
        this.predictionAutoBlock = new PredictionAutoBlock(this, autoBlock);
        this.auraESP = new AuraESP(this);
        super.initialize();
    }

    @Override
    public void onEnable() {
        this.targets = new ArrayList<TimedEntity>();
        targetEntity = null;
        targetData = null;
        if (this.predictionAutoBlock != null) {
            this.predictionAutoBlock.reset();
        }
        this.attackTimer = (int) autoBlock.getCpsTiming(0);
        this.animationTimer = 0;
        this.attackDelay = 0;
        attackCooldown = 0;
        this.lastRotation = new Rotation(mc.player.lastReportedYaw, mc.player.lastReportedPitch);
        this.currentRotation = new Rotation(mc.player.rotationYaw, mc.player.rotationPitch);
        rotation = new Rotation(mc.player.rotationYaw, mc.player.rotationPitch);
        this.targetPitch = -1.0F;
        autoBlock
                .setBlockingState(mc.player.getHeldItem(Hand.MAIN_HAND).getItem() instanceof SwordItem
                        && mc.gameSettings.keyBindUseItem.isKeyDown());
        this.isBlocking = false;
        this.attackRotationActive = false;
        this.pendingAttackAfterRotate = false;
        this.preAttackYaw = mc.player.rotationYaw;
        this.preAttackPitch = mc.player.rotationPitch;
        this.currentSlot = -1;
        this.entityAnimation.clear();

        // Initialize JelloAI when KillAura is enabled
        if (rotationMode.currentValue.equals("JelloAI")) {
            JelloAI.init();
        }

        super.onEnable();
    }

    @Override
    public void onDisable() {
        if (this.predictionAutoBlock != null) {
            this.predictionAutoBlock.reset();
        }
        if (autoBlock != null && autoBlock.isBlocking()) {
            autoBlock.stopAutoBlock();
        }
        targetEntity = null;
        targetData = null;
        this.targets = null;
        isActive = false;
        this.attackRotationActive = false;
        this.pendingAttackAfterRotate = false;

        // Reset JelloAI rotations when KillAura is disabled
        if (rotationMode.currentValue.equals("JelloAI")) {
            JelloAI.updateRotations();
        }

        super.onDisable();
    }

    @EventTarget
    public void onWorldLoadd(EventLoadWorld var1) {
        if (this.predictionAutoBlock != null) {
            this.predictionAutoBlock.reset();
        }
        if (this.isEnabled() && this.getBooleanValueFromSettingName("Disable on death")) {
            Client.getInstance().notificationManager.send(new Notification("Aura", "Aura disabled due to respawn"));
            this.toggle();
        }
    }

    @EventTarget
    public void onTick2(EventUpdate var1) {
        if (this.isEnabled()) {
            if (this.targetPitch != -1.0F) {
                this.targetPitch++;
            }

            if (this.getBooleanValueFromSettingName("Disable on death")) {
                if (!mc.player.isAlive()) {
                    this.toggle();
                    Client.getInstance().notificationManager
                            .send(new Notification("Aura", "Aura disabled due to death"));
                }
            }
        }
    }

    @EventTarget
    public void onStopUseItem(EventStopUseItem var1) {
        if (Client.getInstance().moduleManager.getModuleByClass(BlockFly.class).enabled) {
            targetEntity = null;
            return;
        }

        if (this.isEnabled()) {
            if (!this.getStringSettingValueByName("Autoblock Mode").equals("None")
                    && !this.getStringSettingValueByName("Autoblock Mode").equals("Fake")
                    && !this.getStringSettingValueByName("Autoblock Mode").equals("Vanilla")
                    && !this.getStringSettingValueByName("Autoblock Mode").equals("Prediction")
                    && (mc.player.getHeldItemMainhand().getItem() instanceof SwordItem
                            || this.blockDelay != mc.player.inventory.currentItem)
                    && targetEntity != null) {
                var1.cancelled = true;
            } else if (mc.player.getHeldItemMainhand().getItem() instanceof SwordItem) {
                this.animationProgress = 2;
            }
        }
    }

    @EventTarget
    @LowerPriority
    public void onTick(EventUpdate var1) {
        if (Client.getInstance().moduleManager.getModuleByClass(BlockFly.class).enabled) {
            targetEntity = null;
            return;
        }

        if (mc.player != null) {
            if (this.animationProgress > 0) {
                this.animationProgress--;
            }

            if (targetEntity != null && autoBlock.isBlocking() && MovementUtil.isMoving()
                    && this.getStringSettingValueByName("Autoblock Mode").equals("NCP")) {
                autoBlock.stopAutoBlock();
            }

            if (!"Prediction".equals(this.getStringSettingValueByName("Autoblock Mode"))
                    && autoBlock.isBlocking()
                    && (!(mc.player.getHeldItemMainhand().getItem() instanceof SwordItem) || targetEntity == null)) {
                autoBlock.setBlockingState(false);
            }

            if (this.currentSlot >= 0) {
                if (this.currentSlot == 0) {
                    autoBlock.stopAutoBlock();
                    autoBlock.setBlockingState(true);
                }

                this.currentSlot--;
            }

            this.updateTargetSelection();

            if (this.targets != null && !this.targets.isEmpty()) {
                this.attackTimer++;

                if (!this.attackOnlyRotate.currentValue) {
                    this.applyTargetRotation();

                    if (!this.hitEvent.currentValue) {
                        attack();
                    }
                } else {
                    boolean directAttackMode = rotationMode.currentValue.equals("Grim1.17")
                            || rotationMode.currentValue.equals("None");

                    if (!this.hitEvent.currentValue && !directAttackMode) {
                        if (this.pendingAttackAfterRotate) {
                            attack();
                            if (this.attackTimer == 0) {
                                this.pendingAttackAfterRotate = false;
                                this.rotateBackToPlayer();
                            } else if (this.shouldRotateForAttack(false)) {
                                this.beginAttackRotationIfNeeded();
                                this.applyTargetRotation();
                            } else {
                                this.pendingAttackAfterRotate = false;
                                this.rotateBackToPlayer();
                            }
                        } else if (this.shouldRotateForAttack(true)) {
                            this.beginAttackRotationIfNeeded();
                            this.applyTargetRotation();
                            this.pendingAttackAfterRotate = true;
                        } else {
                            this.rotateBackToPlayer();
                        }
                    } else {
                        this.pendingAttackAfterRotate = false;
                        if (this.shouldRotateForAttack(this.hitEvent.currentValue)) {
                            if (!directAttackMode) {
                                this.beginAttackRotationIfNeeded();
                            }
                            this.applyTargetRotation();
                        } else {
                            this.rotateBackToPlayer();
                        }

                        if (!this.hitEvent.currentValue) {
                            attack();
                        }
                    }
                }

                if (attackCooldown > 0) {
                    attackCooldown--;
                }
            } else if (this.attackOnlyRotate.currentValue && this.attackRotationActive) {
                this.pendingAttackAfterRotate = false;
                this.rotateBackToPlayer();
            }
        }
    }


    @EventTarget
    public void onRunTicks(EventRunTicks event) {
        if (!event.isPre() || !this.isEnabled() || this.predictionAutoBlock == null) {
            return;
        }

        if (Client.getInstance().moduleManager.getModuleByClass(BlockFly.class).enabled) {
            this.predictionAutoBlock.tick(null);
            return;
        }

        this.updatePredictionAutoBlock();
    }

    @EventTarget
    @HighestPriority
    public void method16821(EventPlace var1) {
        if (Client.getInstance().moduleManager.getModuleByClass(BlockFly.class).enabled) {
            targetEntity = null;
            return;
        }

        if (this.targets != null && !this.targets.isEmpty()) {
            if (this.hitEvent.currentValue) {
                attack();
            }
        }
    }

    @EventTarget
    @HighestPriority
    public void method16821(EventMotion event) {
        if (Client.getInstance().moduleManager.getModuleByClass(BlockFly.class).enabled) {
            targetEntity = null;
            return;
        }

        if (this.isEnabled() && this.targets != null && !this.targets.isEmpty()) {
            if (this.getBooleanValueFromSettingName("Silent")) {
                //event.setYaw(this.currentRotation.yaw);
                //event.setPitch(this.currentRotation.pitch);
            }

            if (!event.isPre()) {
                this.blockDelay = mc.player.inventory.currentItem;
            } else {
                if (targetEntity != null && autoBlock.canAutoBlock() && this.currentRotation != null) {
                    autoBlock.performAutoBlock(targetEntity, this.currentRotation.yaw, this.currentRotation.pitch);
                }
                eventUpdateYaw = event.getYaw();
                eventUpdatePitch = event.getPitch();

                if (targetEntity != null && !this.targets.isEmpty()) {
                    //event.setYaw(RotationCore.currentYaw);
                    //event.setPitch(RotationCore.currentPitch);
                }
            }
        }
    }

    @EventTarget
    public void method16822(EventRender2DOffset var1) {
        if (Client.getInstance().moduleManager.getModuleByClass(BlockFly.class).enabled) {
            targetEntity = null;
            return;
        }

        if ((targetData != null || (this.attackOnlyRotate.currentValue && this.attackRotationActive))
                && (!this.attackOnlyRotate.currentValue || this.attackRotationActive)
                && !this.getBooleanValueFromSettingName("Silent")
                && !this.rotationMode.currentValue.equals("None")) {
            float yawDiff = RotationUtils.wrapAngleDifference(this.lastRotation.yaw, this.currentRotation.yaw);
            float var4 = MathHelper.wrapAngleTo180_float(this.lastRotation.yaw
                    + yawDiff * mc.getRenderPartialTicks());
            float var5 = MathHelper.clamp(this.lastRotation.pitch
                    + (this.currentRotation.pitch - this.lastRotation.pitch) * mc.getRenderPartialTicks(), -90.0F, 90.0F);
            mc.player.rotationYaw = var4;
            mc.player.rotationPitch = var5;
        }
    }

    @EventTarget
    @HighestPriority
    public void meth2od10(EventUseItem event) {
        if (targetEntity != null) {
            if (mc.objectMouseOver != null) {
                if (mc.objectMouseOver.getType() == RayTraceResult.Type.ENTITY) {
                    if (mc.player.getHeldItemMainhand() != null &&
                            mc.player.getHeldItemMainhand().getItem() instanceof SwordItem) {

                        if (getStringSettingValueByName("Autoblock Mode").equals("Vanilla")) {
                            int value = (int) getNumberValueBySettingName("Unblock Rate");

                            if (mc.player.ticksExisted % (value == 0 ? 0 : value + 1) == 0) {
                                event.useItem = true;
                            }
                        }
                    }
                }
            }
        }
    }

    @EventTarget
    public void method16823(EventRender3D var1) {
        if (Client.getInstance().moduleManager.getModuleByClass(BlockFly.class).enabled) {
            targetEntity = null;
            return;
        }

        if (this.targets != null) {
            Iterator<Entry<Entity, Animation>> var4 = this.entityAnimation.entrySet().iterator();

            while (var4.hasNext()) {
                Entry<Entity, Animation> var5 = var4.next();

                var5.getValue().changeDirection(Animation.Direction.BACKWARDS);
                if (var5.getValue().calcPercent() == 0.0F) {
                    var4.remove();
                }
            }

            for (TimedEntity var10 : this.targets) {
                if (var10 != null) {
                    if (!this.entityAnimation.containsKey(var10.getEntity())) {
                        this.entityAnimation.put(var10.getEntity(), new Animation(250, 250));
                    } else {
                        this.entityAnimation.get(var10.getEntity()).changeDirection(Animation.Direction.FORWARDS);
                    }
                }
            }

            for (Entry<Entity, Animation> var11 : this.entityAnimation.entrySet()) {
                if (this.getBooleanValueFromSettingName("ESP")) {
                    this.auraESP.renderEsp(var11.getKey());
                }
            }
        }
    }

    public boolean isAutoblockActive() {
        if ("Prediction".equals(this.getStringSettingValueByName("Autoblock Mode"))) {
            return targetEntity != null && autoBlock != null && autoBlock.isBlocking();
        }
        return targetEntity != null
                && mc.player.getHeldItemMainhand() != null
                && mc.player.getHeldItemMainhand().getItem() instanceof SwordItem
                && !this.getStringSettingValueByName("Autoblock Mode").equals("None")
                && !this.getStringSettingValueByName("Autoblock Mode").equals("Fake")
                && !this.getStringSettingValueByName("Autoblock Mode").equals("Vanilla");
    }

    @Override
    public boolean isEnabled2() {
        return this.isEnabled() && this.isAutoblockActive();
    }

    private Entity getClosestTargetInBlockRange(List<TimedEntity> var1) {
        var1 = autoBlock.sortTargets(var1);
        return !var1.isEmpty()
                && mc.player.getDistanceToEntityBox(var1.get(0).getEntity()) <= this.getNumberValueBySettingName("Range")
                        ? var1.get(0).getEntity()
                        : null;
    }

    private void updateTargetSelection() {
        float rangeF = this.getNumberValueBySettingName("Range");
        String mode = this.getStringSettingValueByName("Mode");
        List<TimedEntity> targetList = autoBlock.getPotentialTargets(rangeF);
        targetList = autoBlock.sortTargets(targetList);
        if (this.currentRotation == null) {
            this.onEnable();
        }

        if (targetList != null && !targetList.isEmpty() && !mc.gameSettings.keyBindAttack.isPressed()) {
            targetEntity = this.getClosestTargetInBlockRange(targetList);
            targetList = autoBlock.getPotentialTargets(rangeF);
            if (mode.equals("Single") || mode.equals("Multi")) {
                targetList = autoBlock.sortTargets(targetList);
            }

            if (targetList.isEmpty()) {
                targetData = null;
                this.targets.clear();
                this.attackTimer = (int) autoBlock.getCpsTiming(0);
                this.animationTimer = 0;
                isActive = false;
                if (!(this.attackOnlyRotate.currentValue && this.attackRotationActive)) {
                    this.currentRotation.yaw = mc.player.rotationYaw;
                    this.currentRotation.pitch = mc.player.rotationPitch;
                }
                rotation.yaw = this.currentRotation.yaw;
                rotation.pitch = this.currentRotation.pitch;
                this.targetPitch = -1.0F;
                this.yawDifference = Math.random();
                this.currentSlot = -1;
            } else {
                if (this.targetPitch == -1.0F) {
                    float var7 = RotationUtils
                            .getRotationsToPosition(RotationUtils.getEntityPosition(targetList.get(0).getEntity())).yaw;
                    float var8 = Math.abs(RotationUtils.getAngleDifference2(var7, rotation.yaw));
                    this.targetYaw = var8 * 1.95F / 50.0F;
                    this.targetPitch++;
                    this.yawDifference = Math.random();
                }

                this.targets = targetList;
                float var12 = RotationUtils
                        .getRotationsToPosition(RotationUtils.getEntityPosition(this.targets.get(0).getEntity())).yaw;
                if (!this.targets.isEmpty() & !mode.equals("Switch")) {
                    if (targetData != null && targetData.getEntity() != this.targets.get(0).getEntity()) {
                        float var13 = Math.abs(RotationUtils.getAngleDifference2(var12, rotation.yaw));
                        this.targetYaw = var13 * 1.95F / 50.0F;
                        this.yawDifference = Math.random();
                    }

                    targetData = this.targets.get(0);
                }

                if (!mode.equals("Switch")) {
                    if (!mode.equals("Multi2")) {
                        if (mode.equals("Single")
                                && !this.targets.isEmpty()
                                && (targetData == null || targetData.getEntity() != this.targets.get(0).getEntity())) {
                            targetData = this.targets.get(0);
                        }
                    } else {
                        if (this.attackDelay >= this.targets.size()) {
                            this.attackDelay = 0;
                        }

                        targetData = this.targets.get(this.attackDelay);
                    }
                } else if ((targetData == null
                        || targetData.getTimer() == null
                        || targetData.isExpired()
                        || !this.targets.contains(targetData)
                        || mc.player.getDistanceToEntityBox(targetData.getEntity()) > rangeF)
                        && !this.targets.isEmpty()) {
                    if (this.attackDelay + 1 < this.targets.size()) {
                        if (targetData != null && !Client.getInstance().friendManager
                                .isFriend(this.targets.get(this.attackDelay).getEntity())) {
                            this.attackDelay++;
                        }
                    } else {
                        this.attackDelay = 0;
                    }

                    Vector3d var14 = RotationUtils.getEntityPosition(this.targets.get(this.attackDelay).getEntity());
                    float var9 = Math.abs(RotationUtils
                            .getAngleDifference2(RotationUtils.getRotationsToPosition(var14).yaw, rotation.yaw));
                    this.targetYaw = var9 * 1.95F / 50.0F;
                    this.yawDifference = Math.random();
                    targetData = new TimedEntity(
                            this.targets.get(this.attackDelay).getEntity(),
                            new ExpirationTimer(!this.rotationMode.currentValue.equals("NCP") ? 500L : 270L));
                }

                if (this.attackDelay >= this.targets.size()) {
                    this.attackDelay = 0;
                }

                if (!mode.equals("Multi")) {
                    this.targets.clear();
                    this.targets.add(targetData);
                }
            }
        } else {
            targetData = null;
            targetEntity = null;
            if (this.targets != null) {
                this.targets.clear();
            }

            this.attackTimer = (int) autoBlock.getCpsTiming(0);
            this.animationTimer = 0;
            isActive = false;
            if (!(this.attackOnlyRotate.currentValue && this.attackRotationActive)) {
                this.currentRotation.yaw = mc.player.rotationYaw;
                this.currentRotation.pitch = mc.player.rotationPitch;
            }
            rotation.yaw = this.currentRotation.yaw;
            rotation.pitch = this.currentRotation.pitch;
            this.targetPitch = -1.0F;
            this.yawDifference = Math.random();
            this.currentSlot = -1;
        }
    }

    private void updateRotation() {
        Entity entity = targetData.getEntity();

        Rotation advancedRotation = RotationUtils.getAdvancedRotation(entity,
                !this.getBooleanValueFromSettingName("Through walls"));
        if (advancedRotation == null) {
            advancedRotation = RotationUtils.getRotationsToPosition(RotationUtils.getEntityPosition(entity));
        }
        float targetYawDifference = RotationUtils.wrapAngleDifference(this.currentRotation.yaw, advancedRotation.yaw);
        float targetPitchDifference = advancedRotation.pitch - this.currentRotation.pitch;

        lastRotation.yaw = currentRotation.yaw;
        lastRotation.pitch = currentRotation.pitch;

        switch (rotationMode.currentValue) {
            case "Test":
                float yawSpeed = 10.0F;
                float pitchSpeed = 10.0F;

                if (Math.abs(targetYawDifference) > yawSpeed) {
                    targetYawDifference = yawSpeed * Math.signum(targetYawDifference);
                }

                if (Math.abs(targetPitchDifference) > pitchSpeed) {
                    targetPitchDifference = pitchSpeed * Math.signum(targetPitchDifference);
                }

                this.currentRotation.yaw += targetYawDifference;
                this.currentRotation.pitch += targetPitchDifference;
                break;
            case "Test2":
                float yawSpeed2 = 10.0F;
                float pitchSpeed2 = 10.0F;

                if (Math.abs(targetYawDifference) > yawSpeed2) {
                    targetYawDifference = yawSpeed2 * Math.signum(targetYawDifference);
                }

                if (Math.abs(targetPitchDifference) > pitchSpeed2) {
                    targetPitchDifference = pitchSpeed2 * Math.signum(targetPitchDifference);
                }

                this.currentRotation.yaw += targetYawDifference;
                this.currentRotation.pitch += targetPitchDifference;
                break;
            case "NCP":
                this.currentRotation.yaw = advancedRotation.yaw;
                this.currentRotation.pitch = advancedRotation.pitch;
                break;
            case "Grim1.17":
                this.currentRotation.yaw = advancedRotation.yaw;
                this.currentRotation.pitch = advancedRotation.pitch;
                break;
            case "AAC":
                float yawSpeed3 = 10.0F;
                float pitchSpeed3 = 10.0F;

                if (Math.abs(targetYawDifference) > yawSpeed3) {
                    targetYawDifference = yawSpeed3 * Math.signum(targetYawDifference);
                }

                if (Math.abs(targetPitchDifference) > pitchSpeed3) {
                    targetPitchDifference = pitchSpeed3 * Math.signum(targetPitchDifference);
                }

                this.currentRotation.yaw += targetYawDifference;
                this.currentRotation.pitch += targetPitchDifference;
                break;
            case "Smooth":
                float yawSpeed4 = 10.0F;
                float pitchSpeed4 = 10.0F;

                if (Math.abs(targetYawDifference) > yawSpeed4) {
                    targetYawDifference = yawSpeed4 * Math.signum(targetYawDifference);
                }

                if (Math.abs(targetPitchDifference) > pitchSpeed4) {
                    targetPitchDifference = pitchSpeed4 * Math.signum(targetPitchDifference);
                }

                this.currentRotation.yaw += targetYawDifference;
                this.currentRotation.pitch += targetPitchDifference;
                break;
            case "LockView":
                this.currentRotation.yaw = advancedRotation.yaw;
                this.currentRotation.pitch = advancedRotation.pitch;
                break;
            case "JelloAI":
                // JelloAI rotation handling is done in onTick method
                break;
            case "None":
                this.currentRotation.yaw = mc.player.rotationYaw;
                this.currentRotation.pitch = mc.player.rotationPitch;
                break;
        }

        this.currentRotation.pitch = MathHelper.clamp(this.currentRotation.pitch, -90.0F, 90.0F);
    }

    private void beginAttackRotationIfNeeded() {
        if (!this.attackRotationActive) {
            this.preAttackYaw = mc.player.rotationYaw;
            this.preAttackPitch = mc.player.rotationPitch;
            this.currentRotation.yaw = mc.player.rotationYaw;
            this.currentRotation.pitch = mc.player.rotationPitch;
            this.lastRotation.yaw = mc.player.rotationYaw;
            this.lastRotation.pitch = mc.player.rotationPitch;
            this.attackRotationActive = true;
        }
    }

    private void applyTargetRotation() {
        this.updateRotation();

        if (rotationMode.currentValue.equals("JelloAI") && targetEntity != null) {
            JelloAI.faceEntity(targetEntity);
            JelloAI.updateRotations();

            this.currentRotation.yaw = JelloAI.getCurrentYaw();
            this.currentRotation.pitch = JelloAI.getCurrentPitch();

            this.publishRotations(this.currentRotation.yaw, this.currentRotation.pitch);
        } else if (eventUpdateYaw - mc.player.rotationYaw != 0.0F
                && (rotationMode.currentValue.equals("Test1") || rotationMode.currentValue.equals("Test"))
                && mc.player.ticksExisted % 50 == 0) {
            this.currentRotation.yaw = eventUpdateYaw;
            this.currentRotation.pitch = eventUpdatePitch;
        }

        if (!rotationMode.currentValue.equals("JelloAI") && !rotationMode.currentValue.equals("Grim1.17")) {
            float hSpeed = rotationSpeed.currentValue;
            float vSpeed = rotationSpeed.currentValue;

            Rotation lastCopy = new Rotation(lastRotation.yaw, lastRotation.pitch);
            Rotation currentCopy = new Rotation(currentRotation.yaw, currentRotation.pitch);
            Rotation limit = !useRotationSpeed.currentValue
                    ? currentCopy
                    : RotationUtils.limitAngleChange(lastCopy, currentCopy, hSpeed, vSpeed);

            float[] limitedRotation = new float[] { limit.yaw, limit.pitch };
            float[] oldRots = { mc.player.lastReportedYaw, mc.player.lastReportedPitch };

            currentRotation.yaw = RotationUtils.gcdFix(limitedRotation, oldRots)[0];
            currentRotation.pitch = RotationUtils.gcdFix(limitedRotation, oldRots)[1];

            this.publishRotations(currentRotation.yaw, currentRotation.pitch);
        }

        mc.gameRenderer.getMouseOver(1.0F);
    }

    private void rotateBackToPlayer() {
        boolean silent = this.getBooleanValueFromSettingName("Silent");
        if (!this.attackRotationActive) {
            this.lastRotation.yaw = mc.player.rotationYaw;
            this.lastRotation.pitch = mc.player.rotationPitch;
            this.currentRotation.yaw = mc.player.rotationYaw;
            this.currentRotation.pitch = mc.player.rotationPitch;
            return;
        }

        float backYaw = silent ? mc.player.rotationYaw : this.preAttackYaw;
        float backPitch = MathHelper.clamp(silent ? mc.player.rotationPitch : this.preAttackPitch, -90.0F, 90.0F);

        this.lastRotation.yaw = this.currentRotation.yaw;
        this.lastRotation.pitch = this.currentRotation.pitch;

        float yawDiff = Math.abs(RotationUtils.wrapAngleDifference(this.currentRotation.yaw, backYaw));
        float pitchDiff = Math.abs(backPitch - this.currentRotation.pitch);
        float maxStep = this.rotationSpeed.currentValue;

        if (!this.useRotationSpeed.currentValue
                || rotationMode.currentValue.equals("Grim1.17")
                || rotationMode.currentValue.equals("None")
                || (yawDiff <= maxStep && pitchDiff <= maxStep)) {
            this.currentRotation.yaw = backYaw;
            this.currentRotation.pitch = backPitch;
            if (!silent) {
                mc.player.rotationYaw = backYaw;
                mc.player.rotationPitch = backPitch;
            }
            if (!rotationMode.currentValue.equals("Grim1.17") && !rotationMode.currentValue.equals("None")) {
                this.publishRotations(backYaw, backPitch);
            }
            this.attackRotationActive = false;
            this.pendingAttackAfterRotate = false;
        } else {
            Rotation lastCopy = new Rotation(this.lastRotation.yaw, this.lastRotation.pitch);
            Rotation targetCopy = new Rotation(backYaw, backPitch);
            Rotation limit = RotationUtils.limitAngleChange(lastCopy, targetCopy, maxStep, maxStep);

            float[] limitedRotation = new float[] { limit.yaw, limit.pitch };
            float[] oldRots = { mc.player.lastReportedYaw, mc.player.lastReportedPitch };

            this.currentRotation.yaw = RotationUtils.gcdFix(limitedRotation, oldRots)[0];
            this.currentRotation.pitch = MathHelper.clamp(RotationUtils.gcdFix(limitedRotation, oldRots)[1], -90.0F, 90.0F);
            this.publishRotations(this.currentRotation.yaw, this.currentRotation.pitch);
        }

        mc.gameRenderer.getMouseOver(1.0F);
    }

    private boolean shouldRotateForAttack(boolean nextTickAttack) {
        if (targetData == null || !(targetData.getEntity() instanceof LivingEntity)) {
            return false;
        }

        LivingEntity entity = (LivingEntity) targetData.getEntity();
        if (mc.player.getDistanceToEntityBox(entity) > this.getNumberValueBySettingName("Range")) {
            return false;
        }

        if (this.attackTimer < autoBlock.getCpsTiming(0)) {
            return false;
        }

        if (this.getBooleanValueFromSettingName("Disable on use") && mc.player.isHandActive()) {
            return false;
        }

        if (this.getBooleanValueFromSettingName("Cooldown")) {
            float adjustTicks = nextTickAttack ? 1.0F : 0.0F;
            float cooldown19 = !((double) mc.player.getCooldownPeriod() < 1.26)
                    ? mc.player.getCooledAttackStrength(adjustTicks)
                    : 1.0F;
            if (cooldown19 < this.getNumberValueBySettingName("Cooldown Delay")) {
                return false;
            }
        }

        if (this.getBooleanValueFromSettingName("Perfect Hit")) {
            int maxHurtTime = nextTickAttack ? 3 : 2;
            long elapsedLimit = nextTickAttack ? 850L : 900L;
            if (entity.hurtTime > maxHurtTime && !perfectHitTimer.hasTimeElapsed(elapsedLimit)) {
                return false;
            }
        }

        if (this.getBooleanValueFromSettingName("Raytrace")) {
            boolean throughWalls = this.getBooleanValueFromSettingName("Through walls");
            Rotation idealRot = RotationUtils.getAdvancedRotation(entity, !throughWalls);
            if (idealRot == null) {
                return false;
            }
            List<LivingEntity> rayHits = BlockUtil.rayTraceEntitiesnolastpos(idealRot.yaw, idealRot.pitch, 3.0f, throughWalls);
            if (this.getBooleanValueFromSettingName("RaytraceMultiAttack")) {
                if (rayHits.isEmpty()) {
                    return false;
                }
            } else if (!rayHits.contains(entity)) {
                return false;
            }
        }

        return true;
    }

    /**
     * KillAura always publishes its rotations through RotationManager; its CorrectMovement-gated
     * handlers apply them to the outgoing packet and the movement correction.
     */
    private void publishRotations(float yaw, float pitch) {
        RotationManager.setRotations(yaw, pitch);
    }

    private EntityRayTraceResult rayTraceWithKillAuraRotation(LivingEntity expectedTarget) {
        Entity viewEntity = mc.getRenderViewEntity();
        if (viewEntity == null || mc.world == null || mc.playerController == null || this.currentRotation == null) {
            return null;
        }

        double reach = Math.min(mc.playerController.getBlockReachDistance(), (double) this.getNumberValueBySettingName("Range"));
        if (reach <= 0.0D) {
            return null;
        }

        Vector3d eyes = viewEntity.getEyePosition(1.0F);
        RayTraceResult blockTrace = viewEntity.customPick(reach, 1.0F, this.currentRotation.yaw, this.currentRotation.pitch);
        double maxDistance = reach * reach;
        if (blockTrace != null) {
            maxDistance = blockTrace.getHitVec().squareDistanceTo(eyes);
        }

        Vector3d look = viewEntity.getLookCustom(1.0F, this.currentRotation.yaw, this.currentRotation.pitch);
        Vector3d end = eyes.add(look.x * reach, look.y * reach, look.z * reach);
        AxisAlignedBB searchBox = viewEntity.getBoundingBox().expand(look.scale(reach)).grow(1.0D, 1.0D, 1.0D);
        EntityRayTraceResult entityTrace = ProjectileHelper.rayTraceEntities(
                viewEntity,
                eyes,
                end,
                searchBox,
                this::canRayTraceCombatEntity,
                maxDistance);

        if (entityTrace != null && entityTrace.getEntity() == expectedTarget) {
            mc.objectMouseOver = entityTrace;
            mc.pointedEntity = expectedTarget;
            return entityTrace;
        }

        if (blockTrace != null) {
            mc.objectMouseOver = blockTrace;
            mc.pointedEntity = null;
        }

        return entityTrace;
    }

    private boolean canRayTraceCombatEntity(Entity entity) {
        if (entity.isSpectator() || !entity.canBeCollidedWith()) {
            return false;
        }

        if (entity == Blink.clientPlayerEntity) {
            return false;
        }

        if (entity instanceof PlayerEntity) {
            PlayerEntity player = (PlayerEntity) entity;
            Teams teamsMod = (Teams) Client.getInstance().moduleManager.getModuleByClass(Teams.class);
            boolean removeHitbox = teamsMod != null && teamsMod.isEnabled() && teamsMod.getBooleanValueFromSettingName("RemoveHitbox");
            if (removeHitbox && CombatUtil.arePlayersOnSameTeam(player)) {
                return false;
            }
        }

        return true;
    }

    private void attack() {
        if (this.attackTimer >= autoBlock.getCpsTiming(0)) {
            if (targetData != null && targetData.getEntity() != null) {
                //Entity entity = targetData.getEntity();
                LivingEntity entity = (LivingEntity) targetData.getEntity();
                if (mc.player.getDistanceToEntityBox(entity) <= this.getNumberValueBySettingName("Range")) {
                    boolean canAttack = true;
                    List<LivingEntity> raytracelist = new ArrayList<>();
                    if (this.getBooleanValueFromSettingName("Raytrace")) {
                        //EntityRayTraceResult result = this.rayTraceWithKillAuraRotation(entity);
                        if (this.hitEvent.currentValue || (this.attackOnlyRotate.currentValue && this.pendingAttackAfterRotate)) {
                            raytracelist = BlockUtil.rayTraceEntities(RotationCore.lastYaw, RotationCore.lastPitch, 3.0f, this.getBooleanValueFromSettingName("Through walls"));
                        } else if (rotationMode.currentValue.equals("Grim1.17")) {
                            raytracelist = BlockUtil.rayTraceEntitiesnolastpos(this.currentRotation.yaw, this.currentRotation.pitch, 3.0f, this.getBooleanValueFromSettingName("Through walls"));
                        } else {
                            raytracelist = BlockUtil.rayTraceEntitiesnolastpos(RotationCore.currentYaw, RotationCore.currentPitch, 3.0f, this.getBooleanValueFromSettingName("Through walls"));
                        }

                        if (this.getBooleanValueFromSettingName("RaytraceMultiAttack")) {
                            if (raytracelist.isEmpty()) {
                                canAttack = false;
                            }
                        } else if (!raytracelist.contains(entity)) {
                            canAttack = false;
                        }
                        /*if (result == null || result.getEntity() != entity) {
                            canAttack = false;
                        }*/
                    }

                    if (this.getBooleanValueFromSettingName("Cooldown")) {
                        float cooldown19 = !((double) mc.player.getCooldownPeriod() < 1.26)
                                && this.getBooleanValueFromSettingName("Cooldown")
                                        ? mc.player.getCooledAttackStrength(0.0F)
                                        : 1.0F;
                        boolean var8 = cooldown19 >= this.getNumberValueBySettingName("Cooldown Delay");
                        if (!var8)
                            canAttack = false;
                    }

                    if (this.getBooleanValueFromSettingName("Disable on use")) {
                        // eat use
                        if (mc.player.isHandActive())
                            canAttack = false;
                    }

                    if(this.getBooleanValueFromSettingName("Perfect Hit")) {
                        if (canAttack) {
                            canAttack = (entity.hurtTime <= 2 || perfectHitTimer.hasTimeElapsed(900));
                        }
                    }

                    if (canAttack) {
                        Criticals criticals = (Criticals) Client.getInstance().moduleManager
                                .getModuleByClass(Criticals.class);
                        if (criticals != null && criticals.isEnabled()
                                && criticals.getModWithTypeSetToName() instanceof LegitCriticals legitCriticals
                                && legitCriticals.isEnabled() && legitCriticals.shouldDelayAttack(entity)) {
                            canAttack = false;
                        }
                    }

                    if (canAttack) {
                        // Existing attack code
                        if (autoBlock.isBlocking()
                                && !"Prediction".equals(this.getStringSettingValueByName("Autoblock Mode"))) {
                            autoBlock.stopAutoBlock();
                        }
                        
                        if (grimkeepsprinttest.getCurrentValue()) {
                            if (grimksm.getCurrentValue().equals("Swing")) {
                                this.swingHand();
                            } else if (grimksm.getCurrentValue().equals("HandChange")) {
                                mc.getConnection().sendPacket(new CHeldItemChangePacket((mc.player.inventory.currentItem + 1) % 9));
                                mc.getConnection().sendPacket(new CHeldItemChangePacket(mc.player.inventory.currentItem));
                            }
                        }

                        if (rotationMode.currentValue.equals("Grim1.17")) {
                            mc.getConnection().sendPacket(new CPlayerPacket.PositionRotationPacket(mc.player.getPosX(),mc.player.getPosY(),mc.player.getPosZ(),currentRotation.yaw,currentRotation.pitch,mc.player.onGround));
                            //mc.getConnection().sendPacket(new CPlayerPacket.PositionRotationPacket(mc.player.getPosX(),mc.player.getPosY(),mc.player.getPosZ(),mc.player.rotationYaw,mc.player.rotationPitch,mc.player.onGround));
                        }

                        if (ViaLoadingBase.getInstance().getTargetVersion().olderThanOrEqualTo(ProtocolVersion.v1_8)) {
                            if (this.getBooleanValueFromSettingName("Raytrace") && this.getBooleanValueFromSettingName("RaytraceMultiAttack")) {
                                for (LivingEntity entitys : raytracelist) {
                                    this.swingHand();
                                    mc.playerController.attackEntity(mc.player, entitys);
                                }
                            } else {
                                this.swingHand();
                                mc.playerController.attackEntity(mc.player, entity);
                            }
                        } else {
                            if (this.getBooleanValueFromSettingName("Raytrace") && this.getBooleanValueFromSettingName("RaytraceMultiAttack")) {
                                for (LivingEntity entitys : raytracelist) {
                                    mc.playerController.attackEntity(mc.player, entitys);
                                    this.swingHand();
                                }
                            } else {
                                mc.playerController.attackEntity(mc.player, entity);
                                this.swingHand();
                            }
                        }

                        if (rotationMode.currentValue.equals("Grim1.17")) {
                            //mc.getConnection().sendPacket(new CPlayerPacket.PositionRotationPacket(mc.player.getPosX(),mc.player.getPosY(),mc.player.getPosZ(),currentRotation.yaw,currentRotation.pitch,mc.player.onGround));
                            mc.getConnection().sendPacket(new CPlayerPacket.PositionRotationPacket(mc.player.getPosX(),mc.player.getPosY(),mc.player.getPosZ(),mc.player.rotationYaw,mc.player.rotationPitch,mc.player.onGround));
                        }

                        // Record successful hit for JelloAI
                        if (rotationMode.currentValue.equals("JelloAI")) {
                            boolean wasMoving = MovementUtil.isMoving();
                            lastAttackEntity = entity;
                            lastAttackTime = System.currentTimeMillis();
                            lastAttackWasMoving = wasMoving;
                        }

                        // Rest of existing attack code
                        this.attackTimer = 0;

                        perfectHitTimer.reset();

                        isActive = true;

                        if (this.getStringSettingValueByName("Mode").equals("Multi2")) {
                            this.attackDelay++;
                        }
                    } else if (rotationMode.currentValue.equals("JelloAI")) {
                        // Record miss for JelloAI
                        JelloAI.recordMiss(entity);
                    }
                }
            }
        }
    }

    private void swingHand() {
        switch (this.noSwingMode.getCurrentValue()) {
            case "Grim":
                break;
            case "Spoof":
                // packet only: the server still sees the swing, the local arm never animates
                mc.getConnection().sendPacket(new CAnimateHandPacket(Hand.MAIN_HAND));
                break;
            default:
                mc.player.swingArm(Hand.MAIN_HAND);
        }
    }

    @EventTarget
    public void onReceivePacket(EventReceivePacket event) {
        if (this.predictionAutoBlock != null
                && event.packet instanceof SAnimateHandPacket animate
                && (animate.getAnimationType() == 0 || animate.getAnimationType() == 3)) {
            this.predictionAutoBlock.recordSwing(animate.getEntityID());
        }

        // Handle hit detection for JelloAI learning
        if (rotationMode.currentValue.equals("JelloAI") && lastAttackEntity != null &&
                System.currentTimeMillis() - lastAttackTime < 500) {

            if (event.packet instanceof SEntityStatusPacket packet) {
                // Check if this is a hit confirmation packet (status 2 = hurt)
                if (packet.getOpCode() == 2) {
                    Entity hitEntity = packet.getEntity(mc.world);

                    // If this is the entity we just attacked, record the hit
                    if (hitEntity != null && hitEntity.equals(lastAttackEntity)) {
                        JelloAI.recordHit(hitEntity, lastAttackWasMoving);
                        lastAttackEntity = null; // Reset to avoid duplicate recordings
                    }
                }
            }
        }
    }

    private void updatePredictionAutoBlock() {
        if (this.predictionAutoBlock == null) {
            return;
        }

        Entity selected = targetData != null ? targetData.getEntity() : targetEntity;
        this.predictionAutoBlock.tick(selected instanceof LivingEntity ? (LivingEntity) selected : null);
    }
}
