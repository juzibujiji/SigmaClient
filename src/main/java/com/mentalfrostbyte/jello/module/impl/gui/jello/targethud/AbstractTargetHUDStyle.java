package com.mentalfrostbyte.jello.module.impl.gui.jello.targethud;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.module.RenderModule;
import com.mentalfrostbyte.jello.module.data.ModuleCategory;
import com.mentalfrostbyte.jello.module.impl.gui.jello.TargetHUD;
import com.mentalfrostbyte.jello.module.impl.render.NameProtect;
import com.mentalfrostbyte.jello.module.impl.render.jello.esp.util.Class2329;
import com.mentalfrostbyte.jello.util.client.ClientMode;
import com.mentalfrostbyte.jello.util.client.render.SkijaFontRenderer;
import com.mentalfrostbyte.jello.util.game.render.RenderUtil;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.opengl.GL11;
import org.newdawn.slick.opengl.TextureImpl;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;

/**
 * TargetHUD 子样式基类：封装纯鸿蒙字体绘制、真实玩家/生物 SDF 圆角头像、装备收集与渐变工具。
 */
public abstract class AbstractTargetHUDStyle extends RenderModule {

    protected AbstractTargetHUDStyle(String name, String desc) {
        super(ModuleCategory.GUI, name, desc);
        this.setAvailableOnClassic(false);
    }

    protected TargetHUD getParentHud() {
        return this.access() instanceof TargetHUD ? (TargetHUD) this.access() : null;
    }

    protected boolean shouldRender() {
        TargetHUD parent = this.getParentHud();
        return this.isEnabled()
                && parent != null
                && parent.isEnabled()
                && Client.getInstance().clientMode != ClientMode.CLASSIC
                && mc.player != null
                && mc.world != null
                && !mc.gameSettings.hideGUI
                && !mc.gameSettings.showDebugInfo;
    }

    public abstract float getBaseWidth();

    public abstract float getBaseHeight();

    @Override
    public float getX() {
        TargetHUD parent = this.getParentHud();
        return parent != null ? parent.getX() : 0.0F;
    }

    @Override
    public float getY() {
        TargetHUD parent = this.getParentHud();
        return parent != null ? parent.getY() : 0.0F;
    }

    @Override
    public void setX(float v) {
        TargetHUD parent = this.getParentHud();
        if (parent != null) {
            parent.setX(v);
        }
    }

    @Override
    public void setY(float v) {
        TargetHUD parent = this.getParentHud();
        if (parent != null) {
            parent.setY(v);
        }
    }

    protected String getDisplayName(LivingEntity target) {
        if (target == null) {
            return "";
        }
        String raw = target.getName().getString();
        if (target == mc.player) {
            NameProtect nameProtect = (NameProtect) Client.getInstance().moduleManager.getModuleByClass(NameProtect.class);
            if (nameProtect != null && nameProtect.isEnabled()) {
                String custom = nameProtect.getStringSettingValueByName("Username");
                if (custom != null && !custom.isEmpty()) {
                    return custom;
                }
            }
        }
        return raw;
    }

    /**
     * 1:1 物理像素对齐的纯鸿蒙（HarmonyOS Sans SC）超清文字渲染。
     */
    protected void drawHarmony(String text, float x, float yTop, float fontSize, int color, SkijaFontRenderer.FontWeight weight) {
        TargetHUD parent = this.getParentHud();
        float hudScale = parent != null ? parent.scale.getCurrentValue() : 1.0F;
        SkijaFontRenderer.drawHarmonyText(text, x, yTop, fontSize, color, weight, hudScale);
    }

    protected void drawHarmonyCentered(String text, float centerX, float yTop, float fontSize, int color, SkijaFontRenderer.FontWeight weight) {
        TargetHUD parent = this.getParentHud();
        float hudScale = parent != null ? parent.scale.getCurrentValue() : 1.0F;
        float w = SkijaFontRenderer.getHarmonyTextWidth(text, fontSize, weight);
        SkijaFontRenderer.drawHarmonyText(text, centerX - w * 0.5F, yTop, fontSize, color, weight, hudScale);
    }

    protected float measureHarmony(String text, float fontSize, SkijaFontRenderer.FontWeight weight) {
        return SkijaFontRenderer.getHarmonyTextWidth(text, fontSize, weight);
    }

    protected String ellipsizeHarmony(String text, float fontSize, SkijaFontRenderer.FontWeight weight, float maxWidth) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        if (this.measureHarmony(text, fontSize, weight) <= maxWidth) {
            return text;
        }
        String ellipsis = "...";
        StringBuilder sb = new StringBuilder(text);
        while (sb.length() > 1 && this.measureHarmony(sb + ellipsis, fontSize, weight) > maxWidth) {
            sb.deleteCharAt(sb.length() - 1);
        }
        return sb + ellipsis;
    }

    protected List<ItemStack> collectEquipment(LivingEntity target, boolean includeEmpty) {
        List<ItemStack> result = new ArrayList<>(6);
        ItemStack mainHand = target.getHeldItemMainhand();
        if (includeEmpty || (mainHand != null && !mainHand.isEmpty())) {
            result.add(mainHand == null ? ItemStack.EMPTY : mainHand);
        }
        ItemStack offHand = target.getHeldItemOffhand();
        if (includeEmpty || (offHand != null && !offHand.isEmpty())) {
            result.add(offHand == null ? ItemStack.EMPTY : offHand);
        }
        List<ItemStack> armorList = new ArrayList<>(4);
        for (ItemStack armor : target.getArmorInventoryList()) {
            armorList.add(armor == null ? ItemStack.EMPTY : armor);
        }
        for (int i = armorList.size() - 1; i >= 0; i--) {
            ItemStack armor = armorList.get(i);
            if (includeEmpty || !armor.isEmpty()) {
                result.add(armor);
            }
        }
        return result;
    }

    /**
     * 绘制 SDF 抗锯齿圆角真实头像（委托 {@link EntityHeadRenderer} 处理玩家皮肤与全生物多层头部正面贴图）。
     */
    protected void drawRoundedHead(LivingEntity target, float x, float y, float size, float radius, float alpha, boolean hurtTint) {
        EntityHeadRenderer.drawHead(target, x, y, size, radius, alpha, hurtTint);
    }

    /**
     * 原生 1:1 像素对齐超清装备渲染（Z 平移 -200 避开 GameRenderer 在 z=-1000 的近裁剪平面）。
     */
    protected void renderEquipmentItem(LivingEntity owner, ItemStack stack, float x, float y, float size) {
        if (stack == null || stack.isEmpty() || size <= 0.0F) {
            return;
        }
        float scale = size / 16.0F;
        TextureImpl.unbind();
        RenderSystem.pushMatrix();
        RenderSystem.translatef(Math.round(x), Math.round(y), -200.0F);
        RenderSystem.scalef(scale, scale, scale);
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        GL11.glEnable(GL11.GL_NORMALIZE);
        RenderHelper.setupGui3DDiffuseLighting();
        mc.getItemRenderer().renderItemAndEffectIntoGUI(owner, stack, 0, 0);
        GL11.glDisable(GL11.GL_NORMALIZE);
        RenderHelper.disableStandardItemLighting();
        RenderSystem.popMatrix();
        RenderSystem.disableDepthTest();
        RenderSystem.disableAlphaTest();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        TextureImpl.unbind();
    }

    /**
     * 备用多边形圆角绘制（当运行环境不支持 GLSL 120 时兜底）。
     */
    protected static void drawSmoothRoundedRect(float x, float y, float width, float height, float radius, int color) {
        if (width <= 0.0F || height <= 0.0F) {
            return;
        }
        float r = Math.max(0.0F, Math.min(radius, Math.min(width, height) * 0.5F));
        float a = (float) (color >> 24 & 0xFF) / 255.0F;
        float cr = (float) (color >> 16 & 0xFF) / 255.0F;
        float cg = (float) (color >> 8 & 0xFF) / 255.0F;
        float cb = (float) (color & 0xFF) / 255.0F;

        RenderSystem.enableBlend();
        RenderSystem.disableTexture();
        RenderSystem.disableAlphaTest();
        RenderSystem.disableCull();
        RenderSystem.blendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ZERO,
                GlStateManager.DestFactor.ONE
        );
        RenderSystem.color4f(cr, cg, cb, a);
        GL11.glColor4f(cr, cg, cb, a);

        int segments = 12;
        GL11.glBegin(GL11.GL_TRIANGLE_FAN);
        GL11.glVertex2f(x + width * 0.5F, y + height * 0.5F);
        addArcVertices(x + width - r, y + r, r, 0.0, -90.0, segments);
        addArcVertices(x + r, y + r, r, -90.0, -180.0, segments);
        addArcVertices(x + r, y + height - r, r, 180.0, 90.0, segments);
        addArcVertices(x + width - r, y + height - r, r, 90.0, 0.0, segments);
        GL11.glVertex2f(x + width, y + r);
        GL11.glEnd();

        RenderSystem.color4f(1.0F, 1.0F, 1.0F, 1.0F);
        GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
        RenderSystem.enableCull();
        RenderSystem.enableAlphaTest();
        RenderSystem.enableTexture();
        RenderSystem.disableBlend();
    }

    protected static void drawSmoothRoundedGradientHorizontal(
            float x, float y, float width, float height, float radius, int leftColor, int rightColor) {
        if (width <= 0.0F || height <= 0.0F) {
            return;
        }
        float r = Math.max(0.0F, Math.min(radius, Math.min(width, height) * 0.5F));

        RenderUtil.method11476();
        drawSmoothRoundedRect(x, y, width, height, r, 0xFFFFFFFF);
        RenderUtil.method11477(Class2329.field15940);

        drawHorizontalGradientRect(x, y, width, height, leftColor, rightColor);

        RenderUtil.method11478();
    }

    protected static void drawHorizontalGradientRect(float x, float y, float width, float height, int leftColor, int rightColor) {
        float la = (float) (leftColor >> 24 & 0xFF) / 255.0F;
        float lr = (float) (leftColor >> 16 & 0xFF) / 255.0F;
        float lg = (float) (leftColor >> 8 & 0xFF) / 255.0F;
        float lb = (float) (leftColor & 0xFF) / 255.0F;

        float ra = (float) (rightColor >> 24 & 0xFF) / 255.0F;
        float rr = (float) (rightColor >> 16 & 0xFF) / 255.0F;
        float rg = (float) (rightColor >> 8 & 0xFF) / 255.0F;
        float rb = (float) (rightColor & 0xFF) / 255.0F;

        RenderSystem.disableTexture();
        RenderSystem.enableBlend();
        RenderSystem.disableAlphaTest();
        RenderSystem.disableCull();
        RenderSystem.blendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ZERO,
                GlStateManager.DestFactor.ONE
        );
        RenderSystem.shadeModel(GL11.GL_SMOOTH);

        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder buffer = tessellator.getBuffer();
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_COLOR);
        buffer.pos(x + width, y, 0.0).color(rr, rg, rb, ra).endVertex();
        buffer.pos(x, y, 0.0).color(lr, lg, lb, la).endVertex();
        buffer.pos(x, y + height, 0.0).color(lr, lg, lb, la).endVertex();
        buffer.pos(x + width, y + height, 0.0).color(rr, rg, rb, ra).endVertex();
        tessellator.draw();

        RenderSystem.shadeModel(GL11.GL_FLAT);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        RenderSystem.enableAlphaTest();
        RenderSystem.enableTexture();
    }

    private static void addArcVertices(float cx, float cy, float r, double startDeg, double endDeg, int segments) {
        for (int i = 0; i <= segments; i++) {
            double rad = Math.toRadians(startDeg + (endDeg - startDeg) * ((double) i / (double) segments));
            GL11.glVertex2f(cx + (float) Math.cos(rad) * r, cy + (float) Math.sin(rad) * r);
        }
    }

    protected static int interpolateColor(int colorA, int colorB, float t) {
        float clamped = MathHelper.clamp(t, 0.0F, 1.0F);
        int a1 = colorA >> 24 & 0xFF;
        int r1 = colorA >> 16 & 0xFF;
        int g1 = colorA >> 8 & 0xFF;
        int b1 = colorA & 0xFF;

        int a2 = colorB >> 24 & 0xFF;
        int r2 = colorB >> 16 & 0xFF;
        int g2 = colorB >> 8 & 0xFF;
        int b2 = colorB & 0xFF;

        int a = Math.round(a1 + (a2 - a1) * clamped);
        int r = Math.round(r1 + (r2 - r1) * clamped);
        int g = Math.round(g1 + (g2 - g1) * clamped);
        int b = Math.round(b1 + (b2 - b1) * clamped);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    protected static int getAnimatedGradientColor(int color1, int color2, int indexOffset, int speedSeconds) {
        int periodMs = Math.max(1000, speedSeconds * 1000);
        double phase = ((System.currentTimeMillis() + indexOffset * 25L) % periodMs) / (double) periodMs;
        float t = (float) (0.5 - 0.5 * Math.cos(phase * Math.PI * 2.0));
        return interpolateColor(color1, color2, t);
    }

    protected static int blendWithWhite(int rgb, float amount) {
        Color c = new Color(rgb, false);
        int r = Math.round(c.getRed() + (255 - c.getRed()) * amount);
        int g = Math.round(c.getGreen() + (255 - c.getGreen()) * amount);
        int b = Math.round(c.getBlue() + (255 - c.getBlue()) * amount);
        return (0xFF << 24) | (r << 16) | (g << 8) | b;
    }
}
