package com.mentalfrostbyte.jello.module.impl.combat.criticals;

import com.mentalfrostbyte.jello.event.impl.game.network.EventSendPacket;
import com.mentalfrostbyte.jello.event.impl.player.EventUpdate;
import com.mentalfrostbyte.jello.gui.base.JelloPortal;
import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.data.ModuleCategory;
import com.mentalfrostbyte.jello.module.settings.impl.BooleanSetting;
import com.mentalfrostbyte.jello.module.settings.impl.NumberSetting;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.network.play.client.CEntityActionPacket;
import net.minecraft.network.play.client.CUseEntityPacket;
import net.minecraft.potion.Effects;
import team.sdhq.eventBus.annotations.EventTarget;
import team.sdhq.eventBus.annotations.priority.HighestPriority;

public class LegitCriticals extends Module {
    private final BooleanSetting predictCrit;
    private final NumberSetting<Float> maxWaitTicks;
    private Entity waitTarget;
    private int waitStartTick;
    private double lastReportedY = Double.NaN;
    private boolean serverHasFall;

    public LegitCriticals() {
        super(ModuleCategory.COMBAT, "Legit", "Stops sprinting before a critical hit so the server accepts it");
        this.registerSetting(this.predictCrit = new BooleanSetting("Predict Crits",
                "Predicts critical-hit timing so KillAura can hold attacks until LegitCriticals can land one", false));
        this.registerSetting(this.maxWaitTicks = new NumberSetting<>("Max Wait Ticks",
                "Maximum ticks KillAura may hold an attack for the predicted critical hit", 8.0F, 1.0F, 10.0F, 1.0F) {
            @Override
            public boolean isHidden() {
                return !predictCrit.getCurrentValue();
            }
        });
    }

    @EventTarget
    public void onUpdate(EventUpdate event) {
        if (mc.player == null) {
            return;
        }

        double reportedY = mc.player.lastReportedPosY;
        if (!Double.isNaN(this.lastReportedY) && reportedY < this.lastReportedY - 1.0E-4D) {
            this.serverHasFall = true;
        }
        if (mc.player.isOnGround()) {
            this.serverHasFall = false;
        }
        this.lastReportedY = reportedY;
    }

    @EventTarget
    @HighestPriority
    public void onSendPacket(EventSendPacket event) {
        if (!this.isEnabled() || event.cancelled || mc.player == null || mc.world == null || mc.getConnection() == null) {
            return;
        }

        ProtocolVersion version = JelloPortal.getVersion();
        if (version != null && version.olderThanOrEqualTo(ProtocolVersion.v1_8)) {
            return;
        }

        if (!(event.packet instanceof CUseEntityPacket attackPacket)
                || attackPacket.getAction() != CUseEntityPacket.Action.ATTACK) {
            return;
        }

        if (!mc.player.isSprinting() || !this.canCrit()) {
            return;
        }

        Entity target = attackPacket.getEntityFromWorld(mc.world);
        if (!(target instanceof LivingEntity) || target == mc.player) {
            return;
        }

        if (mc.player.serverSprintState) {
            mc.getConnection().sendPacket(new CEntityActionPacket(mc.player, CEntityActionPacket.Action.STOP_SPRINTING));
            mc.player.serverSprintState = false;
        }

        mc.player.setSprinting(false);
        mc.player.suppressSprint(1);
    }

    /**
     * Called by KillAura once the normal attack cooldown is satisfied.
     * Returns true while the attack should be held for a critical hit.
     */
    public boolean shouldDelayAttack(Entity target) {
        if (!this.isEnabled() || !this.predictCrit.getCurrentValue()
                || mc.player == null || mc.world == null) {
            return false;
        }

        if (!(target instanceof LivingEntity) || target == mc.player) {
            return false;
        }

        if (this.canCrit()) {
            this.waitTarget = null;
            return false;
        }

        int maxWait = Math.max(1, Math.round(this.maxWaitTicks.getCurrentValue()));
        if (this.ticksUntilCrit(maxWait) <= 0) {
            this.waitTarget = null;
            return false;
        }

        int now = mc.player.ticksExisted;
        if (this.waitTarget != target || now < this.waitStartTick) {
            this.waitTarget = target;
            this.waitStartTick = now;
        }

        if (now - this.waitStartTick < maxWait) {
            return true;
        }

        this.waitTarget = null;
        return false;
    }

    private boolean canCrit() {
        return this.serverHasFall
                && mc.player.getCooledAttackStrength(0.5F) > 0.9F
                && mc.player.fallDistance > 0.0F
                && !mc.player.isOnGround()
                && !mc.player.isOnLadder()
                && !mc.player.isInWater()
                && !mc.player.isPotionActive(Effects.BLINDNESS)
                && !mc.player.isPassenger();
    }

    private int ticksUntilCrit(int maxWait) {
        if (mc.player.isInWater() || mc.player.isOnLadder()
                || mc.player.isPotionActive(Effects.BLINDNESS)
                || mc.player.isPassenger() || mc.player.abilities.isFlying) {
            return -1;
        }

        boolean onGround = mc.player.isOnGround();
        boolean jump = onGround && this.jumpHeld();
        if (onGround && !jump) {
            return -1;
        }

        double velocity = onGround ? 0.0D : mc.player.getMotion().y;
        for (int tick = 1; tick <= maxWait; tick++) {
            if (jump) {
                velocity = 0.42D;
                if (mc.player.isPotionActive(Effects.JUMP_BOOST)) {
                    velocity += 0.1D * (mc.player.getActivePotionEffect(Effects.JUMP_BOOST).getAmplifier() + 1);
                }
                jump = false;
                onGround = false;
            }

            if (!onGround && velocity < 0.0D) {
                return tick;
            }

            velocity = (velocity - 0.08D) * 0.98D;
        }

        return -1;
    }

    private boolean jumpHeld() {
        return mc.player.movementInput != null && mc.player.movementInput.jump
                || mc.gameSettings.keyBindJump.isKeyDown()
                || mc.gameSettings.keyBindJump.isPressed();
    }
}
