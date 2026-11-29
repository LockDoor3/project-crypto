package com.sss.projectecrypto;

import com.sss.projectecrypto.network.ExchangeWire;

import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.config.ModConfig;

@Mod(ProjectECrypto.MOD_ID)
public final class ProjectECrypto {
    public static final String MOD_ID = "projecte_crypto";

    public ProjectECrypto() {
        ExchangeWire.register();
        ModLoadingContext.get().registerConfig(ModConfig.Type.SERVER, ExchangeConfig.SPEC);
    }
}
