package net.minecraft.client.entity.player;

import com.google.common.collect.Lists;
import com.mentalfrostbyte.jello.event.impl.game.world.EventPushBlock;
import com.mentalfrostbyte.jello.event.impl.player.EventLivingUpdate;
import com.mentalfrostbyte.jello.event.impl.player.EventUpdate;
import com.mentalfrostbyte.jello.event.impl.player.EventSprint;
import com.mentalfrostbyte.jello.event.impl.player.action.EventUpdatePlayerActionState;
import com.mentalfrostbyte.jello.event.impl.player.movement.EventMove;
import com.mentalfrostbyte.jello.event.impl.player.movement.EventMoveMath;
import com.mentalfrostbyte.jello.event.impl.player.movement.EventMovePacketAfter;
import com.mentalfrostbyte.jello.event.impl.player.movement.EventSlowDown;
import com.mentalfrostbyte.jello.event.impl.player.movement.EventMotion;
import com.mentalfrostbyte.jello.gui.base.JelloPortal;
import com.mentalfrostbyte.jello.util.game.player.rotation.RotationCore;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import net.minecraft.block.BlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.audio.*;
import net.minecraft.client.gui.screen.*;
import net.minecraft.client.gui.screen.inventory.ContainerScreen;
import net.minecraft.client.network.play.ClientPlayNetHandler;
import net.minecraft.client.util.ClientRecipeBook;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.IJumpingMount;
import net.minecraft.entity.MoverType;
import net.minecraft.entity.Pose;
import net.minecraft.entity.SneakMovementDebug;
import net.minecraft.entity.ModernMovementPhysics;
import net.minecraft.entity.item.BoatEntity;
import net.minecraft.entity.item.minecart.AbstractMinecartEntity;
import net.minecraft.inventory.EquipmentSlotType;
import net.minecraft.item.ElytraItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.network.datasync.DataParameter;
import net.minecraft.network.play.client.*;
import net.minecraft.particles.ParticleTypes;
import net.minecraft.potion.Effect;
import net.minecraft.potion.EffectInstance;
import net.minecraft.potion.Effects;
import net.minecraft.stats.StatisticsManager;
import net.minecraft.tags.FluidTags;
import net.minecraft.tileentity.*;
import net.minecraft.util.*;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.shapes.ISelectionContext;
import net.minecraft.util.math.shapes.VoxelShape;
import net.minecraft.util.math.vector.Vector2f;
import net.minecraft.util.math.vector.Vector3d;
import net.minecraft.util.text.ITextComponent;
import team.sdhq.eventBus.EventBus;

import javax.annotation.Nullable;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

public class ClientPlayerEntity extends AbstractClientPlayerEntity {
    public final ClientPlayNetHandler connection;
    private final StatisticsManager stats;
    private final ClientRecipeBook recipeBook;
    private final List<IAmbientSoundHandler> ambientSoundHandlers = Lists.newArrayList();
    private int permissionLevel = 0;

    /**
     * The last X position which was transmitted to the server, used to determine
     * when the X position changes and needs
     * to be re-trasmitted
     */
    public double lastReportedPosX;

    /**
     * The last Y position which was transmitted to the server, used to determine
     * when the Y position changes and needs
     * to be re-transmitted
     */
    public double lastReportedPosY;

    /**
     * The last Z position which was transmitted to the server, used to determine
     * when the Z position changes and needs
     * to be re-transmitted
     */
    public double lastReportedPosZ;

    /**
     * The last yaw value which was transmitted to the server, used to determine
     * when the yaw changes and needs to be
     * re-transmitted
     */
    public float lastReportedYaw;

    /**
     * The last pitch value which was transmitted to the server, used to determine
     * when the pitch changes and needs to
     * be re-transmitted
     */
    public float lastReportedPitch;
    /**
     * The yaw/pitch actually used by the most recent movement packet
     * (after EventMotion / silent-rotation modules have resolved it).
     * Used to keep the 1.21+ USE_ITEM rotation in sync with the movement
     * stream the server and ViaVersion actually see.
     */
    private float serverRotationYaw;
    private float serverRotationPitch;
    private boolean serverRotationInitialized;
    private boolean prevOnGround;
    private boolean prevHorizontalCollision;

    /** 放置角度反算值和 C03 角度的差在这个范围内（度）就视为同一个角度 */
    private static final float PLACEMENT_ROTATION_EPSILON = 0.05F;

    /**
     * 1.8.x RotationPlace consistency state. The 1.8.9 block-placement packet
     * (C08 via CPlayerTryUseItemOnBlockPacket) carries no yaw/pitch, so Grim
     * derives the placement look direction from the C03 flying packet that
     * follows it. Silent-rotation modules change the EventMotion yaw/pitch
     * after {@code Minecraft.runTick} computed the placement ray trace, which
     * makes that C03 disagree with the placement's hit vector. When a
     * placement is recorded this tick, the movement packet is forced back to
     * the rotation that actually produced the placement (reconstructed from
     * the eye position and the hit point), matching vanilla 1.8.9 where the
     * C03 always carries the look direction used for the placement.
     */
    private boolean hasPendingPlacementRotation;
    private float pendingPlacementYaw;
    private float pendingPlacementPitch;
    /** 这次放置用的是上一个 C03 的位置和角度（Strict Predict）：C08 之前那个 C03 已经对上了 */
    private boolean pendingPlacementFromReported;
    private boolean isCrouching;
    private boolean clientSneakState;

    /**
     * the last sprinting state sent to the server
     */
    public boolean serverSprintState;

    /**
     * Remaining ticks during which the sprint-start logic must not re-acquire
     * sprint. Set by {@link PlayerEntity} when an attack runs with AutoSprint's
     * KeepSprint disabled, so the attack's {@code setSprinting(false)} survives
     * until {@link #sendSprintingPacket()} flushes STOP_SPRINTING. Without this,
     * an attack processed before {@code livingTick} (manual click / EventPlace)
     * is undone in the same tick and the KeepSprint toggle has no effect.
     */
    private int sprintSuppressionTicks;

    /**
     * Reset to 0 every time position is sent to the server, used to send periodic
     * updates every 20 ticks even when the
     * player is not moving.
     */
    private int positionUpdateTicks;
    private boolean hasValidHealth;
    private String serverBrand;
    public MovementInput movementInput;
    protected final Minecraft mc;
    protected int sprintToggleTimer;
    public int sprintingTicksLeft;
    public float renderArmYaw;
    public float renderArmPitch;
    public float prevRenderArmYaw;
    public float prevRenderArmPitch;
    private int horseJumpPowerCounter;
    public float horseJumpPower;
    public float timeInPortal;
    public float prevTimeInPortal;
    private boolean handActive;
    private Hand activeHand;
    private boolean rowingBoat;
    private boolean autoJumpEnabled = true;
    private int autoJumpTime;
    private boolean wasFallFlying;
    private int counterInWater;
    private boolean showDeathScreen = true;

    public ClientPlayerEntity(Minecraft mc, ClientWorld world, ClientPlayNetHandler connection, StatisticsManager stats,
            ClientRecipeBook recipeBook, boolean clientSneakState, boolean clientSprintState) {
        super(world, connection.getGameProfile());
        this.mc = mc;
        this.connection = connection;
        this.stats = stats;
        this.recipeBook = recipeBook;
        this.clientSneakState = clientSneakState;
        this.serverSprintState = clientSprintState;
        this.ambientSoundHandlers.add(new UnderwaterAmbientSoundHandler(this, mc.getSoundHandler()));
        this.ambientSoundHandlers.add(new BubbleColumnAmbientSoundHandler(this));
        this.ambientSoundHandlers.add(new BiomeSoundHandler(this, mc.getSoundHandler(), world.getBiomeManager()));
    }

    /**
     * Called when the entity is attacked.
     */
    public boolean attackEntityFrom(DamageSource source, float amount) {
        return false;
    }

    /**
     * Heal living entity (param: amount of half-hearts)
     */
    public void heal(float healAmount) {
    }

    public boolean startRiding(Entity entityIn, boolean force) {
        if (!super.startRiding(entityIn, force)) {
            return false;
        } else {
            if (entityIn instanceof AbstractMinecartEntity) {
                this.mc.getSoundHandler()
                        .play(new RidingMinecartTickableSound(this, (AbstractMinecartEntity) entityIn));
            }

            if (entityIn instanceof BoatEntity) {
                this.prevRotationYaw = entityIn.rotationYaw;
                this.rotationYaw = entityIn.rotationYaw;
                this.setRotationYawHead(entityIn.rotationYaw);
            }

            return true;
        }
    }

    public void dismount() {
        super.dismount();
        this.rowingBoat = false;
    }

    public void pushOutOfBlocks(double x, double y, double z) {
        if (ModernMovementPhysics.shouldUseGrimVanillaMovement()) {
            super.pushOutOfBlocks(x, y, z);
            return;
        }

        EventPushBlock eventPushBlock = new EventPushBlock();
        EventBus.call(eventPushBlock);
        if (!eventPushBlock.cancelled) {
            super.pushOutOfBlocks(x, y, z);
        }
    }

    /**
     * Gets the current pitch of the entity.
     */
    public float getPitch(float partialTicks) {
        return this.rotationPitch;
    }

    /**
     * Gets the current yaw of the entity
     */
    public float getYaw(float partialTicks) {
        return this.isPassenger() ? super.getYaw(partialTicks) : this.rotationYaw;
    }

    public float getServerRotationYaw() {
        return this.serverRotationInitialized ? this.serverRotationYaw : this.rotationYaw;
    }

    public float getServerRotationPitch() {
        return this.serverRotationInitialized ? this.serverRotationPitch : this.rotationPitch;
    }

    /**
     * 1.21+ USE_ITEM packets carry yaw/pitch on the wire. The vanilla 1.21.x
     * client takes them straight from the player's current rotation and Grim
     * requires them to match the server-side rotation (last movement rotation,
     * exact float bits). This 1.16.4 client still sends the hand-only packet,
     * so ViaVersion derives the USE_ITEM rotation from the serverbound
     * movement stream. When the rotation the movement stream will report next
     * differs from the rotation the server last confirmed, flush a
     * rotation-only movement packet first so both the server and ViaVersion
     * see the same value the USE_ITEM will carry.
     *
     * <p>No packet is sent while the resolved rotation equals
     * {@link #lastReportedYaw}/{@link #lastReportedPitch}; standing still
     * without turning therefore produces no extra traffic.
     */
    public void sendPreUseItemRotation() {
        if (this.connection == null) {
            return;
        }

        ProtocolVersion target = JelloPortal.getVersion();
        if (target == null || target.olderThan(ProtocolVersion.v1_21)) {
            return;
        }

        float yaw;
        float pitch;
        boolean visualChanged = this.rotationYaw != this.lastReportedYaw
                || this.rotationPitch != this.lastReportedPitch;
        if (visualChanged) {
            // The player turned since the last reported rotation: the upcoming
            // movement packet (modules off) will carry the current visual value.
            yaw = this.rotationYaw;
            pitch = this.rotationPitch;
        } else if (this.serverRotationInitialized
                && (this.serverRotationYaw != this.rotationYaw
                || this.serverRotationPitch != this.rotationPitch)) {
            // Silent rotation: the movement stream is deliberately diverged
            // from the visual rotation; USE_ITEM must follow the stream.
            yaw = this.serverRotationYaw;
            pitch = this.serverRotationPitch;
        } else {
            return;
        }

        if (yaw == this.lastReportedYaw && pitch == this.lastReportedPitch) {
            return;
        }

        this.connection.sendPacket(new CPlayerPacket.RotationPacket(yaw, pitch, this.onGround));
        this.lastReportedYaw = yaw;
        this.lastReportedPitch = pitch;
        com.mentalfrostbyte.jello.util.game.network.UseItemRotationDebug.logPreUseFlush(this, yaw, pitch);
    }

    public int getPositionUpdateTicks() {
        return this.positionUpdateTicks;
    }

    /**
     * Records the look rotation implied by a 1.8.x block-placement hit vector.
     * Called from {@code PlayerController.sendUseItemOnBlockPacket} at the
     * moment the placement packet is created, using the same eye position the
     * client-side ray trace used. The rotation is reconstructed from
     * eye -> hit point, so it is the rotation the placement actually used
     * whether the hit came from the vanilla crosshair ray or a module's
     * silent-rotation ray.
     */
    public void recordBlockPlacementRotation(Vector3d hitPoint) {
        if (hitPoint == null) {
            return;
        }

        Vector3d eye = this.getEyePosition(1.0F);
        double dx = hitPoint.x - eye.x;
        double dy = hitPoint.y - eye.y;
        double dz = hitPoint.z - eye.z;
        if (dx == 0.0D && dy == 0.0D && dz == 0.0D) {
            return;
        }

        this.pendingPlacementYaw = MathHelper.wrapDegrees(
                (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0D));
        this.pendingPlacementPitch = MathHelper.wrapDegrees(
                (float) (-Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)))));
        this.hasPendingPlacementRotation = true;

        double rx = hitPoint.x - this.lastReportedPosX;
        double ry = hitPoint.y - (this.lastReportedPosY + (double) this.getEyeHeight());
        double rz = hitPoint.z - this.lastReportedPosZ;
        float reportedYaw = (float) (Math.toDegrees(Math.atan2(rz, rx)) - 90.0D);
        float reportedPitch = (float) (-Math.toDegrees(Math.atan2(ry, Math.sqrt(rx * rx + rz * rz))));
        this.pendingPlacementFromReported =
                Math.abs(MathHelper.wrapDegrees(reportedYaw - this.lastReportedYaw)) <= PLACEMENT_ROTATION_EPSILON
                        && Math.abs(reportedPitch - this.lastReportedPitch) <= PLACEMENT_ROTATION_EPSILON;
    }

    /** Debug-only view of the last recorded 1.8.x placement rotation. */
    public float getPendingPlacementYaw() {
        return this.pendingPlacementYaw;
    }

    /** Debug-only view of the last recorded 1.8.x placement rotation. */
    public float getPendingPlacementPitch() {
        return this.pendingPlacementPitch;
    }

    /**
     * Called to update the entity's position/logic.
     */
    public void tick() {
        if (!ModernMovementPhysics.shouldUseGrimVanillaMovement()) {
            EventUpdate updateEvent = new EventUpdate();
            EventBus.call(updateEvent);

            if (updateEvent.cancelled) {
                return;
            }
        }

        if (this.world.isBlockLoaded(new BlockPos(this.getPosX(), 0.0D, this.getPosZ()))) {
            super.tick();
            boolean sentPlayerInput = CPlayerInputPacket.sendPlayerInput(this);
            SneakMovementDebug.capturePlayerInput(this, sentPlayerInput);

            if (this.isPassenger()) {
                this.connection.flushLegacyWindowClicks();
                this.connection.sendPacket(new CPlayerPacket.RotationPacket(this.rotationYaw, this.rotationPitch, this.onGround));
                if (!sentPlayerInput) {
                    this.connection.sendPacket(new CInputPacket(this.moveStrafing, this.moveForward, this.movementInput.jump, this.movementInput.sneaking));
                }
                Entity entity = this.getLowestRidingEntity();
                if (entity != this && entity.canPassengerSteer()) {
                    this.connection.sendPacket(new CMoveVehiclePacket(entity));
                    if (ModernMovementPhysics.shouldUseVanilla1_21MovementPhysics()) {
                        this.sendSprintingPacket();
                    }
                }
            } else {
                this.onUpdateWalkingPlayer();
            }

            SneakMovementDebug.logTick(this);

            for (IAmbientSoundHandler iambientsoundhandler : this.ambientSoundHandlers) {
                iambientsoundhandler.tick();
            }
        }
    }

    public float getDarknessAmbience() {
        for (IAmbientSoundHandler iambientsoundhandler : this.ambientSoundHandlers) {
            if (iambientsoundhandler instanceof BiomeSoundHandler) {
                return ((BiomeSoundHandler) iambientsoundhandler).getDarknessAmbienceChance();
            }
        }

        return 0.0F;
    }

    /**
     * called every tick when the player is on foot. Performs all the things that
     * normally happen during movement.
     */
    protected void onUpdateWalkingPlayer() {
        this.sendMovementPackets();
    }

    private void sendMovementPackets() {
        AxisAlignedBB bounds = this.getBoundingBox();
        boolean vanillaMovement = ModernMovementPhysics.shouldUseGrimVanillaMovement();
        EventMotion event = null;
        double x = this.getPosX();
        double y = bounds.minY;
        double z = this.getPosZ();
        float yaw = this.rotationYaw;
        float pitch = this.rotationPitch;
        boolean onGround = this.onGround;
        boolean horizontalCollision = this.collidedHorizontally;
        final ProtocolVersion targetVersion = JelloPortal.getVersion();
        final boolean isLegacy = targetVersion != null && targetVersion.equalTo(ProtocolVersion.v1_8);

        if (!vanillaMovement) {
            event = new EventMotion(x, y, z, yaw, pitch, onGround);
            EventBus.call(event);
            if (event.cancelled)
                return;

            x = event.getX();
            y = event.getY();
            z = event.getZ();
            yaw = event.getYaw();
            pitch = event.getPitch();
            onGround = event.isOnGround();
        }

        if (isLegacy && this.hasPendingPlacementRotation) {
            // The 1.8.9 C08 carries no yaw/pitch; Grim checks the placement
            // against the following C03. Silent-rotation modules may have
            // diverged the EventMotion rotation from the ray that produced the
            // placement, so this tick's C03 is forced back to the placement's
            // true rotation (eye -> hit point).
            if (this.pendingPlacementFromReported) {
                // 放置用的是上一个 C03 的位置和角度（Strict Predict）：只把 pitch 保持在上一个 C03，
                // yaw 不动，这一 tick 的移动是按这个 yaw 做的 movefix。Grim 1.8 会试「lastYaw + 当前 pitch」。
                pitch = this.lastReportedPitch;
                RotationCore.lastPitch = pitch;
            } else {
                // 差值在查表/浮点误差以内时，放置射线本来就是用这个角度打的，保留原角度，不换成反算出的近似值。
                // 需要覆盖时把 yaw 展开到当前 yaw 的连续区间：反算值是 wrapDegrees 过的，
                // 直接用会在 |yaw| > 180 时让 yaw 跳 ±360°，下一 tick 再跳回来。
                float yawDelta = MathHelper.wrapDegrees(this.pendingPlacementYaw - yaw);
                if (Math.abs(yawDelta) > PLACEMENT_ROTATION_EPSILON
                        || Math.abs(this.pendingPlacementPitch - pitch) > PLACEMENT_ROTATION_EPSILON) {
                    yaw += yawDelta;
                    pitch = this.pendingPlacementPitch;
                }
            }

            this.hasPendingPlacementRotation = false;
        }

        this.serverRotationYaw = yaw;
        this.serverRotationPitch = pitch;
        this.serverRotationInitialized = true;
        boolean viaMovementSuppressed = com.mentalfrostbyte.jello.util.game.network.ViaNetworkDiagnostics
                .shouldSuppressMovementPackets();

        if (!viaMovementSuppressed && isLegacy && this.isCurrentViewEntity()) {
            // 1.8.9 vanilla sends click-window packets in runTick before the
            // world tick emits C03. Flush the deferred 1.8.x clicks here so the
            // wire order is always click window -> C03, never C03 -> click
            // window -> transaction.
            this.connection.flushLegacyWindowClicks();
        }

        this.sendSprintingPacket();

        this.sendSneakingPacket();

        if (viaMovementSuppressed) {
            // The Netty event loop is still draining an initial-join backlog.
            // Do not queue another movement packet that would only flush later
            // as a burst (Grim Timer / TimerLimit); the next non-backlogged
            // tick sends a fresh position instead.
            this.positionUpdateTicks = 0;
            SneakMovementDebug.captureMovementPacketType("suppressed");
        } else if (this.isCurrentViewEntity()) {
            double deltaX = x - this.lastReportedPosX;
            double deltaY = y - this.lastReportedPosY;
            double deltaZ = z - this.lastReportedPosZ;

            double deltaYaw = yaw - this.lastReportedYaw;
            double deltaPitch = pitch - this.lastReportedPitch;

            ++this.positionUpdateTicks;

            final double minimumMovement = targetVersion.newerThanOrEqualTo(ProtocolVersion.v1_18_2) ? 4.0E-8D
                    : 9.0E-4D;
            final int positionPacketInterval = ModernMovementPhysics.getPositionPacketInterval(isLegacy);

            boolean posMoved = deltaX * deltaX + deltaY * deltaY + deltaZ * deltaZ > minimumMovement
                    || this.positionUpdateTicks >= positionPacketInterval;
            boolean rotMoved = deltaYaw != 0.0D || deltaPitch != 0.0D;
            boolean horizontalCollisionChanged = ModernMovementPhysics.shouldUseMovementFlags()
                    && this.prevHorizontalCollision != horizontalCollision;
            boolean sentRotation = false;

            if (this.isPassenger()) {
                Vector3d vector3d = this.getMotion();
                this.connection.sendPacket(
                        new CPlayerPacket.PositionRotationPacket(vector3d.x, -999.0, vector3d.z, yaw, pitch, onGround));
                sentRotation = true;
                posMoved = false;
            } else if (posMoved && rotMoved) {
                this.connection.sendPacket(new CPlayerPacket.PositionRotationPacket(x, y, z, yaw, pitch, onGround));
                sentRotation = true;
            } else if (posMoved) {
                this.connection.sendPacket(new CPlayerPacket.PositionPacket(x, y, z, onGround));
            } else if (rotMoved) {
                this.connection.sendPacket(new CPlayerPacket.RotationPacket(yaw, pitch, onGround));
                sentRotation = true;
            } else if (this.prevOnGround != onGround || horizontalCollisionChanged || isLegacy) {
                this.connection.sendPacket(new CPlayerPacket(onGround));
            }

            String packetType = this.isPassenger() ? "position-rotation(vehicle)"
                    : posMoved && rotMoved ? "position-rotation"
                    : posMoved ? "position"
                    : rotMoved ? "rotation"
                    : this.prevOnGround != onGround || horizontalCollisionChanged || isLegacy ? "status-only"
                    : "none";
            SneakMovementDebug.captureMovementPacketType(packetType);
            ClientPlayNetHandler.PacketOrderDebug189.logMovement(
                    "ClientPlayerEntity.sendMovementPackets",
                    packetType,
                    posMoved,
                    sentRotation,
                    yaw, pitch, onGround,
                    this.rotationYaw, this.rotationPitch,
                    event == null ? yaw : event.getYaw(),
                    event == null ? pitch : event.getPitch(),
                    this.lastReportedYaw, this.lastReportedPitch,
                    this.serverRotationYaw, this.serverRotationPitch);

            if (sentRotation) {
                com.mentalfrostbyte.jello.util.game.network.UseItemRotationDebug.logMovementPacket(
                        this, "rotation-carrying", yaw, pitch, true);
            } else {
                String type = posMoved ? "position-only"
                        : (this.prevOnGround != onGround || horizontalCollisionChanged || isLegacy ? "status-only" : "none");
                com.mentalfrostbyte.jello.util.game.network.UseItemRotationDebug.logMovementPacket(
                        this, type, yaw, pitch, false);
            }

            if (!vanillaMovement) {
                EventBus.call(new EventMovePacketAfter());
            }

            if (posMoved) {
                this.lastReportedPosX = x;
                this.lastReportedPosY = y;
                this.lastReportedPosZ = z;
                this.positionUpdateTicks = 0;
            }

            if (rotMoved) {
                this.lastReportedYaw = yaw;
                this.lastReportedPitch = pitch;
            }

            this.prevOnGround = onGround;
            this.prevHorizontalCollision = horizontalCollision;
            this.autoJumpEnabled = this.mc.gameSettings.autoJump;
        }

        if (!vanillaMovement) {
            for (Runnable runnable : event.getRunnableList()) {
                runnable.run();
            }

            event.postUpdate();
            EventBus.call(event);
        }
    }

    private void sendSneakingPacket() {
        // Vanilla (all target eras) reports the raw shift key: 1.16.4
        // sendSneakingPacket uses isSneaking(), 1.21.x sendShiftKeyState uses
        // input.keyPresses.shift(). Both stay true while airborne; the old
        // onGround/flight-only gate dropped the shift action mid-air and made
        // Grim predict unslowed air movement against the client's 0.3 sneak
        // slowdown (Simulation on any direction key).
        boolean flag3 = this.isSneaking();

        if (flag3 != this.clientSneakState) {
            CEntityActionPacket.Action centityactionpacket$action1 = flag3 ? CEntityActionPacket.Action.PRESS_SHIFT_KEY
                    : CEntityActionPacket.Action.RELEASE_SHIFT_KEY;
            this.connection.sendPacket(new CEntityActionPacket(this, centityactionpacket$action1));
            this.clientSneakState = flag3;
        }
    }

    public void sendSprintingPacket() {
        boolean flag = this.isSprinting();

        if (flag != this.serverSprintState) {
            CEntityActionPacket.Action centityactionpacket$action = flag ? CEntityActionPacket.Action.START_SPRINTING
                    : CEntityActionPacket.Action.STOP_SPRINTING;
            this.connection.sendPacket(new CEntityActionPacket(this, centityactionpacket$action));
            this.serverSprintState = flag;
        }
    }

    public boolean drop(boolean p_225609_1_) {
        CPlayerDiggingPacket.Action cplayerdiggingpacket$action = p_225609_1_
                ? CPlayerDiggingPacket.Action.DROP_ALL_ITEMS
                : CPlayerDiggingPacket.Action.DROP_ITEM;
        this.connection
                .sendPacket(new CPlayerDiggingPacket(cplayerdiggingpacket$action, BlockPos.ZERO, Direction.DOWN));
        return this.inventory.decrStackSize(this.inventory.currentItem,
                p_225609_1_ && !this.inventory.getCurrentItem().isEmpty() ? this.inventory.getCurrentItem().getCount()
                        : 1) != ItemStack.EMPTY;
    }

    /**
     * Sends a chat message from the player.
     */
    public void sendChatMessage(String message) {
        this.connection.sendPacket(new CChatMessagePacket(message));
    }

    public void swingArm(Hand hand) {
        super.swingArm(hand);
        this.connection.sendPacket(new CAnimateHandPacket(hand));
    }

    public void respawnPlayer() {
        this.connection.sendPacket(new CClientStatusPacket(CClientStatusPacket.State.PERFORM_RESPAWN));
    }

    /**
     * Deals damage to the entity. This will take the armor of the entity into
     * consideration before damaging the health
     * bar.
     */
    protected void damageEntity(DamageSource damageSrc, float damageAmount) {
        if (!this.isInvulnerableTo(damageSrc)) {
            this.setHealth(this.getHealth() - damageAmount);
        }
    }

    /**
     * set current crafting inventory back to the 2x2 square
     */
    public void closeScreen() {
        this.connection.sendPacket(new CCloseWindowPacket(this.openContainer.windowId));
        this.closeScreenAndDropStack();
    }

    public void closeScreenAndDropStack() {
        this.inventory.setItemStack(ItemStack.EMPTY);
        super.closeScreen();
        this.mc.displayGuiScreen((Screen) null);
    }

    /**
     * Updates health locally.
     */
    public void setPlayerSPHealth(float health) {
        if (this.hasValidHealth) {
            float f = this.getHealth() - health;

            if (f <= 0.0F) {
                this.setHealth(health);

                if (f < 0.0F) {
                    this.hurtResistantTime = 10;
                }
            } else {
                this.lastDamage = f;
                this.setHealth(this.getHealth());
                this.hurtResistantTime = 20;
                this.damageEntity(DamageSource.GENERIC, f);
                this.maxHurtTime = 10;
                this.hurtTime = this.maxHurtTime;
            }
        } else {
            this.setHealth(health);
            this.hasValidHealth = true;
        }
    }

    /**
     * Sends the player's abilities to the server (if there is one).
     */
    public void sendPlayerAbilities() {
        this.connection.sendPacket(new CPlayerAbilitiesPacket(this.abilities));
    }

    /**
     * returns true if this is an EntityPlayerSP, or the logged in player.
     */
    public boolean isUser() {
        return true;
    }

    public boolean hasStoppedClimbing() {
        return !this.abilities.isFlying && super.hasStoppedClimbing();
    }

    public boolean func_230269_aK_() {
        return !this.abilities.isFlying && super.func_230269_aK_();
    }

    public boolean getMovementSpeed() {
        return !this.abilities.isFlying && super.getMovementSpeed();
    }

    protected void sendHorseJump() {
        this.connection.sendPacket(new CEntityActionPacket(this, CEntityActionPacket.Action.START_RIDING_JUMP,
                MathHelper.floor(this.getHorseJumpPower() * 100.0F)));
    }

    public void sendHorseInventory() {
        this.connection.sendPacket(new CEntityActionPacket(this, CEntityActionPacket.Action.OPEN_INVENTORY));
    }

    /**
     * Sets the brand of the currently connected server. Server brand information is
     * sent over the {@code MC|Brand}
     * plugin channel, and is used to identify modded servers in crash reports.
     */
    public void setServerBrand(String brand) {
        this.serverBrand = brand;
    }

    /**
     * Gets the brand of the currently connected server. May be null if the server
     * hasn't yet sent brand information.
     * Server brand information is sent over the {@code MC|Brand} plugin channel,
     * and is used to identify modded servers
     * in crash reports.
     */
    public String getServerBrand() {
        return this.serverBrand;
    }

    public StatisticsManager getStats() {
        return this.stats;
    }

    public ClientRecipeBook getRecipeBook() {
        return this.recipeBook;
    }

    public void removeRecipeHighlight(IRecipe<?> recipe) {
        if (this.recipeBook.isNew(recipe)) {
            this.recipeBook.markSeen(recipe);
            this.connection.sendPacket(new CMarkRecipeSeenPacket(recipe));
        }
    }

    protected int getPermissionLevel() {
        return this.permissionLevel;
    }

    public void setPermissionLevel(int permissionLevel) {
        this.permissionLevel = permissionLevel;
    }

    public void sendStatusMessage(ITextComponent chatComponent, boolean actionBar) {
        if (actionBar) {
            this.mc.ingameGUI.setOverlayMessage(chatComponent, false);
        } else {
            this.mc.ingameGUI.getChatGUI().printChatMessage(chatComponent);
        }
    }

    private void setPlayerOffsetMotion(double x, double z) {
        BlockPos blockpos = new BlockPos(x, this.getPosY(), z);

        if (this.shouldBlockPushPlayer(blockpos)) {
            double d0 = x - (double) blockpos.getX();
            double d1 = z - (double) blockpos.getZ();
            Direction direction = null;
            double d2 = Double.MAX_VALUE;
            Direction[] adirection = new Direction[] { Direction.WEST, Direction.EAST, Direction.NORTH,
                    Direction.SOUTH };

            for (Direction direction1 : adirection) {
                double d3 = direction1.getAxis().getCoordinate(d0, 0.0D, d1);
                double d4 = direction1.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1.0D - d3 : d3;

                if (d4 < d2 && !this.shouldBlockPushPlayer(blockpos.offset(direction1))) {
                    d2 = d4;
                    direction = direction1;
                }
            }

            if (direction != null) {
                Vector3d vector3d = this.getMotion();

                if (direction.getAxis() == Direction.Axis.X) {
                    this.setMotion(0.1D * (double) direction.getXOffset(), vector3d.y, vector3d.z);
                } else {
                    this.setMotion(vector3d.x, vector3d.y, 0.1D * (double) direction.getZOffset());
                }
            }
        }
    }

    private boolean shouldBlockPushPlayer(BlockPos pos) {
        AxisAlignedBB axisalignedbb = this.getBoundingBox();
        AxisAlignedBB axisalignedbb1 = (new AxisAlignedBB((double) pos.getX(), axisalignedbb.minY, (double) pos.getZ(),
                (double) pos.getX() + 1.0D, axisalignedbb.maxY, (double) pos.getZ() + 1.0D)).shrink(1.0E-7D);
        return !this.world.func_242405_a(this, axisalignedbb1, (state, pos2) -> {
            return state.isSuffocating(this.world, pos2);
        });
    }

    /**
     * Set sprinting switch for Entity.
     */
    public void setSprinting(boolean sprinting) {
        super.setSprinting(sprinting);
        this.sprintingTicksLeft = 0;
    }

    /**
     * Sets the current XP, total XP, and level number.
     */
    public void setXPStats(float currentXP, int maxXP, int level) {
        this.experience = currentXP;
        this.experienceTotal = maxXP;
        this.experienceLevel = level;
    }

    /**
     * Send a chat message to the CommandSender
     */
    public void sendMessage(ITextComponent component, UUID senderUUID) {
        this.mc.ingameGUI.getChatGUI().printChatMessage(component);
    }

    /**
     * Handler for {@link net.minecraft.world.World#setEntityState}
     */
    public void handleStatusUpdate(byte id) {
        if (id >= 24 && id <= 28) {
            this.setPermissionLevel(id - 24);
        } else {
            super.handleStatusUpdate(id);
        }
    }

    public void setShowDeathScreen(boolean show) {
        this.showDeathScreen = show;
    }

    public boolean isShowDeathScreen() {
        return this.showDeathScreen;
    }

    public void playSound(SoundEvent soundIn, float volume, float pitch) {
        this.world.playSound(this.getPosX(), this.getPosY(), this.getPosZ(), soundIn, this.getSoundCategory(), volume,
                pitch, false);
    }

    public void playSound(SoundEvent p_213823_1_, SoundCategory p_213823_2_, float p_213823_3_, float p_213823_4_) {
        this.world.playSound(this.getPosX(), this.getPosY(), this.getPosZ(), p_213823_1_, p_213823_2_, p_213823_3_,
                p_213823_4_, false);
    }

    /**
     * Returns whether the entity is in a server world
     */
    public boolean isServerWorld() {
        return true;
    }

    public void setActiveHand(Hand hand) {
        ItemStack itemstack = this.getHeldItem(hand);

        if (!itemstack.isEmpty() && !this.isHandActive()) {
            super.setActiveHand(hand);
            this.handActive = true;
            this.activeHand = hand;
        }
    }

    public boolean isHandActive() {
        return this.handActive;
    }

    /**
     * 官方 {@code LocalPlayer.isSlowDueToUsingItem()}：
     * {@code isUsingItem() && !useItem.getOrDefault(USE_EFFECTS, DEFAULT).canSprint()}。
     *
     * <p>「正在使用物品」不等于「该被拖慢」。1.16.4 把两者混为一谈，凡是
     * {@code isHandActive()} 就既降速又禁疾跑；官方从 1.21 起由物品自己声明。
     * 长矛就是反例：举着它既不减速也能疾跑。
     */
    private boolean isSlowDueToUsingItem() {
        ItemStack active = this.getActiveItemStack();
        return this.isHandActive() && !active.getItem().canSprintWhileUsing(active);
    }

    /** 官方 {@code LocalPlayer.itemUseSpeedMultiplier()}。 */
    private float itemUseSpeedMultiplier() {
        ItemStack active = this.getActiveItemStack();
        return active.getItem().getUseSpeedMultiplier(active);
    }

    public void resetActiveHand() {
        super.resetActiveHand();
        this.handActive = false;
    }

    public Hand getActiveHand() {
        return this.activeHand;
    }

    public void notifyDataManagerChange(DataParameter<?> key) {
        super.notifyDataManagerChange(key);

        if (LIVING_FLAGS.equals(key)) {
            boolean flag = (this.dataManager.get(LIVING_FLAGS) & 1) > 0;
            Hand hand = (this.dataManager.get(LIVING_FLAGS) & 2) > 0 ? Hand.OFF_HAND : Hand.MAIN_HAND;

            if (flag && !this.handActive) {
                this.setActiveHand(hand);
            } else if (!flag && this.handActive) {
                this.resetActiveHand();
            }
        }

        if (FLAGS.equals(key) && this.isElytraFlying() && !this.wasFallFlying) {
            this.mc.getSoundHandler().play(new ElytraSound(this));
        }
    }

    public boolean isRidingHorse() {
        Entity entity = this.getRidingEntity();
        return this.isPassenger() && entity instanceof IJumpingMount && ((IJumpingMount) entity).canJump();
    }

    public float getHorseJumpPower() {
        return this.horseJumpPower;
    }

    public void openSignEditor(SignTileEntity signTile) {
        this.mc.displayGuiScreen(new EditSignScreen(signTile));
    }

    public void openMinecartCommandBlock(CommandBlockLogic commandBlock) {
        this.mc.displayGuiScreen(new EditMinecartCommandBlockScreen(commandBlock));
    }

    public void openCommandBlock(CommandBlockTileEntity commandBlock) {
        this.mc.displayGuiScreen(new CommandBlockScreen(commandBlock));
    }

    public void openStructureBlock(StructureBlockTileEntity structure) {
        this.mc.displayGuiScreen(new EditStructureScreen(structure));
    }

    public void openJigsaw(JigsawTileEntity p_213826_1_) {
        this.mc.displayGuiScreen(new JigsawScreen(p_213826_1_));
    }

    public void openBook(ItemStack stack, Hand hand) {
        Item item = stack.getItem();

        if (item == Items.WRITABLE_BOOK) {
            this.mc.displayGuiScreen(new EditBookScreen(this, stack, hand));
        }
    }

    /**
     * Called when the entity is dealt a critical hit.
     */
    public void onCriticalHit(Entity entityHit) {
        this.mc.particles.addParticleEmitter(entityHit, ParticleTypes.CRIT);
    }

    public void onEnchantmentCritical(Entity entityHit) {
        this.mc.particles.addParticleEmitter(entityHit, ParticleTypes.ENCHANTED_HIT);
    }

    public boolean isSneaking() {
        return this.movementInput != null && this.movementInput.sneaking;
    }

    public boolean isCrouching() {
        return this.isCrouching;
    }

    public boolean isForcedDown() {
        return this.isCrouching() || this.isVisuallySwimming();
    }

    public void updateEntityActionState() {
        super.updateEntityActionState();
        EventBus.call(new EventUpdatePlayerActionState());

        if (this.isCurrentViewEntity()) {
            this.moveStrafing = this.movementInput.moveStrafe;
            this.moveForward = this.movementInput.moveForward;
            this.isJumping = this.movementInput.jump;
            this.prevRenderArmYaw = this.renderArmYaw;
            this.prevRenderArmPitch = this.renderArmPitch;
            this.renderArmPitch = (float) ((double) this.renderArmPitch
                    + (double) (this.rotationPitch - this.renderArmPitch) * 0.5D);
            this.renderArmYaw = (float) ((double) this.renderArmYaw
                    + (double) (this.rotationYaw - this.renderArmYaw) * 0.5D);
        }
    }

    protected boolean isCurrentViewEntity() {
        return this.mc.getRenderViewEntity() == this;
    }

    /**
     * Called frequently so the entity can update its state every tick as required.
     * For example, zombies and skeletons
     * use this to react to sunlight and start to burn.
     */
    public void livingTick() {
        //Call EventLivingUpdate
        EventBus.call(new EventLivingUpdate());

        ++this.sprintingTicksLeft;

        if (this.sprintToggleTimer > 0) {
            --this.sprintToggleTimer;
        }

        this.handlePortalTeleportation();
        boolean flag = this.movementInput.jump;
        boolean flag1 = this.movementInput.sneaking;
        boolean flag2 = this.isUsingSwimmingAnimation();
        ProtocolVersion targetVersion = JelloPortal.getVersion();
        this.isCrouching = targetVersion.olderThanOrEqualTo(ProtocolVersion.v1_13_2)
                ? this.isSneaking() && !this.isSleeping()
                : !this.abilities.isFlying && !this.isSwimming() && this.isPoseClear(Pose.CROUCHING)
                        && (this.isSneaking() || !this.isSleeping() && !this.isPoseClear(Pose.STANDING));
        SneakMovementDebug.beginTick(this);
        this.movementInput.tickMovement(this.isForcedDown());

        // 1.9 - 1.14.4 undoes the sneak slowdown while flying
        if (targetVersion.newerThanOrEqualTo(ProtocolVersion.v1_9)
                && targetVersion.olderThanOrEqualTo(ProtocolVersion.v1_14_4)
                && this.abilities.isFlying && this.isCurrentViewEntity()
                && this.movementInput.sneaking && this.isForcedDown()) {
            this.movementInput.moveStrafe = (float) ((double) this.movementInput.moveStrafe / 0.3D);
            this.movementInput.moveForward = (float) ((double) this.movementInput.moveForward / 0.3D);
        }

        // 1.21.5+ resets the double-tap sprint timer when moving backwards
        if (targetVersion.newerThan(ProtocolVersion.v1_21_4) && this.movementInput.backKeyDown) {
            this.sprintToggleTimer = 0;
        }

        boolean vanillaMovement = ModernMovementPhysics.shouldUseGrimVanillaMovement();

        if (this.isHandActive() && !this.isPassenger()) {
            // 官方 LocalPlayer.applyInput：缩放系数来自使用中物品的 UseEffects，不是固定 0.2。
            // 长矛是 1.0F（举着不减速），其余物品仍是 UseEffects.DEFAULT 的 0.2F。
            float useSpeedMultiplier = this.itemUseSpeedMultiplier();
            // 官方 isSlowDueToUsingItem() = isUsingItem() && !canSprint()。1.16.4 用
            // sprintToggleTimer = 0 来阻止起跑，所以只在官方判定「该被拖慢」时才清它。
            boolean blocksSprint = this.isSlowDueToUsingItem();

            if (vanillaMovement) {
                this.movementInput.moveStrafe *= useSpeedMultiplier;
                this.movementInput.moveForward *= useSpeedMultiplier;

                if (blocksSprint) {
                    this.sprintToggleTimer = 0;
                }
            } else {
                // 事件里带的是本物品的实际倍率，这样 NoSlow 之类的模块仍然能覆盖它，
                // 而长矛的 1.0F 会作为基准值传下去（而不是被写死的 0.2F 顶掉）。
                EventSlowDown event = new EventSlowDown(useSpeedMultiplier);
                EventBus.call(event);

                if (!event.cancelled) {
                    this.movementInput.moveStrafe = this.movementInput.moveStrafe * event.getSlowDown();
                    this.movementInput.moveForward = this.movementInput.moveForward * event.getSlowDown();

                    if (blocksSprint) {
                        this.sprintToggleTimer = 0;
                    }
                }
            }
        }
        SneakMovementDebug.captureItemUseInput(
                this.movementInput.moveForward, this.movementInput.moveStrafe);

        boolean flag3 = false;

        if (this.autoJumpTime > 0) {
            --this.autoJumpTime;
            flag3 = true;
            this.movementInput.jump = true;
        }

        this.moveMathCancelled = false;
        if (!vanillaMovement && this == this.mc.player) {
            EventMoveMath eventMoveMath = new EventMoveMath();
            EventBus.call(eventMoveMath);
            this.moveMathCancelled = eventMoveMath.cancelled;
        }

        if (!this.moveMathCancelled && !this.noClip) {
            this.setPlayerOffsetMotion(this.getPosX() - (double) this.getWidth() * 0.35D,
                    this.getPosZ() + (double) this.getWidth() * 0.35D);
            this.setPlayerOffsetMotion(this.getPosX() - (double) this.getWidth() * 0.35D,
                    this.getPosZ() - (double) this.getWidth() * 0.35D);
            this.setPlayerOffsetMotion(this.getPosX() + (double) this.getWidth() * 0.35D,
                    this.getPosZ() - (double) this.getWidth() * 0.35D);
            this.setPlayerOffsetMotion(this.getPosX() + (double) this.getWidth() * 0.35D,
                    this.getPosZ() + (double) this.getWidth() * 0.35D);
        }

        // 1.19.3+ exempts passengers from the hunger requirement
        boolean flag4 = (float) this.getFoodStats().getFoodLevel() > 6.0F || this.abilities.allowFlying
                || targetVersion.newerThan(ProtocolVersion.v1_19_1) && this.isPassenger();
        // 1.19.4+ blocks starting a sprint while riding (unless the vehicle can sprint,
        // which no rideable entity of this codebase can) or while gliding above water
        boolean sprintStartRestricted = targetVersion.newerThan(ProtocolVersion.v1_19_3)
                && (this.isPassenger() || this.isElytraFlying() && !this.canSwim());

        EventSprint eventSprint = null;
        if (!vanillaMovement) {
            eventSprint = new EventSprint();
            EventBus.call(eventSprint);
        }

        float moveForward = this.movementInput.moveForward;

        if (!vanillaMovement && eventSprint.cancelled) {
            moveForward = this.movementInput.moveForward;
            this.movementInput.moveForward = 0;
        }

        if ((this.onGround || this.canSwim()) && !flag1 && !flag2 && this.isUsingSwimmingAnimation()
                && !this.isSprinting() && flag4 && !this.isSlowDueToUsingItem() && !this.isPotionActive(Effects.BLINDNESS)
                && !sprintStartRestricted && this.sprintSuppressionTicks <= 0) {
            if (this.sprintToggleTimer <= 0 && !this.mc.gameSettings.keyBindSprint.isKeyDown()) {
                this.sprintToggleTimer = 7;
            } else {
                this.setSprinting(true);
            }
        }

        // isSprintingPossible(allowedInShallowWater=false): the run-sprint paths
        // (canStartSprinting / shouldStopRunSprinting) pass abilities.flying, so a waist-deep
        // player cannot run-sprint on 1.21.10+. The swim path passes true and is handled by the
        // isSwimming() branches below, which never consult this flag.
        boolean canWaterSprint = ModernMovementPhysics.isShallowWaterSprintAllowed(false)
                || !this.isInWater() || this.canSwim();

        if (!this.isSprinting() && canWaterSprint && this.isUsingSwimmingAnimation() && flag4
                && !this.isSlowDueToUsingItem() && !this.isPotionActive(Effects.BLINDNESS)
                && !sprintStartRestricted
                && this.mc.gameSettings.keyBindSprint.isKeyDown()
                && this.sprintSuppressionTicks <= 0) {
            this.setSprinting(true);
        }

        if (this.isSprinting()) {
            // <=1.14.1 cancels sprint whenever the forward input drops below 0.8
            // (sneaking x0.3 / item use x0.2), 1.14.2+ only when there is no input at all
            boolean noForwardImpulse = targetVersion.olderThanOrEqualTo(ProtocolVersion.v1_14_1)
                    ? !(this.movementInput.moveForward >= 0.8F)
                    : !this.movementInput.isMovingForward();
            boolean flag5 = noForwardImpulse || !flag4;
            boolean hardHorizontalCollision = targetVersion.newerThan(ProtocolVersion.v1_17_1)
                    ? this.collidedHorizontally && !this.minorHorizontalCollision
                    : this.collidedHorizontally;
            boolean flag6 = flag5 || hardHorizontalCollision || !canWaterSprint;

            if (ModernMovementPhysics.isInSprintStopBand_1_21_5_to_1_21_7()) {
                // ViaFP shouldStopRunSprinting for 1.21.5-1.21.7:
                // mobility/passenger/forward/food/(HC&&!minor)/(inWater&&!underWater)
                // Swim path keeps the 1.21.5 rework (blindness + water presence).
                boolean blindness = this.isPotionActive(Effects.BLINDNESS);
                if (this.isSwimming()) {
                    if (blindness || this.isPassenger() || !this.isInWater()
                            || noForwardImpulse && !this.onGround && !this.movementInput.sneaking || !flag4) {
                        this.setSprinting(false);
                    }
                } else if (this.isPassenger() || noForwardImpulse || !flag4
                        || hardHorizontalCollision || !canWaterSprint) {
                    this.setSprinting(false);
                }
            } else if (ModernMovementPhysics.isInModernSprintStopBand()) {
                // Modern LocalPlayer.shouldStopRunSprinting (>1.21.7):
                // !isSprintingPossible(flying) || !forward || (HC && !minor)
                // isSprintingPossible(false): !passenger (no vehicle sprint here) && food
                //   && !isInShallowWater() on 1.21.10+ (canWaterSprint)
                boolean sprintingPossible = flag4 && !this.isPassenger() && canWaterSprint;
                if (this.isSwimming()) {
                    // shouldStopSwimSprinting: !isSprintingPossible(true) || !inWater || (!forward && !onGround && !shift) 
                    boolean swimPossible = flag4 && !this.isPassenger();
                    if (!swimPossible || !this.isInWater()
                            || noForwardImpulse && !this.onGround && !this.movementInput.sneaking) {
                        this.setSprinting(false);
                    }
                } else if (!sprintingPossible || noForwardImpulse || hardHorizontalCollision) {
                    this.setSprinting(false);
                }
            } else if (targetVersion.olderThanOrEqualTo(ProtocolVersion.v1_14_1)
                    && this.movementInput.sneaking) {
                this.setSprinting(false);
            } else if (this.isSwimming()) {
                if (!this.onGround && !this.movementInput.sneaking && flag5 || !this.isInWater()) {
                    this.setSprinting(false);
                }
            } else if (flag6) {
                this.setSprinting(false);
            }
        }

        boolean flag7 = false;

        if (!vanillaMovement && eventSprint.cancelled) {
            this.movementInput.moveForward = moveForward;
        }

        if (this.abilities.allowFlying) {
            if (this.mc.playerController.isSpectatorMode()) {
                if (!this.abilities.isFlying) {
                    this.abilities.isFlying = true;
                    flag7 = true;
                    this.sendPlayerAbilities();
                }
            } else if (!flag && this.movementInput.jump && !flag3) {
                if (this.flyToggleTimer == 0) {
                    this.flyToggleTimer = 7;
                } else if (!this.isSwimming()) {
                    this.abilities.isFlying = !this.abilities.isFlying;
                    flag7 = true;
                    this.sendPlayerAbilities();
                    this.flyToggleTimer = 0;
                }
            }
        }

        if (!this.moveMathCancelled && this.movementInput.jump && !flag7 && !flag && !this.abilities.isFlying && !this.isPassenger()
                && (targetVersion.olderThanOrEqualTo(ProtocolVersion.v1_15_1) || !this.isOnLadder())) {
            ItemStack itemstack = this.getItemStackFromSlot(EquipmentSlotType.CHEST);

            if (itemstack.getItem() == Items.ELYTRA && ElytraItem.isUsable(itemstack) && this.tryToStartFallFlying()) {
                this.connection.sendPacket(new CEntityActionPacket(this, CEntityActionPacket.Action.START_FALL_FLYING));
            }
        }

        this.wasFallFlying = this.isElytraFlying();

        if (!this.moveMathCancelled && this.isInWater() && this.movementInput.sneaking && this.func_241208_cS_()) {
            this.handleFluidSneak();
        }

        if (this.areEyesInFluid(FluidTags.WATER)) {
            int i = this.isSpectator() ? 10 : 1;
            this.counterInWater = MathHelper.clamp(this.counterInWater + i, 0, 600);
        } else if (this.counterInWater > 0) {
            this.areEyesInFluid(FluidTags.WATER);
            this.counterInWater = MathHelper.clamp(this.counterInWater - 10, 0, 600);
        }

        if (!this.moveMathCancelled && this.abilities.isFlying && this.isCurrentViewEntity()) {
            int j = 0;

            if (this.movementInput.sneaking) {
                --j;
            }

            if (this.movementInput.jump) {
                ++j;
            }

            if (j != 0) {
                this.setMotion(
                        this.getMotion().add(0.0D, (double) ((float) j * this.abilities.getFlySpeed() * 3.0F), 0.0D));
            }
        }

        if (this.isRidingHorse()) {
            IJumpingMount ijumpingmount = (IJumpingMount) this.getRidingEntity();

            if (this.horseJumpPowerCounter < 0) {
                ++this.horseJumpPowerCounter;

                if (this.horseJumpPowerCounter == 0) {
                    this.horseJumpPower = 0.0F;
                }
            }

            if (flag && !this.movementInput.jump) {
                this.horseJumpPowerCounter = -10;
                ijumpingmount.setJumpPower(MathHelper.floor(this.getHorseJumpPower() * 100.0F));
                this.sendHorseJump();
            } else if (!flag && this.movementInput.jump) {
                this.horseJumpPowerCounter = 0;
                this.horseJumpPower = 0.0F;
            } else if (flag) {
                ++this.horseJumpPowerCounter;

                if (this.horseJumpPowerCounter < 10) {
                    this.horseJumpPower = (float) this.horseJumpPowerCounter * 0.1F;
                } else {
                    this.horseJumpPower = 0.8F + 2.0F / (float) (this.horseJumpPowerCounter - 9) * 0.1F;
                }
            }
        } else {
            this.horseJumpPower = 0.0F;
        }

        if (this.sprintSuppressionTicks > 0) {
            --this.sprintSuppressionTicks;
        }

        SneakMovementDebug.captureBeforeLiving(this);
        try {
            super.livingTick();
        } finally {
            this.moveMathCancelled = false;
        }
        SneakMovementDebug.captureAfterLiving(this, this.getOffGroundSpeed());

        if (this.onGround && this.abilities.isFlying && !this.mc.playerController.isSpectatorMode()) {
            this.abilities.isFlying = false;
            this.sendPlayerAbilities();
        }
    }

    /**
     * Suppresses sprint re-acquisition for the given number of ticks, so an
     * attack-time {@code setSprinting(false)} is not immediately undone by the
     * held sprint key and reaches the server as STOP_SPRINTING.
     */
    public void suppressSprint(int ticks) {
        this.sprintSuppressionTicks = Math.max(this.sprintSuppressionTicks, ticks);
    }

    private void handlePortalTeleportation() {
        this.prevTimeInPortal = this.timeInPortal;

        if (this.inPortal) {
            if (this.mc.currentScreen != null && !this.mc.currentScreen.isPauseScreen()) {
                if (this.mc.currentScreen instanceof ContainerScreen) {
                    this.closeScreen();
                }

                this.mc.displayGuiScreen((Screen) null);
            }

            if (this.timeInPortal == 0.0F) {
                this.mc.getSoundHandler().play(SimpleSound.ambientWithoutAttenuation(SoundEvents.BLOCK_PORTAL_TRIGGER,
                        this.rand.nextFloat() * 0.4F + 0.8F, 0.25F));
            }

            this.timeInPortal += 0.0125F;

            if (this.timeInPortal >= 1.0F) {
                this.timeInPortal = 1.0F;
            }

            this.inPortal = false;
        } else if (this.isPotionActive(Effects.NAUSEA)
                && this.getActivePotionEffect(Effects.NAUSEA).getDuration() > 60) {
            this.timeInPortal += 0.006666667F;

            if (this.timeInPortal > 1.0F) {
                this.timeInPortal = 1.0F;
            }
        } else {
            if (this.timeInPortal > 0.0F) {
                this.timeInPortal -= 0.05F;
            }

            if (this.timeInPortal < 0.0F) {
                this.timeInPortal = 0.0F;
            }
        }

        this.decrementTimeUntilPortal();
    }

    /**
     * Handles updating while riding another entity
     */
    public void updateRidden() {
        super.updateRidden();
        this.rowingBoat = false;

        if (this.getRidingEntity() instanceof BoatEntity) {
            BoatEntity boatentity = (BoatEntity) this.getRidingEntity();
            boatentity.updateInputs(this.movementInput.leftKeyDown, this.movementInput.rightKeyDown,
                    this.movementInput.forwardKeyDown, this.movementInput.backKeyDown);
            this.rowingBoat |= this.movementInput.leftKeyDown || this.movementInput.rightKeyDown
                    || this.movementInput.forwardKeyDown || this.movementInput.backKeyDown;
        }
    }

    public boolean isRowingBoat() {
        return this.rowingBoat;
    }

    @Nullable

    /**
     * Removes the given potion effect from the active potion map and returns it.
     * Does not call cleanup callbacks for
     * the end of the potion effect.
     */
    public EffectInstance removeActivePotionEffect(@Nullable Effect potioneffectin) {
        if (potioneffectin == Effects.NAUSEA) {
            this.prevTimeInPortal = 0.0F;
            this.timeInPortal = 0.0F;
        }

        return super.removeActivePotionEffect(potioneffectin);
    }

    public void move(MoverType typeIn, Vector3d pos) {
        if (ModernMovementPhysics.shouldUseGrimVanillaMovement()) {
            double d0 = this.getPosX();
            double d1 = this.getPosZ();
            super.move(typeIn, pos);
            this.updateAutoJump((float) (this.getPosX() - d0), (float) (this.getPosZ() - d1));
            return;
        }

        EventMove eventMove = new EventMove(pos);
        try {
            EventBus.call(eventMove);
        } catch (ConcurrentModificationException ignored) {
        }

        if (eventMove.cancelled) {
            return;
        }

        double d0 = this.getPosX();
        double d1 = this.getPosZ();
        super.move(typeIn, eventMove.vector);
        this.updateAutoJump((float) (this.getPosX() - d0), (float) (this.getPosZ() - d1));
    }

    public boolean isAutoJumpEnabled() {
        return this.autoJumpEnabled;
    }

    protected void updateAutoJump(float movementX, float movementZ) {
        if (this.canAutoJump()) {
            Vector3d vector3d = this.getPositionVec();
            Vector3d vector3d1 = vector3d.add((double) movementX, 0.0D, (double) movementZ);
            Vector3d vector3d2 = new Vector3d((double) movementX, 0.0D, (double) movementZ);
            float f = this.getAIMoveSpeed();
            float f1 = (float) vector3d2.lengthSquared();

            if (f1 <= 0.001F) {
                Vector2f vector2f = this.movementInput.getMoveVector();
                float f2 = f * vector2f.x;
                float f3 = f * vector2f.y;
                float f4 = MathHelper.sin(this.rotationYaw * ((float) Math.PI / 180F));
                float f5 = MathHelper.cos(this.rotationYaw * ((float) Math.PI / 180F));
                vector3d2 = new Vector3d((double) (f2 * f5 - f3 * f4), vector3d2.y, (double) (f3 * f5 + f2 * f4));
                f1 = (float) vector3d2.lengthSquared();

                if (f1 <= 0.001F) {
                    return;
                }
            }

            float f12 = MathHelper.fastInvSqrt(f1);
            Vector3d vector3d12 = vector3d2.scale((double) f12);
            Vector3d vector3d13 = this.getForward();
            float f13 = (float) (vector3d13.x * vector3d12.x + vector3d13.z * vector3d12.z);

            if (!(f13 < -0.15F)) {
                ISelectionContext iselectioncontext = ISelectionContext.forEntity(this);
                BlockPos blockpos = new BlockPos(this.getPosX(), this.getBoundingBox().maxY, this.getPosZ());
                BlockState blockstate = this.world.getBlockState(blockpos);

                if (blockstate.getCollisionShape(this.world, blockpos, iselectioncontext).isEmpty()) {
                    blockpos = blockpos.up();
                    BlockState blockstate1 = this.world.getBlockState(blockpos);

                    if (blockstate1.getCollisionShape(this.world, blockpos, iselectioncontext).isEmpty()) {
                        float f6 = 7.0F;
                        float f7 = 1.2F;

                        if (this.isPotionActive(Effects.JUMP_BOOST)) {
                            f7 += (float) (this.getActivePotionEffect(Effects.JUMP_BOOST).getAmplifier() + 1) * 0.75F;
                        }

                        float f8 = Math.max(f * 7.0F, 1.0F / f12);
                        Vector3d vector3d4 = vector3d1.add(vector3d12.scale((double) f8));
                        float f9 = this.getWidth();
                        float f10 = this.getHeight();
                        AxisAlignedBB axisalignedbb = (new AxisAlignedBB(vector3d,
                                vector3d4.add(0.0D, (double) f10, 0.0D))).grow((double) f9, 0.0D, (double) f9);
                        Vector3d lvt_19_1_ = vector3d.add(0.0D, (double) 0.51F, 0.0D);
                        vector3d4 = vector3d4.add(0.0D, (double) 0.51F, 0.0D);
                        Vector3d vector3d5 = vector3d12.crossProduct(new Vector3d(0.0D, 1.0D, 0.0D));
                        Vector3d vector3d6 = vector3d5.scale((double) (f9 * 0.5F));
                        Vector3d vector3d7 = lvt_19_1_.subtract(vector3d6);
                        Vector3d vector3d8 = vector3d4.subtract(vector3d6);
                        Vector3d vector3d9 = lvt_19_1_.add(vector3d6);
                        Vector3d vector3d10 = vector3d4.add(vector3d6);
                        Iterator<AxisAlignedBB> iterator = this.world.func_234867_d_(this, axisalignedbb, (entity) -> {
                            return true;
                        }).flatMap((shape) -> {
                            return shape.toBoundingBoxList().stream();
                        }).iterator();
                        float f11 = Float.MIN_VALUE;

                        while (iterator.hasNext()) {
                            AxisAlignedBB axisalignedbb1 = iterator.next();

                            if (axisalignedbb1.intersects(vector3d7, vector3d8)
                                    || axisalignedbb1.intersects(vector3d9, vector3d10)) {
                                f11 = (float) axisalignedbb1.maxY;
                                Vector3d vector3d11 = axisalignedbb1.getCenter();
                                BlockPos blockpos1 = new BlockPos(vector3d11);

                                for (int i = 1; (float) i < f7; ++i) {
                                    BlockPos blockpos2 = blockpos1.up(i);
                                    BlockState blockstate2 = this.world.getBlockState(blockpos2);
                                    VoxelShape voxelshape;

                                    if (!(voxelshape = blockstate2.getCollisionShape(this.world, blockpos2,
                                            iselectioncontext)).isEmpty()) {
                                        f11 = (float) voxelshape.getEnd(Direction.Axis.Y) + (float) blockpos2.getY();

                                        if ((double) f11 - this.getPosY() > (double) f7) {
                                            return;
                                        }
                                    }

                                    if (i > 1) {
                                        blockpos = blockpos.up();
                                        BlockState blockstate3 = this.world.getBlockState(blockpos);

                                        if (!blockstate3.getCollisionShape(this.world, blockpos, iselectioncontext)
                                                .isEmpty()) {
                                            return;
                                        }
                                    }
                                }

                                break;
                            }
                        }

                        if (f11 != Float.MIN_VALUE) {
                            float f14 = (float) ((double) f11 - this.getPosY());

                            if (!(f14 <= 0.5F) && !(f14 > f7)) {
                                this.autoJumpTime = 1;
                            }
                        }
                    }
                }
            }
        }
    }

    private boolean canAutoJump() {
        return this.isAutoJumpEnabled() && this.autoJumpTime <= 0 && this.onGround && !this.isStayingOnGroundSurface()
                && !this.isPassenger() && this.isMoving() && (double) this.getJumpFactor() >= 1.0D;
    }

    private boolean isMoving() {
        Vector2f vector2f = this.movementInput.getMoveVector();
        return vector2f.x != 0.0F || vector2f.y != 0.0F;
    }

    private boolean isUsingSwimmingAnimation() {
        double d0 = 0.8D;
        // <=1.14.1 always requires the full 0.8 forward input, even under water.
        // 1.14.2+ uses the impulse threshold on land too: the 1.21.5+ diagonal
        // normalize drops a strafe+forward tick to 0.707, which never clears 0.8.
        boolean useImpulseThreshold = JelloPortal.getVersion().newerThan(ProtocolVersion.v1_14_1);
        return useImpulseThreshold ? this.movementInput.isMovingForward()
                : (double) this.movementInput.moveForward >= 0.8D;
    }

    public float getWaterBrightness() {
        if (!this.areEyesInFluid(FluidTags.WATER)) {
            return 0.0F;
        } else {
            float f = 600.0F;
            float f1 = 100.0F;

            if ((float) this.counterInWater >= 600.0F) {
                return 1.0F;
            } else {
                float f2 = MathHelper.clamp((float) this.counterInWater / 100.0F, 0.0F, 1.0F);
                float f3 = (float) this.counterInWater < 100.0F ? 0.0F
                        : MathHelper.clamp(((float) this.counterInWater - 100.0F) / 500.0F, 0.0F, 1.0F);
                return f2 * 0.6F + f3 * 0.39999998F;
            }
        }
    }

    public boolean canSwim() {
        return this.eyesInWaterPlayer;
    }

    protected boolean updateEyesInWaterPlayer() {
        boolean flag = this.eyesInWaterPlayer;
        boolean flag1 = super.updateEyesInWaterPlayer();

        if (this.isSpectator()) {
            return this.eyesInWaterPlayer;
        } else {
            if (!flag && flag1) {
                this.world.playSound(this.getPosX(), this.getPosY(), this.getPosZ(),
                        SoundEvents.AMBIENT_UNDERWATER_ENTER, SoundCategory.AMBIENT, 1.0F, 1.0F, false);
                this.mc.getSoundHandler().play(new UnderwaterAmbientSounds.UnderWaterSound(this));
            }

            if (flag && !flag1) {
                this.world.playSound(this.getPosX(), this.getPosY(), this.getPosZ(),
                        SoundEvents.AMBIENT_UNDERWATER_EXIT, SoundCategory.AMBIENT, 1.0F, 1.0F, false);
            }

            return this.eyesInWaterPlayer;
        }
    }

    public Vector3d getLeashPosition(float partialTicks) {
        if (this.mc.gameSettings.getPointOfView().func_243192_a()) {
            float f = MathHelper.lerp(partialTicks * 0.5F, this.rotationYaw, this.prevRotationYaw)
                    * ((float) Math.PI / 180F);
            float f1 = MathHelper.lerp(partialTicks * 0.5F, this.rotationPitch, this.prevRotationPitch)
                    * ((float) Math.PI / 180F);
            double d0 = this.getPrimaryHand() == HandSide.RIGHT ? -1.0D : 1.0D;
            Vector3d vector3d = new Vector3d(0.39D * d0, -0.6D, 0.3D);
            return vector3d.rotatePitch(-f1).rotateYaw(-f).add(this.getEyePosition(partialTicks));
        } else {
            return super.getLeashPosition(partialTicks);
        }
    }
}
