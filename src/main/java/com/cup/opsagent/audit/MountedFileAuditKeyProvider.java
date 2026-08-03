package com.cup.opsagent.audit;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Base64;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reloading provider for Vault Agent, CSI, Docker, or Kubernetes read-only secret mounts.
 * Each {@code <keyId>.key} file contains a Base64-encoded key. Historical files remain available
 * for verification while {@code current-key-id} selects the signing key used for new events.
 */
public final class MountedFileAuditKeyProvider implements AuditKeyProvider {

    private static final Pattern SAFE_KEY_ID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$");
    private static final long MAX_KEY_FILE_BYTES = 8 * 1024;
    private static final Set<PosixFilePermission> FORBIDDEN_PERMISSIONS = EnumSet.of(
            PosixFilePermission.GROUP_WRITE,
            PosixFilePermission.GROUP_EXECUTE,
            PosixFilePermission.OTHERS_READ,
            PosixFilePermission.OTHERS_WRITE,
            PosixFilePermission.OTHERS_EXECUTE
    );

    private final Path keyDirectory;
    private final String currentKeyId;

    public MountedFileAuditKeyProvider(String keyDirectory, String currentKeyId) {
        if (keyDirectory == null || keyDirectory.isBlank()) {
            throw new IllegalArgumentException("audit key directory must not be blank");
        }
        Path configured = Path.of(keyDirectory.trim());
        if (!configured.isAbsolute()) {
            throw new IllegalArgumentException("audit key directory must be absolute");
        }
        this.keyDirectory = configured.normalize();
        this.currentKeyId = requireSafeKeyId(currentKeyId);
    }

    @Override
    public AuditSigningKey currentKey() {
        return load(currentKeyId).orElseThrow(() -> new IllegalStateException("current audit signing key is unavailable"));
    }

    @Override
    public Optional<AuditSigningKey> findKey(String keyId) {
        if (keyId == null || !SAFE_KEY_ID.matcher(keyId).matches()) {
            return Optional.empty();
        }
        return load(keyId);
    }

    private Optional<AuditSigningKey> load(String keyId) {
        try {
            Path root = keyDirectory.toRealPath();
            Path configuredFile = keyDirectory.resolve(keyId + ".key").normalize();
            Path file = configuredFile.toRealPath();
            if (!file.startsWith(root)) {
                throw new IllegalStateException("audit key path escapes the configured directory");
            }
            long size = Files.size(file);
            if (size == 0 || size > MAX_KEY_FILE_BYTES) {
                throw new IllegalStateException("audit key file size is invalid");
            }
            enforcePermissions(file);
            byte[] encoded = Files.readAllBytes(file);
            try {
                String base64 = new String(encoded, StandardCharsets.US_ASCII).trim();
                byte[] secret;
                try {
                    secret = Base64.getDecoder().decode(base64);
                } catch (IllegalArgumentException exception) {
                    throw new IllegalStateException("audit key file is not valid Base64", exception);
                }
                try {
                    return Optional.of(new AuditSigningKey(keyId, secret));
                } finally {
                    java.util.Arrays.fill(secret, (byte) 0);
                }
            } finally {
                java.util.Arrays.fill(encoded, (byte) 0);
            }
        } catch (NoSuchFileException exception) {
            return Optional.empty();
        } catch (IOException exception) {
            throw new IllegalStateException("audit signing key cannot be loaded", exception);
        }
    }

    private void enforcePermissions(Path file) throws IOException {
        if (!file.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            return;
        }
        Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(file);
        if (permissions.stream().anyMatch(FORBIDDEN_PERMISSIONS::contains)) {
            throw new IllegalStateException("audit key file permissions are too broad");
        }
    }

    private String requireSafeKeyId(String keyId) {
        String value = keyId == null ? "" : keyId.trim();
        if (!SAFE_KEY_ID.matcher(value).matches()) {
            throw new IllegalArgumentException("audit current key id must be safe ASCII");
        }
        return value;
    }
}
