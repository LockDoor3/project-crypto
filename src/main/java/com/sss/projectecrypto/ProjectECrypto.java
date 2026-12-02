package com.sss.projectecrypto;

import com.sss.projectecrypto.network.ExchangeWire;

import net.neoforged.fml.common.Mod;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;

@Mod(ProjectECrypto.MOD_ID)
public final class ProjectECrypto {
    public static final String MOD_ID = "projecte_crypto";

    public ProjectECrypto(IEventBus modBus, ModContainer container) {
        modBus.addListener(ExchangeWire::register);
        container.registerConfig(ModConfig.Type.SERVER, ExchangeConfig.SPEC);
    }
}
