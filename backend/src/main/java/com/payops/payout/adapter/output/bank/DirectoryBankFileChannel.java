package com.payops.payout.adapter.output.bank;

import com.payops.payout.adapter.config.BankRailProperties;
import com.payops.payout.application.port.output.BankFileChannel;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.stream.Stream;

/** Folders on a local or mounted file system (development, or an SFTP server's mounted home). */
@Component
@ConditionalOnProperty(name = "payops.payouts.bank.channel", havingValue = "directory", matchIfMissing = true)
class DirectoryBankFileChannel implements BankFileChannel {

    private final Path outbound;
    private final Path inbound;
    private final Path archive;

    DirectoryBankFileChannel(BankRailProperties properties) {
        Path base = Path.of(properties.directory());
        this.outbound = base.resolve(properties.outboundPrefix());
        this.inbound = base.resolve(properties.inboundPrefix());
        this.archive = base.resolve(properties.archivePrefix());
    }

    @Override
    public void putOutbound(String fileName, byte[] content) {
        try {
            Files.createDirectories(outbound);
            Path tmp = outbound.resolve(safe(fileName) + ".part");
            Files.write(tmp, content);
            // Rename last, so the bank never picks up a half-written file.
            Files.move(tmp, outbound.resolve(safe(fileName)), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public List<String> listInbound() {
        if (!Files.isDirectory(inbound)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(inbound)) {
            return files.filter(Files::isRegularFile).map(p -> p.getFileName().toString())
                    .filter(n -> !n.endsWith(".part")).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public byte[] readInbound(String fileName) {
        try {
            return Files.readAllBytes(inbound.resolve(safe(fileName)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void archiveInbound(String fileName) {
        try {
            Files.createDirectories(archive);
            Files.move(inbound.resolve(safe(fileName)), archive.resolve(safe(fileName)),
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String safe(String fileName) {
        if (fileName.contains("/") || fileName.contains("\\") || fileName.contains("..")) {
            throw new IllegalArgumentException("Invalid file name");
        }
        return fileName;
    }
}
