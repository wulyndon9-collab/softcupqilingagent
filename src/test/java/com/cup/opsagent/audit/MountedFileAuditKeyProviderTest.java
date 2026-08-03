package com.cup.opsagent.audit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Base64;
import java.util.EnumSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MountedFileAuditKeyProviderTest {

    @TempDir
    Path directory;

    @Test
    void loadsCurrentAndHistoricalKeysWithoutAllowingPathTraversal() throws Exception {
        writeKey("audit-v1", (byte) 1);
        writeKey("audit-v2", (byte) 2);
        MountedFileAuditKeyProvider provider = new MountedFileAuditKeyProvider(
                directory.toAbsolutePath().toString(), "audit-v2");

        assertThat(provider.currentKey().keyId()).isEqualTo("audit-v2");
        assertThat(provider.currentKey().secret()).containsOnly((byte) 2);
        assertThat(provider.findKey("audit-v1")).get()
                .extracting(AuditSigningKey::keyId)
                .isEqualTo("audit-v1");
        assertThat(provider.findKey("../outside")).isEmpty();
    }

    @Test
    void failsClosedForMissingMalformedOrShortCurrentKey() throws Exception {
        assertThatThrownBy(() -> new MountedFileAuditKeyProvider(
                directory.toAbsolutePath().toString(), "missing").currentKey())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unavailable");

        Files.writeString(directory.resolve("malformed.key"), "not-base64!");
        assertThatThrownBy(() -> new MountedFileAuditKeyProvider(
                directory.toAbsolutePath().toString(), "malformed").currentKey())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Base64");

        Files.writeString(directory.resolve("short.key"), Base64.getEncoder().encodeToString(new byte[16]));
        assertThatThrownBy(() -> new MountedFileAuditKeyProvider(
                directory.toAbsolutePath().toString(), "short").currentKey())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("32 bytes");
    }

    @Test
    void rejectsOverlyBroadPosixPermissions() throws Exception {
        if (!directory.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            return;
        }
        Path key = writeKey("audit-v1", (byte) 3);
        Files.setPosixFilePermissions(key, EnumSet.of(
                PosixFilePermission.OWNER_READ,
                PosixFilePermission.OTHERS_READ));

        assertThatThrownBy(() -> new MountedFileAuditKeyProvider(
                directory.toAbsolutePath().toString(), "audit-v1").currentKey())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("permissions");
    }

    private Path writeKey(String keyId, byte value) throws Exception {
        byte[] secret = new byte[32];
        java.util.Arrays.fill(secret, value);
        Path file = directory.resolve(keyId + ".key");
        Files.writeString(file, Base64.getEncoder().encodeToString(secret));
        if (directory.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(file, EnumSet.of(PosixFilePermission.OWNER_READ));
        }
        return file;
    }
}
