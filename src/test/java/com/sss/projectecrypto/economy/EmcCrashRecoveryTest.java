package com.sss.projectecrypto.economy;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.world.entity.player.Player;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public final class EmcCrashRecoveryTest {
    private static final UUID PLAYER = UUID.fromString("842a1fbb-7a99-4b22-8ced-ee712a5d59ec");
    private static final UUID TRANSACTION = UUID.fromString("dc0af96f-40cc-41df-a33d-e1365f362ed0");
    private static final BigDecimal TEN = BigDecimal.TEN;
    private static final int FORCED_EXIT = 73;

    private enum Stop {
        BEFORE_PREPARE, PARTIAL_PREPARE, AFTER_PREPARE, PARTIAL_PLAYER_FILE, AFTER_FILE_FLUSH,
        AFTER_ATOMIC_REPLACE, PARTIAL_COMMIT, AFTER_COMMIT, PARTIAL_ABORT, AFTER_ABORT
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 0) {
            child(Path.of(args[0]), Stop.valueOf(args[1]), Boolean.parseBoolean(args[2]));
            throw new AssertionError("Child did not stop");
        }
        Path root = Files.createTempDirectory("projecte-crypto-emc-crash-");
        NbtFixture.checkCompressedPlayerFile(root);
        for (boolean buy : List.of(true, false)) {
            for (Stop stop : Stop.values()) {
                Path folder = Files.createDirectory(root.resolve((buy ? "buy-" : "sell-") + stop));
                initialize(folder);
                runChild(folder, stop, buy);
                verify(folder, stop, buy);
            }
        }
        System.out.println("Passed 20 forced JVM stops across buy and sell.");
    }

    private static final class NbtFixture {
        private static void checkCompressedPlayerFile(Path folder) throws IOException {
            Path temporary = folder.resolve("fixture.tmp");
            Path destination = folder.resolve("fixture.dat");
            CompoundTag player = new CompoundTag();
            CompoundTag forgeData = new CompoundTag();
            CompoundTag persisted = new CompoundTag();
            persisted.putUUID("projecte_crypto_emc_transaction", TRANSACTION);
            forgeData.put(Player.PERSISTED_NBT_TAG, persisted);
            player.put("NeoForgeData", forgeData);
            CompoundTag caps = new CompoundTag();
            CompoundTag knowledge = new CompoundTag();
            knowledge.putString("emc", "5995");
            caps.put("projecte:knowledge", knowledge);
            player.put("neoforge:attachments", caps);
            NbtIo.writeCompressed(player, temporary);
            AtomicPlayerFile.flush(temporary);
            AtomicPlayerFile.publish(temporary, destination);
            CompoundTag decoded = NbtIo.readCompressed(destination, NbtAccounter.unlimitedHeap());
            require(TRANSACTION.equals(EmcCheckpoint.diskMarker(decoded)), "Compressed player checkpoint marker");
            require("5995".equals(EmcCheckpoint.diskEmc(decoded)), "Compressed player checkpoint EMC");
        }
    }

    private static void initialize(Path folder) throws IOException {
        Files.writeString(folder.resolve("player.dat"), "5000\n");
        try (UsdtLedger ledger = open(folder)) {
            ledger.apply(UUID.randomUUID(), UsdtLedger.Operation.SET, PLAYER, null, new BigDecimal("100"));
        }
    }

    private static void child(Path folder, Stop stop, boolean buy) throws IOException {
        if (stop == Stop.BEFORE_PREPARE) {
            halt();
        }
        Path journal = folder.resolve("exchange.journal");
        long beforePrepare = Files.size(journal);
        try (UsdtLedger ledger = open(folder)) {
            UsdtLedger.Entry pending = ledger.prepareExchange(TRANSACTION, PLAYER, buy, TEN);
            if (stop == Stop.PARTIAL_PREPARE) {
                truncateLastFrame(journal, beforePrepare);
            }
            if (stop == Stop.AFTER_PREPARE) {
                halt();
            }
            if (stop == Stop.PARTIAL_ABORT || stop == Stop.AFTER_ABORT) {
                finish(journal, ledger, pending, false, stop == Stop.PARTIAL_ABORT);
            }
            Path temporary = folder.resolve("player.tmp");
            int afterEmc = buy ? 4000 : 5995;
            Files.writeString(temporary, Integer.toString(afterEmc));
            if (stop == Stop.PARTIAL_PLAYER_FILE) {
                halt();
            }
            Files.writeString(temporary, "\n" + TRANSACTION, StandardOpenOption.APPEND);
            AtomicPlayerFile.flush(temporary);
            if (stop == Stop.AFTER_FILE_FLUSH) {
                halt();
            }
            AtomicPlayerFile.publish(temporary, folder.resolve("player.dat"));
            if (stop == Stop.AFTER_ATOMIC_REPLACE) {
                halt();
            }
            finish(journal, ledger, pending, true, stop == Stop.PARTIAL_COMMIT);
        }
    }

    private static void finish(Path journal, UsdtLedger ledger, UsdtLedger.Entry pending, boolean commit,
                               boolean partial) throws IOException {
        long before = Files.size(journal);
        ledger.finishExchange(pending, commit);
        if (partial) {
            truncateLastFrame(journal, before);
        }
        halt();
    }

    private static void truncateLastFrame(Path journal, long start) throws IOException {
        try (var file = java.nio.channels.FileChannel.open(journal, StandardOpenOption.WRITE)) {
            file.truncate(start + 17);
            file.force(true);
        }
        halt();
    }

    private static void verify(Path folder, Stop stop, boolean buy) throws IOException {
        boolean committed = stop == Stop.AFTER_ATOMIC_REPLACE || stop == Stop.PARTIAL_COMMIT
                || stop == Stop.AFTER_COMMIT;
        List<String> saved = Files.readAllLines(folder.resolve("player.dat"));
        String expectedEmc = committed ? (buy ? "4000" : "5995") : "5000";
        require(saved.get(0).equals(expectedEmc), stop + " EMC");
        boolean hasMarker = saved.size() > 1 && saved.get(1).equals(TRANSACTION.toString());
        require(hasMarker == committed, stop + " player marker");
        for (int restart = 0; restart < 2; restart++) {
            try (UsdtLedger ledger = open(folder)) {
                UsdtLedger.Entry pending = ledger.pendingExchange(PLAYER);
                if (pending != null) {
                    try {
                        ledger.apply(UUID.randomUUID(), UsdtLedger.Operation.GIVE, PLAYER, null, TEN);
                        throw new AssertionError("Pending balance mutation was accepted");
                    } catch (IllegalArgumentException expected) {
                        // Prepared accounts cannot mutate before decision recovery.
                    }
                    ledger.finishExchange(pending, hasMarker);
                    ledger.finishExchange(pending, hasMarker);
                }
                int usdt = committed ? (buy ? 110 : 90) : 100;
                require(ledger.balance(PLAYER).available().compareTo(BigDecimal.valueOf(usdt)) == 0, stop + " USDT");
                require(committed == TRANSACTION.equals(ledger.committedMarker(PLAYER)), stop + " ledger marker");
                require(ledger.pendingExchange(PLAYER) == null, stop + " recovered");
                require(ledger.history(PLAYER, 0, 10).size() == (committed ? 2 : 1), stop + " applied once");
            }
        }
    }

    private static UsdtLedger open(Path folder) throws IOException {
        return new UsdtLedger(folder.resolve("exchange.journal"));
    }

    private static void runChild(Path folder, Stop stop, boolean buy) throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classes = Path.of(EmcCrashRecoveryTest.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                + File.pathSeparator
                + Path.of(UsdtLedger.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        List<String> command = List.of(java, "-cp", classes, EmcCrashRecoveryTest.class.getName(),
                folder.toString(), stop.name(), Boolean.toString(buy));
        Process process = new ProcessBuilder(command).inheritIO().start();
        if (!process.waitFor(15, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("Child stop timed out: " + stop);
        }
        require(process.exitValue() == FORCED_EXIT, stop + " did not halt as expected");
    }

    private static void halt() {
        Runtime.getRuntime().halt(FORCED_EXIT);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
