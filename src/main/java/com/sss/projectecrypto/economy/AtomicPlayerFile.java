package com.sss.projectecrypto.economy;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.WRITE;

final class AtomicPlayerFile {
    private AtomicPlayerFile() {}

    static void flush(Path temporary) throws IOException {
        try (FileChannel file = FileChannel.open(temporary, WRITE)) {
            file.force(true);
        }
    }

    static void publish(Path temporary, Path destination) throws IOException {
        Files.move(temporary, destination, ATOMIC_MOVE, REPLACE_EXISTING);
    }
}
