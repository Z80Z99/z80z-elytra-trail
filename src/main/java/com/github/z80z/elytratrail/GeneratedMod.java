package com.github.z80z.elytratrail;

import net.minecraftforge.client.ConfigScreenHandler;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.loading.FMLEnvironment;

@Mod(GeneratedMod.MOD_ID)
public final class GeneratedMod {
    public static final String MOD_ID = "z80z_elytra_trail";

    public GeneratedMod() {
        ModLoadingContext.get().registerConfig(ModConfig.Type.SERVER, TrailConfig.SERVER_SPEC, "elytra_trails-server.toml");
        ModLoadingContext.get().registerConfig(ModConfig.Type.CLIENT, TrailConfig.CLIENT_SPEC, "elytra_trails-client.toml");
        TrailNetwork.register();
        if (FMLEnvironment.dist.isClient()) {
            ClientSetup.registerConfigScreen();
        }
    }

    /** 将含 Screen 类型的工厂留在独立类里，独立服务端加载入口时不会解析它。 */
    private static final class ClientSetup {
        private static void registerConfigScreen() {
            ModLoadingContext.get().registerExtensionPoint(ConfigScreenHandler.ConfigScreenFactory.class,
                    () -> new ConfigScreenHandler.ConfigScreenFactory((minecraft, parent) -> new TrailConfigScreen(parent)));
        }
    }
}
