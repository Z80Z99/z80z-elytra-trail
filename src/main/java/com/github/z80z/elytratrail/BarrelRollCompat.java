package com.github.z80z.elytratrail;

import com.mojang.logging.LogUtils;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraftforge.fml.ModList;
import org.slf4j.Logger;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** Do a Barrel Roll 的公开姿态接口；未安装或接口不可用时继续用原版。 */
final class BarrelRollCompat {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static Binding binding = bind();

    private BarrelRollCompat() {
    }

    static float roll(AbstractClientPlayer player, float partialTick) {
        Binding current = binding;
        if (current == null || !current.api.isInstance(player)) {
            return Float.NaN;
        }
        Object entity = player;
        try {
            return (boolean) current.isRolling.invokeExact(entity) ? (float) current.getRoll.invokeExact(entity, partialTick) : Float.NaN;
        } catch (Throwable error) {
            if (error instanceof Error fatal && !(error instanceof LinkageError)) {
                throw fatal;
            }
            binding = null;
            LOGGER.warn("Could not read Do a Barrel Roll pose; using vanilla trail anchors", error);
            return Float.NaN;
        }
    }

    private static Binding bind() {
        if (!ModList.get().isLoaded("do_a_barrel_roll")) {
            return null;
        }
        try {
            Class<?> api = Class.forName("nl.enjarai.doabarrelroll.api.RollEntity", false, BarrelRollCompat.class.getClassLoader());
            var lookup = MethodHandles.publicLookup();
            var isRolling = lookup.findVirtual(api, "doABarrelRoll$isRolling", MethodType.methodType(boolean.class))
                    .asType(MethodType.methodType(boolean.class, Object.class));
            var getRoll = lookup.findVirtual(api, "doABarrelRoll$getRoll", MethodType.methodType(float.class, float.class))
                    .asType(MethodType.methodType(float.class, Object.class, float.class));
            return new Binding(api, isRolling, getRoll);
        } catch (ReflectiveOperationException | LinkageError error) {
            LOGGER.warn("Do a Barrel Roll pose API is unavailable; using vanilla trail anchors", error);
            return null;
        }
    }

    private record Binding(Class<?> api, MethodHandle isRolling, MethodHandle getRoll) {
    }
}
