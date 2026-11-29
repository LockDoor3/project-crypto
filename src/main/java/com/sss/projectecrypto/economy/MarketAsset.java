package com.sss.projectecrypto.economy;

import java.util.Optional;

public enum MarketAsset {
    BTC("Bitcoin", "bitcoin"),
    ETH("Ethereum", "ethereum"),
    BNB("BNB", "binancecoin"),
    SOL("Solana", "solana"),
    XRP("XRP", "ripple"),
    DOGE("Dogecoin", "dogecoin"),
    TRX("TRON", "tron"),
    ADA("Cardano", "cardano"),
    AVAX("Avalanche", "avalanche-2"),
    LINK("Chainlink", "chainlink"),
    LTC("Litecoin", "litecoin"),
    DOT("Polkadot", "polkadot"),
    GRAM("Gram", "the-open-network", 1),
    SHIB("Shiba Inu", "shiba-inu", 1000),
    UNI("Uniswap", "uniswap"),
    ATOM("Cosmos", "cosmos"),
    AAVE("Aave", "aave"),
    SUI("Sui", "sui"),
    PEPE("Pepe", "pepe", 1000),
    XLM("Stellar", "stellar");

    private final String displayName;
    private final String coinGeckoId;
    private final int contractMultiplier;

    MarketAsset(String displayName, String coinGeckoId) {
        this(displayName, coinGeckoId, 1);
    }

    MarketAsset(String displayName, String coinGeckoId, int contractMultiplier) {
        this.displayName = displayName;
        this.coinGeckoId = coinGeckoId;
        this.contractMultiplier = contractMultiplier;
    }

    public String displayName() {
        return displayName;
    }

    public Optional<String> verifiedCoinGeckoId() {
        return Optional.ofNullable(coinGeckoId);
    }

    public String coinGeckoId() {
        return coinGeckoId;
    }

    public String binanceSpotSymbol() {
        return name() + "USDT";
    }

    public String binanceFuturesSymbol() {
        return contractMultiplier == 1 ? binanceSpotSymbol() : contractMultiplier + binanceSpotSymbol();
    }

    public int contractMultiplier() {
        return contractMultiplier;
    }
}
