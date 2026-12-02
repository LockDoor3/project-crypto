package com.sss.projectecrypto.economy;

import moze_intel.projecte.api.capabilities.IKnowledgeProvider;
import moze_intel.projecte.api.capabilities.PECapabilities;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.UUID;

final class EmcCheckpoint {
    private static final String MARKER = "projecte_crypto_emc_transaction";
    // ProjectE 1.1.0 stores nonzero EMC as a string in its knowledge attachment.
    private static final int MAX_EMC_BITS = 4096;

    private EmcCheckpoint() {}

    static boolean write(ServerPlayer player, UUID transaction, BigInteger delta) throws IOException {
        IKnowledgeProvider knowledge = Objects.requireNonNull(player.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY),
                "ProjectE knowledge capability unavailable");
        BigInteger before = knowledge.getEmc();
        BigInteger after = before.add(delta);
        if (before.signum() < 0 || after.signum() < 0
                || (delta.signum() > 0 && after.bitLength() > MAX_EMC_BITS)) {
            return false;
        }
        Path directory = player.server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
        Path destination = directory.resolve(player.getUUID() + ".dat");
        UUID previous = liveMarker(player);
        knowledge.setEmc(after);
        setMarker(player, transaction);
        boolean saved = false;
        try {
            CompoundTag snapshot = player.saveWithoutId(new CompoundTag());
            String savedEmc = diskEmc(snapshot);
            if (!transaction.equals(diskMarker(snapshot)) || !after.toString().equals(savedEmc)) {
                throw new IOException("Player snapshot does not contain the ProjectE EMC and transaction marker");
            }
            Files.createDirectories(directory);
            // Deterministic per-player path. An interrupted write is overwritten on next use.
            Path temporary = directory.resolve(player.getUUID() + ".projecte-crypto.tmp");
            NbtIo.writeCompressed(snapshot, temporary);
            AtomicPlayerFile.flush(temporary);
            AtomicPlayerFile.publish(temporary, destination);
            saved = true;
        } finally {
            if (!saved) {
                knowledge.setEmc(before);
                setMarker(player, previous);
            }
        }
        return true;
    }

    static void sync(ServerPlayer player) {
        IKnowledgeProvider knowledge = player.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        if (knowledge != null) knowledge.syncEmc(player);
    }

    /** Resolve the same marker the player's next save will carry, including the integrated host. */
    static UUID restore(ServerPlayer player, Path directory, UUID committed, UUID pending) throws IOException {
        UUID loaded = liveMarker(player);
        if (Objects.equals(loaded, pending) && pending != null) {
            return loaded;
        }
        if (pending != null || !Objects.equals(loaded, committed)) {
            Path primary = directory.resolve(player.getUUID() + ".dat");
            CompoundTag checkpoint = read(primary);
            boolean backup = checkpoint == null;
            if (checkpoint == null) {
                checkpoint = read(directory.resolve(player.getUUID() + ".dat_old"));
            }
            if (checkpoint != null) {
                UUID stored = diskMarker(checkpoint);
                boolean nativeSaveInterrupted = backup && !player.server.isSingleplayerOwner(player.getGameProfile())
                        && Objects.equals(stored, committed);
                if ((pending != null && pending.equals(stored))
                        || (!Objects.equals(loaded, committed) && Objects.equals(stored, committed))
                        || nativeSaveInterrupted) {
                    if (!checkpoint.hasUUID("UUID") || !player.getUUID().equals(checkpoint.getUUID("UUID"))) {
                        throw new IOException("EMC checkpoint belongs to another player");
                    }
                    player.load(checkpoint);
                    return stored;
                }
                if (stored != null && !stored.equals(committed) && !stored.equals(pending)) {
                    throw new IOException("Unexpected EMC marker in player checkpoint");
                }
            }
        }
        if (!Objects.equals(loaded, committed)) {
            throw new IOException("EMC checkpoint missing or from another journal");
        }
        return loaded;
    }

    static void preserveMarker(Player original, Player replacement) {
        UUID marker = liveMarker(original);
        if (marker != null) {
            setMarker(replacement, marker);
        }
    }

    private static CompoundTag read(Path file) throws IOException {
        try (var input = Files.newInputStream(file)) {
            return NbtIo.readCompressed(input, NbtAccounter.unlimitedHeap());
        } catch (NoSuchFileException missing) {
            return null;
        }
    }

    private static UUID liveMarker(Player player) {
        return marker(player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG));
    }

    static UUID diskMarker(CompoundTag player) {
        return marker(player.getCompound("NeoForgeData").getCompound(Player.PERSISTED_NBT_TAG));
    }

    static String diskEmc(CompoundTag player) {
        CompoundTag attachments = player.getCompound("neoforge:attachments");
        if (!attachments.contains("projecte:knowledge", Tag.TAG_COMPOUND)) return "";
        CompoundTag knowledge = attachments.getCompound("projecte:knowledge");
        return knowledge.contains("emc") ? knowledge.getString("emc") : "0";
    }

    private static UUID marker(CompoundTag tag) {
        return tag.hasUUID(MARKER) ? tag.getUUID(MARKER) : null;
    }

    private static void setMarker(Player player, UUID transaction) {
        CompoundTag forgeData = player.getPersistentData();
        CompoundTag persistent = forgeData.getCompound(Player.PERSISTED_NBT_TAG);
        if (transaction == null) {
            persistent.remove(MARKER);
        } else {
            persistent.putUUID(MARKER, transaction);
        }
        forgeData.put(Player.PERSISTED_NBT_TAG, persistent);
    }
}
