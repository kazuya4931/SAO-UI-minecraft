package com.saoui.mixin;

import com.saoui.combat.SaoSwordSkillClient;
import com.saoui.combat.SaoWeaponGlowRenderer;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.item.HeldItemRenderer;
import net.minecraft.client.render.model.json.ModelTransformationMode;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Arm;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Renders the single-color luminous SAO Sword Skill flash on held melee weapons (both 1st-person
 * and 3rd-person) and on the local player's bare main hand in 1st-person view.
 */
@Mixin(HeldItemRenderer.class)
public abstract class HeldItemRendererMixin {
    @Inject(
            method = "renderItem(Lnet/minecraft/entity/LivingEntity;Lnet/minecraft/item/ItemStack;Lnet/minecraft/client/render/model/json/ModelTransformationMode;ZLnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/VertexConsumerProvider;I)V",
            at = @At("TAIL")
    )
    private void saoui$renderWeaponSwordSkillGlow(LivingEntity entity, ItemStack stack,
                                                  ModelTransformationMode renderMode, boolean leftHanded,
                                                  MatrixStack matrices, VertexConsumerProvider vertexConsumers,
                                                  int light, CallbackInfo ci) {
        if (!(entity instanceof PlayerEntity player) || stack == null || stack.isEmpty()) return;
        if (!SaoSwordSkillClient.isGlowing(player.getUuid())) return;
        boolean isHandMode = renderMode == ModelTransformationMode.FIRST_PERSON_RIGHT_HAND
                || renderMode == ModelTransformationMode.FIRST_PERSON_LEFT_HAND
                || renderMode == ModelTransformationMode.THIRD_PERSON_RIGHT_HAND
                || renderMode == ModelTransformationMode.THIRD_PERSON_LEFT_HAND;
        if (!isHandMode) return;
        if (leftHanded != (player.getMainArm() == Arm.LEFT)) return;
        if (stack != player.getMainHandStack()) return;

        SaoWeaponGlowRenderer.renderWeaponGlow(player, stack, renderMode, leftHanded, matrices, vertexConsumers);
    }

    @Inject(method = "renderArmHoldingItem", at = @At("TAIL"))
    private void saoui$renderBareHandSwordSkillGlow(MatrixStack matrices, VertexConsumerProvider vertexConsumers,
                                                    int light, float equipProgress, float swingProgress,
                                                    Arm arm, CallbackInfo ci) {
        MinecraftClient mc = MinecraftClient.getInstance();
        ClientPlayerEntity player = mc != null ? mc.player : null;
        if (player == null || arm != player.getMainArm() || !player.getMainHandStack().isEmpty()) return;
        if (!SaoSwordSkillClient.isGlowing(player.getUuid())) return;

        SaoWeaponGlowRenderer.renderBareHandGlow(player, arm, true, matrices, vertexConsumers);
    }
}
