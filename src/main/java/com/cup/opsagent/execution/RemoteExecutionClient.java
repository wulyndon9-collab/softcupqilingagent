package com.cup.opsagent.execution;

/**
 * Marker SPI for a remote executor transport. Implementations are expected to authenticate both ends,
 * bind requests to execution IDs, enforce capability policy, and return signed execution evidence.
 */
public interface RemoteExecutionClient extends ExecutionBackend {
}
