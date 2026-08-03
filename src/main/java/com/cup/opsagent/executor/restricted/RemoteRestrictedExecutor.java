package com.cup.opsagent.executor.restricted;

/**
 * Production SPI. Implementations must use mutually authenticated transport, keep executor secrets outside the MCP/API
 * process, validate the complete request again, and return signed evidence bound to executionId and actionHash.
 */
public interface RemoteRestrictedExecutor extends RestrictedExecutor {
}
