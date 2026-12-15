package com.saoui.mixin;

import com.saoui.combat.SaoSwordSkillClient;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;

/**
 * Prevents the SAO Sword Skill keybinding (which defaults to Right Mouse Button) from shadowing
 * vanilla or other mods' keybindings in vanilla's single-entry {@code KEY_TO_BINDINGS} map.
 */
@Mixin(KeyBinding.class)
public abstract class KeyBindingMixin {
    @Shadow
    @Final
    private static Map<String, KeyBinding> KEYS_BY_ID;

    @Shadow
    @Final
    private static Map<InputUtil.Key, KeyBinding> KEY_TO_BINDINGS;

    @Inject(method = "updateKeysByCode", at = @At("TAIL"))
    private static void saoui$preserveSharedKeyBinding(CallbackInfo ci) {
        KeyBinding skillKey = SaoSwordSkillClient.getKeyBinding();
        if (skillKey == null || skillKey.isUnbound()) return;
        InputUtil.Key bound = KeyBindingHelper.getBoundKeyOf(skillKey);
        if (bound == null || bound.equals(InputUtil.UNKNOWN_KEY)) return;
        if (KEY_TO_BINDINGS.get(bound) == skillKey) {
            for (KeyBinding other : KEYS_BY_ID.values()) {
                if (other != skillKey && !other.isUnbound() && bound.equals(KeyBindingHelper.getBoundKeyOf(other))) {
                    KEY_TO_BINDINGS.put(bound, other);
                    break;
                }
            }
        }
    }
}
