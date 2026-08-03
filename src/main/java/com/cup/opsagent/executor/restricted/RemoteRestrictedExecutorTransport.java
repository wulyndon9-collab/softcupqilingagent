package com.cup.opsagent.executor.restricted;

/**
 * Deployment-owned mutually authenticated transport. It must not accept arbitrary commands and the remote endpoint
 * must independently repeat all request validation before executing the fixed operation ID.
 */
public interface RemoteRestrictedExecutorTransport {
    RemoteRestrictedExecutionResponse execute(RestrictedExecutionRequest request);
}
