package com.cup.opsagent.executor.restricted;

/** Verifies executor evidence with deployment-owned pinned public keys or a KMS-backed trust policy. */
public interface RemoteEvidenceVerifier {
    boolean verify(RemoteRestrictedExecutionResponse response);
}
